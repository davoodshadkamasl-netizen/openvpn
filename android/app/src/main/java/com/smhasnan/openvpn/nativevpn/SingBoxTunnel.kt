package com.smhasnan.openvpn.nativevpn

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.IpPrefix
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.smhasnan.openvpn.MainActivity
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.DNSModeDisabled
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import io.nekohasekai.libbox.newCommandServer
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns one sing-box CommandServer and the TUN descriptor created by Libbox.
 * The VPN service remains the single Android VpnService for both engines.
 */
class SingBoxTunnel(
    private val service: VpnService,
    private val config: String,
    private val onLog: (String) -> Unit,
    private val onStopped: () -> Unit,
) : AutoCloseable {
    companion object {
        private const val TAG = "VANTIS-SingBox"
    }

    @Volatile
    private var commandServer: CommandServer? = null

    @Volatile
    private var tunDescriptor: ParcelFileDescriptor? = null

    private val closed = AtomicBoolean(false)
    private val handler = proxy(CommandServerHandler::class.java) { method, args ->
        when (method.name) {
            "serviceStop" -> {
                onStopped()
                null
            }
            "serviceReload" -> null
            "getSystemProxyStatus" -> SystemProxyStatus(false, false)
            "setSystemProxyEnabled", "cancelNotification", "sendNotification" -> null
            "triggerNativeCrash" -> throw IllegalStateException("Native crash trigger is disabled in VANTIS")
            "writeDebugMessage" -> {
                onLog(args.getOrNull(0)?.toString().orEmpty())
                null
            }
            "connectSSHAgent" -> -1
            else -> defaultValue(method.returnType)
        }
    }

    private val platform = proxy(PlatformInterface::class.java) { method, args ->
        when (method.name) {
            "usePlatformAutoDetectInterfaceControl" -> true
            "autoDetectInterfaceControl" -> {
                val fd = args[0] as Int
                check(service.protect(fd)) { "Android refused to protect a sing-box socket" }
                null
            }
            "openTun" -> openTun(args[0] as TunOptions)
            "underNetworkExtension", "underAppStore", "includeAllNetworks",
            "usePlatformShell", "usePlatformBridge", "usePlatformAutoRedirect" -> false
            "readWIFIState" -> WIFIState("", "")
            "tailscaleHostname" -> "${Build.MANUFACTURER} ${Build.MODEL}"
            "getInterfaces" -> emptyList<Any>()
            "localDNSTransport" -> null
            "findConnectionOwner", "lookupUser", "openShellSession", "readSystemSSHHostKey",
            "lookupSFTPServer", "createBridge", "createAutoRedirect" ->
                throw UnsupportedOperationException("This optional sing-box platform feature is not available in VANTIS")
            "startDefaultInterfaceMonitor", "closeDefaultInterfaceMonitor",
            "startNeighborMonitor", "closeNeighborMonitor", "registerMyInterface",
            "clearDNSCache", "sendNotification", "cancelNotification" -> null
            else -> defaultValue(method.returnType)
        }
    }

    @Synchronized
    fun start() {
        check(!closed.get()) { "sing-box tunnel is already closed" }
        check(commandServer == null) { "sing-box command server is already running" }
        LibboxRuntime.initialize(service)
        val server = newCommandServer(handler, platform)
        try {
            server.start()
            server.startOrReloadService(config, OverrideOptions(false, emptyList(), emptyList()))
            commandServer = server
            onLog("sing-box service started")
        } catch (error: Throwable) {
            runCatching { server.closeService() }
            runCatching { server.goClose() }
            throw error
        }
    }

    @Synchronized
    fun reconnect() {
        check(!closed.get()) { "sing-box tunnel is closed" }
        val server = checkNotNull(commandServer) { "sing-box command server is not running" }
        server.startOrReloadService(config, OverrideOptions(false, emptyList(), emptyList()))
    }

    private fun openTun(options: TunOptions): Int {
        check(!closed.get()) { "sing-box tunnel is closed" }
        check(tunDescriptor == null) { "sing-box requested a second TUN before closing the first" }
        if (VpnService.prepare(service) != null) error("Android VPN permission is missing")

        val mtu = readInt(options, "mtu").takeIf { it in 576..9000 } ?: 1500
        val builder = service.Builder()
            .setSession("VANTIS")
            .setMtu(mtu)
            .setBlocking(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }

        val ipv4 = readList(options, "inet4Address")
        val ipv6 = readList(options, "inet6Address")
        for (address in ipv4 + ipv6) {
            builder.addAddress(readString(address, "address"), readInt(address, "prefix"))
        }
        check(ipv4.isNotEmpty() || ipv6.isNotEmpty()) { "sing-box did not provide a TUN interface address" }

        val autoRoute = readBoolean(options, "autoRoute")
        if (autoRoute) {
            val dnsMode = readInt(options, "dnsMode")
            if (dnsMode != DNSModeDisabled) {
                for (dns in readList(options, "dnsServerAddress")) {
                    val value = dns.toString()
                    if (value.isNotBlank()) builder.addDnsServer(value)
                }
            }

            val route4 = readList(options, if (Build.VERSION.SDK_INT >= 33) "inet4RouteAddress" else "inet4RouteRange")
            val route6 = readList(options, if (Build.VERSION.SDK_INT >= 33) "inet6RouteAddress" else "inet6RouteRange")
            if (route4.isEmpty() && ipv4.isNotEmpty()) builder.addRoute("0.0.0.0", 0)
            if (route6.isEmpty() && ipv6.isNotEmpty()) builder.addRoute("::", 0)
            for (route in route4 + route6) {
                builder.addRoute(readString(route, "address"), readInt(route, "prefix"))
            }
            if (Build.VERSION.SDK_INT >= 33) {
                for (route in readList(options, "inet4RouteExcludeAddress") + readList(options, "inet6RouteExcludeAddress")) {
                    builder.excludeRoute(IpPrefix(InetAddress.getByName(readString(route, "address")), readInt(route, "prefix")))
                }
            }
            for (packageName in readList(options, "includePackage")) {
                builder.addAllowedApplication(packageName.toString())
            }
            for (packageName in readList(options, "excludePackage")) {
                runCatching { builder.addDisallowedApplication(packageName.toString()) }
                    .onFailure { onLog("Could not exclude one configured application from the VPN") }
            }
        }

        val pfd = builder.establish() ?: error("Android refused to establish the sing-box TUN")
        tunDescriptor = pfd
        onLog("Android TUN established for sing-box")
        return pfd.fd
    }

    @Synchronized
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { tunDescriptor?.close() }
        tunDescriptor = null
        val server = commandServer
        commandServer = null
        if (server != null) {
            runCatching { server.closeService() }
            runCatching { server.goClose() }
        }
    }

    private fun readList(target: Any, property: String): List<Any> {
        val value = invokeGetter(target, property) ?: return emptyList()
        return when (value) {
            is Iterable<*> -> value.filterNotNull()
            is Array<*> -> value.filterNotNull()
            else -> emptyList()
        }
    }

    private fun readString(target: Any, property: String): String =
        invokeGetter(target, property)?.toString().orEmpty()

    private fun readInt(target: Any, property: String): Int =
        (invokeGetter(target, property) as? Number)?.toInt() ?: 0

    private fun readBoolean(target: Any, property: String): Boolean =
        invokeGetter(target, property) as? Boolean ?: false

    private fun invokeGetter(target: Any, property: String): Any? {
        val suffix = property.replaceFirstChar { it.uppercase() }
        val method = target.javaClass.methods.firstOrNull {
            it.parameterCount == 0 && (it.name == "get$suffix" || it.name == "is$suffix" || it.name == property)
        } ?: return null
        return method.invoke(target)
    }

    private fun <T> proxy(type: Class<T>, call: (Method, Array<out Any?>) -> Any?): T {
        val instance = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, rawArgs ->
            val args = rawArgs ?: emptyArray()
            when (method.name) {
                "toString" -> "VANTIS ${type.simpleName}"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args.firstOrNull()
                else -> call(method, args)
            }
        }
        return type.cast(instance)
    }

    private fun defaultValue(type: Class<*>): Any? = when (type) {
        java.lang.Boolean.TYPE -> false
        java.lang.Integer.TYPE -> 0
        java.lang.Long.TYPE -> 0L
        java.lang.Float.TYPE -> 0f
        java.lang.Double.TYPE -> 0.0
        java.lang.Short.TYPE -> 0.toShort()
        java.lang.Byte.TYPE -> 0.toByte()
        java.lang.Character.TYPE -> 0.toChar()
        java.lang.Void.TYPE -> null
        else -> null
    }
}
