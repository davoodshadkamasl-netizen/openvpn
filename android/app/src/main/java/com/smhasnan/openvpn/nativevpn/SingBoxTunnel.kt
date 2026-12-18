package com.smhasnan.openvpn.nativevpn

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.OsConstants
import com.smhasnan.openvpn.MainActivity
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.NetworkInterface as LibboxNetworkInterface
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface as JavaNetworkInterface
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
    }

    @Volatile
    private var commandServer: CommandServer? = null

    @Volatile
    private var tunDescriptor: ParcelFileDescriptor? = null

    private val closed = AtomicBoolean(false)
    @Volatile private var serviceStopped = false
    private val interfaceListenerLock = Any()
    @Volatile private var defaultInterfaceListener: InterfaceListenerLease? = null
    private val handler = proxy(CommandServerHandler::class.java) { method, args ->
        when (method.name) {
            "serviceStop" -> {
                serviceStopped = true
                onStopped()
                null
            }
            "serviceReload" -> {
                reconnect()
                null
            }
            "getSystemProxyStatus" -> SystemProxyStatus().apply { enabled = false; available = false }
            "setSystemProxyEnabled" -> throw UnsupportedOperationException("System proxy control is not available in VANTIS")
            "triggerNativeCrash" -> throw IllegalStateException("Native crash trigger is disabled in VANTIS")
            "writeDebugMessage" -> {
                onLog(args.getOrNull(0)?.toString().orEmpty())
                null
            }
            "connectSSHAgent" -> -1
            else -> throw UnsupportedOperationException("Unsupported CommandServerHandler callback: ${method.name}")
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
            "getInterfaces" -> getInterfaces()
            "startDefaultInterfaceMonitor" -> {
                val listener = args.firstOrNull()
                val previous = synchronized(interfaceListenerLock) {
                    val current = defaultInterfaceListener
                    if (current?.value === listener) {
                        null
                    } else {
                        defaultInterfaceListener = listener?.let { value -> InterfaceListenerLease(value) { closeInterfaceListener(it) } }
                        current
                    }
                }
                runCatching { previous?.close() }
                updateDefaultInterface()
                null
            }
            "closeDefaultInterfaceMonitor" -> {
                val previous = synchronized(interfaceListenerLock) {
                    defaultInterfaceListener.also { defaultInterfaceListener = null }
                }
                runCatching { previous?.close() }
                null
            }
            "localDNSTransport" -> null
            "findConnectionOwner" -> {
                val ipProtocol = args[0] as Int
                val sourceAddress = args[1] as String
                val sourcePort = args[2] as Int
                val destinationAddress = args[3] as String
                val destinationPort = args[4] as Int
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val connectivity = service.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                    val uid = connectivity.getConnectionOwnerUid(
                        ipProtocol,
                        InetSocketAddress(sourceAddress, sourcePort),
                        InetSocketAddress(destinationAddress, destinationPort),
                    )
                    check(uid != Process.INVALID_UID) { "Android could not identify the connection owner" }
                    val packages = service.packageManager.getPackagesForUid(uid)?.toList().orEmpty()
                    ConnectionOwner().apply {
                        userId = uid
                        userName = packages.firstOrNull().orEmpty()
                        setAndroidPackageNames(StringArray(packages))
                    }
                } else {
                    Libbox.findConnectionOwner(
                        ipProtocol,
                        sourceAddress,
                        sourcePort,
                        destinationAddress,
                        destinationPort,
                    )
                }
            }
            "lookupUser", "openShellSession", "checkPlatformShell", "readSystemSSHHostKey",
            "lookupSFTPServer", "createBridge", "startNeighborMonitor", "closeNeighborMonitor",
            "sendNotification", "cancelNotification" ->
                throw UnsupportedOperationException("This optional sing-box platform feature is not available in VANTIS")
            "registerMyInterface", "clearDNSCache" -> null
            else -> throw UnsupportedOperationException("Unsupported PlatformInterface callback: ${method.name}")
        }
    }

    @Synchronized
    fun start() {
        check(!closed.get()) { "sing-box tunnel is already closed" }
        check(commandServer == null) { "sing-box command server is already running" }
        LibboxRuntime.initialize(service)
        val server = CommandServer(handler, platform)
        try {
            serviceStopped = false
            server.start()
            // Publish the live server before starting the managed service.
            // Libbox may request a reload from inside startOrReloadService().
            commandServer = server
            server.startOrReloadService(
                config,
                OverrideOptions().apply {
                    autoRedirect = false
                    includePackage = StringArray(emptyList())
                    excludePackage = StringArray(emptyList())
                },
            )
            check(!serviceStopped) { "sing-box stopped while the service was starting" }
            onLog("sing-box service started")
        } catch (error: Throwable) {
            if (commandServer === server) commandServer = null
            // CloseService serializes with libbox startup and waits for an in-flight
            // openTun callback before the original Android descriptor is released.
            runCatching { server.closeService() }
            releaseTunDescriptor()
            releaseDefaultInterfaceListener()
            runCatching { server.close() }
            throw error
        }
    }

    fun onNetworkChanged() {
        updateDefaultInterface()
    }

    @Synchronized
    fun reconnect() {
        check(!closed.get()) { "sing-box tunnel is closed" }
        val server = checkNotNull(commandServer) { "sing-box command server is not running" }
        // The core owns a dup() of the previous TUN fd. Release only the Android
        // adapter's original descriptor before StartOrReloadService tears down the
        // old instance and asks openTun() to establish its replacement.
        releaseTunDescriptor()
        serviceStopped = false
        try {
            server.startOrReloadService(
                config,
                OverrideOptions().apply {
                    autoRedirect = false
                    includePackage = StringArray(emptyList())
                    excludePackage = StringArray(emptyList())
                },
            )
            check(!serviceStopped) { "sing-box stopped while reconnecting" }
        } catch (error: Throwable) {
            // A failed reload may already have created a replacement TUN before
            // startup failed. Stop the managed service before releasing that fd.
            runCatching { server.closeService() }
            releaseTunDescriptor()
            releaseDefaultInterfaceListener()
            throw error
        }
    }

    private fun openTun(options: TunOptions): Int {
        check(!closed.get()) { "sing-box tunnel is closed" }
        check(tunDescriptor == null) { "sing-box requested a second TUN before closing the first" }
        if (VpnService.prepare(service) != null) error("Android VPN permission is missing")

        val mtu = options.mtu.takeIf { it in 576..9000 } ?: 1500
        val configureIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val configureIntent = PendingIntent.getActivity(
            service,
            43,
            Intent(service, MainActivity::class.java),
            configureIntentFlags,
        )
        val builder = service.Builder()
            .setSession("VANTIS")
            .setConfigureIntent(configureIntent)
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

        val autoRoute = options.autoRoute
        if (autoRoute) {
            if (options.dnsMode.value != Libbox.DNSModeDisabled) {
                val dnsServers = options.dnsServerAddress
                var addedDnsServers = 0
                while (dnsServers.hasNext()) {
                    val dnsServer = dnsServers.next()
                    if (dnsServer.isNotBlank()) {
                        builder.addDnsServer(dnsServer)
                        addedDnsServers++
                    }
                }
                check(addedDnsServers > 0) {
                    "sing-box DNS mode is enabled but no usable TUN DNS server was provided"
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
                // Never silently include an application that libbox explicitly excluded.
                builder.addDisallowedApplication(packageName.toString())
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
        val server = commandServer
        commandServer = null
        // CloseService waits for an in-flight start/openTun callback to finish.
        // Only then is it safe to close the adapter's original TUN descriptor.
        if (server != null) runCatching { server.closeService() }
        releaseTunDescriptor()
        releaseDefaultInterfaceListener()
        if (server != null) runCatching { server.close() }
    }

    private fun releaseTunDescriptor() {
        val descriptor = tunDescriptor
        tunDescriptor = null
        runCatching { descriptor?.close() }
    }

    private fun releaseDefaultInterfaceListener() {
        val listener = synchronized(interfaceListenerLock) {
            defaultInterfaceListener.also { defaultInterfaceListener = null }
        }
        runCatching { listener?.close() }
    }

    // ConnectivityManager.allNetworks is deprecated on newer Android releases,
    // but this synchronous snapshot is required by libbox's getInterfaces callback.
    // NetworkCallback is asynchronous and cannot provide the complete snapshot here.
    @Suppress("DEPRECATION")
    private fun getInterfaces(): NetworkInterfaceIterator {
        val connectivity = service.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        // An enumeration failure must not be reported to libbox as a valid empty
        // interface snapshot: that can hide the physical network from the route engine.
        val javaInterfaces = checkNotNull(JavaNetworkInterface.getNetworkInterfaces()) {
            "Android returned no network-interface enumeration"
        }.toList()
        val result = connectivity.allNetworks.mapNotNull { network ->
            val properties = connectivity.getLinkProperties(network) ?: return@mapNotNull null
            val capabilities = connectivity.getNetworkCapabilities(network) ?: return@mapNotNull null
            val name = properties.interfaceName ?: return@mapNotNull null
            val networkInterface = javaInterfaces.firstOrNull { it.name == name } ?: return@mapNotNull null
            val type = when {
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Libbox.InterfaceTypeWIFI
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Libbox.InterfaceTypeCellular
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Libbox.InterfaceTypeEthernet
                else -> Libbox.InterfaceTypeOther
            }
            var flags = 0
            if (networkInterface.isUp) {
                flags = flags or OsConstants.IFF_UP or OsConstants.IFF_RUNNING
            }
            if (networkInterface.isLoopback) flags = flags or OsConstants.IFF_LOOPBACK
            if (networkInterface.isPointToPoint) flags = flags or OsConstants.IFF_POINTOPOINT
            if (networkInterface.supportsMulticast()) {
                flags = flags or OsConstants.IFF_MULTICAST
            }
            val addresses = networkInterface.interfaceAddresses.mapNotNull { item ->
                val address = item.address ?: return@mapNotNull null
                // Rebuild from raw bytes to remove any interface scope suffix
                // (for example, "%wlan0") before passing the prefix to libbox.
                val host = InetAddress.getByAddress(address.address).hostAddress
                "$host/${item.networkPrefixLength}"
            }
            val gateways = properties.routes
                .filter { it.destination.prefixLength == 0 }
                .mapNotNull { it.gateway }
                .filterNot { it.isAnyLocalAddress }
                .mapNotNull { it.hostAddress }
            LibboxNetworkInterface().apply {
                index = networkInterface.index
                mtu = networkInterface.mtu
                this.name = name
                this.addresses = StringArray(addresses)
                this.flags = flags
                this.type = type
                this.dnsServer = StringArray(properties.dnsServers.mapNotNull { it.hostAddress })
                this.gateway = StringArray(gateways)
                this.metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            }
        }.toList()
        val iterator = result.iterator()
        return proxy(NetworkInterfaceIterator::class.java) { method, _ ->
            when (method.name) {
                "hasNext" -> iterator.hasNext()
                "next" -> if (iterator.hasNext()) iterator.next() else null
                else -> throw UnsupportedOperationException("Unsupported NetworkInterfaceIterator callback: ${method.name}")
            }
        }
    }

    private fun invokeInterfaceListenerUpdate(
        listener: Any,
        interfaceName: String,
        interfaceIndex: Int,
        isExpensive: Boolean,
        isConstrained: Boolean,
    ) {
        val method = listener.javaClass.methods.firstOrNull {
            it.name == "updateDefaultInterface" && it.parameterCount == 4
        } ?: error("libbox interface listener does not expose updateDefaultInterface")
        method.invoke(listener, interfaceName, interfaceIndex, isExpensive, isConstrained)
    }

    private fun closeInterfaceListener(listener: Any) {
        val method = listener.javaClass.methods.firstOrNull {
            it.name == "close" && it.parameterCount == 0
        } ?: error("libbox interface listener does not expose close")
        method.invoke(listener)
    }

    private fun updateDefaultInterface() {
        val listener = synchronized(interfaceListenerLock) { defaultInterfaceListener } ?: return
        val connectivity = service.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = connectivity.activeNetwork
        val name = network?.let { connectivity.getLinkProperties(it)?.interfaceName }.orEmpty()
        val index = if (name.isBlank()) -1 else runCatching {
            JavaNetworkInterface.getByName(name)?.index ?: -1
        }.getOrDefault(-1)
        runCatching {
            listener.use { invokeInterfaceListenerUpdate(it, name, index, false, false) }
        }.onFailure {
            onLog("Could not update sing-box default network interface")
        }
    }

    private fun readList(target: Any, property: String): List<Any> {
        val value = checkNotNull(invokeGetter(target, property)) {
            "libbox returned null for required iterator '$property'"
        }
        when (value) {
            is Iterable<*> -> return value.mapIndexed { index, item ->
                checkNotNull(item) { "libbox iterator '$property' returned null at index $index" }
            }
            is Array<*> -> return value.mapIndexed { index, item ->
                checkNotNull(item) { "libbox array '$property' contained null at index $index" }
            }
        }
        val hasNext = value.javaClass.methods.firstOrNull { it.name == "hasNext" && it.parameterCount == 0 }
            ?: error("libbox iterator '$property' has no hasNext() method")
        val next = value.javaClass.methods.firstOrNull { it.name == "next" && it.parameterCount == 0 }
            ?: error("libbox iterator '$property' has no next() method")
        val result = mutableListOf<Any>()
        while (hasNext.invoke(value) as? Boolean
                ?: error("libbox iterator '$property'.hasNext() did not return Boolean")) {
            result += checkNotNull(next.invoke(value)) {
                "libbox iterator '$property' returned null before exhaustion"
            }
        }
        return result
    }

    private fun readString(target: Any, property: String): String =
        invokeGetter(target, property) as? String
            ?: error("libbox property '$property' was null or was not a String")

    private class StringArray(private val values: List<String>) : StringIterator {
        private var index = 0

        override fun len(): Int = values.size - index
        override fun hasNext(): Boolean = index < values.size
        override fun next(): String = if (index < values.size) values[index++] else ""
    }

    private fun readInt(target: Any, property: String): Int {
        val value = invokeGetter(target, property) as? Number
            ?: error("libbox property '$property' was null or was not numeric")
        val longValue = value.toLong()
        check(longValue in Int.MIN_VALUE..Int.MAX_VALUE) {
            "libbox property '$property' is outside the Android integer range"
        }
        return longValue.toInt()
    }

    private fun invokeGetter(target: Any, property: String): Any? {
        val suffix = property.replaceFirstChar { it.uppercase() }
        val method = target.javaClass.methods.firstOrNull {
            it.parameterCount == 0 && (it.name == "get$suffix" || it.name == "is$suffix" || it.name == property)
        } ?: error("libbox type ${target.javaClass.name} has no getter for '$property'")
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
            ?: error("Could not create ${type.simpleName} platform callback proxy")
    }

    private class InterfaceListenerLease(
        val value: Any,
        private val closeValue: (Any) -> Unit,
    ) {
        private var active = 1

        @Volatile
        private var isClosed = false

        fun <T> use(block: (Any) -> T): T? {
            synchronized(this) {
                if (isClosed) return null
                active++
            }
            return try {
                block(value)
            } finally {
                val shouldClose = synchronized(this) {
                    --active == 0
                }
                if (shouldClose) closeValue(value)
            }
        }

        fun close() {
            val shouldClose = synchronized(this) {
                if (isClosed) return
                isClosed = true
                --active == 0
            }
            if (shouldClose) closeValue(value)
        }
    }

}
