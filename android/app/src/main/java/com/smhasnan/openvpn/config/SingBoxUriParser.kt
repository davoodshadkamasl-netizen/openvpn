package com.smhasnan.openvpn.config

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Converts common share links into a minimal sing-box 1.14.x Android TUN config.
 * Unsupported URI options are rejected instead of silently discarded.
 */
object SingBoxUriParser {
    data class Parsed(val config: String, val protocol: String, val serverHost: String, val serverPort: Int)

    fun parseSubscription(source: String): List<Parsed> {
        require(source.toByteArray(Charsets.UTF_8).size <= ImportFilePolicy.MAX_FILE_BYTES) { "The subscription file is too large." }
        // Providers commonly publish either a plain list of share URIs or a
        // Base64-encoded list. Decode only when the input does not already contain
        // a recognized URI; never silently discard an unrecognized plain-text file.
        val rawLines = source.lineSequence().map(String::trim)
            .filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
        val hasShareUri = rawLines.any { line ->
            val scheme = line.substringBefore("://", "").lowercase()
            scheme in setOf("vless", "vmess", "trojan", "ss", "hysteria2")
        }
        val subscriptionText = if (hasShareUri) source else {
            runCatching { decodeBase64(source) }.getOrNull() ?: source
        }
        val links = subscriptionText.lineSequence().map(String::trim)
            .filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
        require(links.isNotEmpty()) { "The subscription file contains no proxy links." }
        require(links.size <= MAX_SUBSCRIPTION_ENTRIES) { "The subscription contains too many entries." }
        return links.mapIndexed { index, link ->
            try { parse(link) } catch (error: IllegalArgumentException) {
                throw IllegalArgumentException("Entry ${index + 1}: ${error.message ?: "unsupported proxy link"}")
            }
        }
    }

    fun parse(source: String): Parsed {
        val text = source.trim()
        require(text.isNotEmpty()) { "The proxy link is empty." }
        require(text.length <= ImportFilePolicy.MAX_FILE_BYTES) { "The proxy link is too large." }
        val scheme = text.substringBefore("://", "").lowercase()
        val outbound = when (scheme) {
            "vless" -> parseVless(text)
            "vmess" -> parseVmess(text)
            "trojan" -> parseTrojan(text)
            "ss" -> parseShadowsocks(text)
            "hysteria2" -> parseHysteria2(text)
            else -> throw IllegalArgumentException("Unsupported link scheme. Supported links: vless://, vmess://, trojan://, ss:// and hysteria2://.")
        }
        return Parsed(buildConfig(outbound), outbound.getString("type").uppercase(), outbound.getString("server"), outbound.getInt("server_port"))
    }


    /** Convert a standard wg-quick .conf into the sing-box 1.14 WireGuard endpoint format. */
    fun parseWireGuardConfig(source: String): Parsed {
        require(source.toByteArray(Charsets.UTF_8).size <= ImportFilePolicy.MAX_FILE_BYTES) {
            "The WireGuard configuration is too large."
        }
        val sections = mutableListOf<Pair<String, MutableMap<String, String>>>()
        var current: MutableMap<String, String>? = null
        source.lineSequence().forEachIndexed { index, raw ->
            val line = raw.substringBefore('#').substringBefore(';').trim()
            if (line.isEmpty()) return@forEachIndexed
            if (line.startsWith("[") && line.endsWith("]")) {
                val name = line.substring(1, line.length - 1).trim()
                require(name.equals("Interface", true) || name.equals("Peer", true)) {
                    "Unsupported WireGuard section at line " + (index + 1)
                }
                current = linkedMapOf()
                sections += name to current!!
            } else {
                val target = current ?: throw IllegalArgumentException("WireGuard setting appears before [Interface].")
                val split = line.indexOf('=')
                require(split > 0) { "Invalid WireGuard setting at line " + (index + 1) }
                val key = line.substring(0, split).trim().lowercase()
                val value = line.substring(split + 1).trim()
                require(value.isNotEmpty()) { "WireGuard setting '" + key + "' is empty." }
                require(target.put(key, value) == null) { "Duplicate WireGuard setting '" + key + "'." }
            }
        }
        val interfaces = sections.filter { it.first.equals("Interface", true) }
        val peers = sections.filter { it.first.equals("Peer", true) }
        require(interfaces.size == 1) { "WireGuard configuration must contain exactly one [Interface] section." }
        require(peers.isNotEmpty()) { "WireGuard configuration has no [Peer] section." }
        val iface = interfaces.single().second
        val interfaceKeys = setOf("privatekey", "address", "dns", "mtu", "listenport", "table")
        require((iface.keys - interfaceKeys).isEmpty()) { "Unsupported [Interface] setting: " + (iface.keys - interfaceKeys).first() }
        val privateKey = iface["privatekey"].orEmpty()
        require(isWireGuardKey(privateKey)) { "WireGuard PrivateKey must be a valid 32-byte Base64 key." }
        val addresses = splitCsv(iface["address"].orEmpty())
        require(addresses.isNotEmpty() && addresses.all(::isIpPrefix)) { "WireGuard Address must contain valid IP prefixes." }
        val mtu = iface["mtu"]?.toIntOrNull() ?: 1408
        require(mtu in 576..9000) { "WireGuard MTU is invalid." }

        val peerArray = JSONArray()
        var firstHost: String? = null
        var firstPort: Int? = null
        peers.forEachIndexed { index, section ->
            val peer = section.second
            val peerKeys = setOf("publickey", "presharedkey", "allowedips", "endpoint", "persistentkeepalive")
            require((peer.keys - peerKeys).isEmpty()) { "Unsupported [Peer] setting: " + (peer.keys - peerKeys).first() }
            val publicKey = peer["publickey"].orEmpty()
            require(isWireGuardKey(publicKey)) { "WireGuard Peer " + (index + 1) + " has an invalid PublicKey." }
            val endpoint = parseWireGuardEndpoint(peer["endpoint"].orEmpty())
            val allowed = splitCsv(peer["allowedips"].orEmpty())
            require(allowed.isNotEmpty() && allowed.all(::isIpPrefix)) { "WireGuard Peer " + (index + 1) + " has invalid AllowedIPs." }
            val keepalive = peer["persistentkeepalive"]?.toIntOrNull() ?: 0
            require(keepalive in 0..65535) { "WireGuard PersistentKeepalive is invalid." }
            val item = JSONObject().put("address", endpoint.first).put("port", endpoint.second)
                .put("public_key", publicKey).put("allowed_ips", JSONArray(allowed))
                .put("persistent_keepalive_interval", keepalive)
            peer["presharedkey"]?.let {
                require(isWireGuardKey(it)) { "WireGuard Peer " + (index + 1) + " has an invalid PresharedKey." }
                item.put("pre_shared_key", it)
            }
            peerArray.put(item)
            if (firstHost == null) { firstHost = endpoint.first; firstPort = endpoint.second }
        }
        val endpoint = JSONObject().put("type", "wireguard").put("tag", "wg-ep").put("system", false)
            .put("mtu", mtu).put("address", JSONArray(addresses)).put("private_key", privateKey).put("peers", peerArray)
        val dnsAddresses = splitCsv(iface["dns"].orEmpty())
        require(dnsAddresses.all(::isIpAddress)) { "WireGuard DNS must contain IP addresses in this build." }
        val dnsServers = JSONArray()
        if (dnsAddresses.isEmpty()) {
            dnsServers.put(JSONObject().put("type", "https").put("tag", "remote").put("server", "1.1.1.1")
                .put("server_port", 443).put("path", "/dns-query")
                .put("tls", JSONObject().put("enabled", true).put("server_name", "cloudflare-dns.com")).put("detour", "wg-ep"))
        } else {
            dnsAddresses.forEachIndexed { index, address ->
                dnsServers.put(JSONObject().put("type", "udp").put("tag", "wg-dns-" + index)
                    .put("server", address).put("server_port", 53).put("detour", "wg-ep"))
            }
        }
        val config = JSONObject().put("log", JSONObject().put("level", "warn"))
            .put("dns", JSONObject().put("servers", dnsServers).put("final", dnsServers.getJSONObject(0).getString("tag")))
            .put("inbounds", JSONArray().put(JSONObject().put("type", "tun").put("tag", "tun-in")
                .put("address", JSONArray().put("172.19.0.1/30").put("fdfe:dcba:9876::1/126"))
                .put("mtu", 1400).put("auto_route", true).put("stack", "system").put("dns_mode", "hijack")))
            .put("endpoints", JSONArray().put(endpoint))
            .put("outbounds", JSONArray().put(JSONObject().put("type", "direct").put("tag", "direct"))
                .put(JSONObject().put("type", "block").put("tag", "block")))
            .put("route", JSONObject().put("final", "wg-ep"))
        val protocol = if (isCloudflareWarpEndpoint(firstHost!!)) "WARP" else "WIREGUARD"
        return Parsed(config.toString(), protocol, firstHost, firstPort!!)
    }

    private fun isCloudflareWarpEndpoint(host: String): Boolean =
        host.equals("engage.cloudflareclient.com", ignoreCase = true) ||
            host.endsWith(".engage.cloudflareclient.com", ignoreCase = true)

    private fun splitCsv(value: String): List<String> = value.split(',').map(String::trim).filter(String::isNotEmpty)
    private fun isWireGuardKey(value: String): Boolean = runCatching { Base64.getDecoder().decode(value).size == 32 }.getOrDefault(false)
    private fun isIpAddress(value: String): Boolean = value.matches(Regex("(?i)(?:[0-9]{1,3}\\.){3}[0-9]{1,3}|[0-9a-f:]+"))
    private fun isIpPrefix(value: String): Boolean {
        val address = value.substringBefore('/')
        val prefix = value.substringAfter('/', "").takeIf { it.isNotEmpty() }?.toIntOrNull()
        if (!isIpAddress(address)) return false
        return if (address.contains(':')) prefix == null || prefix in 0..128 else prefix == null || prefix in 0..32
    }
    private fun parseWireGuardEndpoint(value: String): Pair<String, Int> {
        val text = value.trim()
        val match = Regex("^\\[([^]]+)]:(\\d{1,5})$").matchEntire(text)
            ?: Regex("^([^:\\[\\]]+):(\\d{1,5})$").matchEntire(text)
            ?: throw IllegalArgumentException("WireGuard Peer Endpoint must be host:port (IPv6 must use brackets).")
        val port = match.groupValues[2].toInt()
        require(port in 1..65535) { "WireGuard Peer Endpoint port is invalid." }
        return match.groupValues[1] to port
    }

    private fun parseVless(text: String): JSONObject {
        val uri = parseUri(text, "vless")
        val uuid = decode(uri.rawUserInfo.orEmpty())
        require(uuid.matches(UUID_PATTERN)) { "VLESS link has an invalid UUID." }
        val query = query(uri)
        require(query["allowInsecure"] !in setOf("1", "true", "yes")) { "VLESS link disables TLS certificate verification. Import was rejected." }
        require(query["encryption"].isNullOrBlank() || query["encryption"] == "none") { "VLESS encryption other than none is not supported." }
        val outbound = baseOutbound("vless", uri).put("uuid", uuid)
        val flow = query["flow"].orEmpty()
        require(flow.isEmpty() || flow == "xtls-rprx-vision") { "Unsupported VLESS flow: $flow." }
        if (flow.isNotEmpty()) outbound.put("flow", flow)
        applyTransport(outbound, query)
        applyTls(outbound, query, required = false)
        return outbound
    }

    private fun parseVmess(text: String): JSONObject {
        val encoded = text.substringAfter("://").substringBefore('#').trim()
        require(encoded.isNotEmpty()) { "VMess link has no encoded payload." }
        val data = try { JSONObject(decodeBase64(encoded)) } catch (_: Exception) {
            throw IllegalArgumentException("VMess payload is not valid Base64 JSON.")
        }
        val host = data.optString("add").trim()
        val port = data.optString("port").toIntOrNull()
        val uuid = data.optString("id").trim()
        require(host.isNotEmpty() && port != null && port in 1..65535) { "VMess link has an invalid server or port." }
        require(uuid.matches(UUID_PATTERN)) { "VMess link has an invalid UUID." }
        require(data.optString("allowInsecure") !in setOf("1", "true")) { "VMess link disables TLS certificate verification. Import was rejected." }
        val outbound = JSONObject()
            .put("type", "vmess").put("tag", "proxy").put("server", host).put("server_port", port)
            .put("uuid", uuid).put("security", data.optString("scy").ifBlank { "auto" })
            .put("alter_id", data.optInt("aid", 0))
        val options = mapOf(
            "type" to data.optString("net").ifBlank { "tcp" },
            "path" to data.optString("path"),
            "host" to data.optString("host"),
            "sni" to data.optString("sni").ifBlank { data.optString("host") },
            "fp" to data.optString("fp"),
            "security" to data.optString("tls"),
        )
        applyTransport(outbound, options)
        applyTls(outbound, options, required = false)
        return outbound
    }

    private fun parseTrojan(text: String): JSONObject {
        val uri = parseUri(text, "trojan")
        val password = decode(uri.rawUserInfo.orEmpty())
        require(password.isNotBlank() && !password.contains(':')) { "Trojan link has an invalid password." }
        val query = query(uri)
        require(query["allowInsecure"] !in setOf("1", "true", "yes")) { "Trojan link disables TLS certificate verification. Import was rejected." }
        val outbound = baseOutbound("trojan", uri).put("password", password)
        applyTransport(outbound, query)
        applyTls(outbound, query, required = true)
        return outbound
    }

    private fun parseShadowsocks(text: String): JSONObject {
        val body = text.substringAfter("://").substringBefore('#')
        val at = body.lastIndexOf('@')
        val normalized = if (at < 0) decodeBase64(body) else body
        val uri = parseUri("ss://$normalized", "ss")
        var credentials = decode(uri.rawUserInfo.orEmpty())
        if (!credentials.contains(':')) credentials = decodeBase64(credentials)
        val split = credentials.indexOf(':')
        require(split > 0 && split < credentials.lastIndex) { "Shadowsocks credentials must be method:password." }
        val method = credentials.substring(0, split)
        val password = credentials.substring(split + 1)
        require(method.matches(Regex("[A-Za-z0-9_-]{2,40}"))) { "Shadowsocks cipher method is invalid." }
        val query = query(uri)
        require(query["plugin"].isNullOrBlank()) { "Shadowsocks SIP003 plugins are not supported yet; the plugin option was not ignored." }
        return baseOutbound("shadowsocks", uri).put("method", method).put("password", password)
    }

    private fun parseHysteria2(text: String): JSONObject {
        val uri = parseUri(text, "hysteria2")
        val password = decode(uri.rawUserInfo.orEmpty())
        require(password.isNotBlank()) { "Hysteria2 link has no password." }
        val options = query(uri)
        require(options["insecure"] !in setOf("1", "true", "yes")) {
            "Hysteria2 link disables TLS certificate verification. Import was rejected."
        }
        val outbound = baseOutbound("hysteria2", uri).put("password", password)
        val tls = JSONObject().put("enabled", true)
        options["sni"]?.takeIf(String::isNotBlank)?.let { tls.put("server_name", it) }
        options["alpn"]?.takeIf(String::isNotBlank)?.let {
            tls.put("alpn", JSONArray(it.split(',').map(String::trim).filter(String::isNotEmpty)))
        }
        outbound.put("tls", tls)
        val obfsType = options["obfs"].orEmpty()
        val obfsPassword = options["obfs-password"].orEmpty()
        require(obfsType.isEmpty() == obfsPassword.isEmpty()) {
            "Hysteria2 obfuscation requires both obfs and obfs-password."
        }
        if (obfsType.isNotEmpty()) {
            require(obfsType == "salamander") { "Unsupported Hysteria2 obfuscation: $obfsType." }
            outbound.put("obfs", JSONObject().put("type", "salamander").put("password", obfsPassword))
        }
        return outbound
    }

    private fun baseOutbound(type: String, uri: URI): JSONObject {
        val host = uri.host?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("Proxy link has no valid server host.")
        val port = uri.port
        require(port in 1..65535) { "Proxy link has an invalid server port." }
        return JSONObject().put("type", type).put("tag", "proxy").put("server", host).put("server_port", port)
    }

    private fun applyTls(outbound: JSONObject, options: Map<String, String>, required: Boolean) {
        val security = options["security"].orEmpty().lowercase()
        val enabled = required || security == "tls" || security == "reality" || options["tls"] == "tls" || options["tls"] == "1"
        if (!enabled) {
            require(security.isEmpty() || security == "none") { "Unsupported TLS mode: $security." }
            return
        }
        val tls = JSONObject().put("enabled", true)
        options["sni"]?.takeIf(String::isNotBlank)?.let { tls.put("server_name", it) }
        options["alpn"]?.takeIf(String::isNotBlank)?.let { tls.put("alpn", JSONArray(it.split(',').map(String::trim).filter(String::isNotEmpty))) }
        options["fp"]?.takeIf(String::isNotBlank)?.let { tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", it)) }
        if (security == "reality") {
            val publicKey = options["pbk"].orEmpty()
            require(publicKey.isNotBlank()) { "REALITY link is missing its public key (pbk)." }
            tls.put("reality", JSONObject().put("enabled", true).put("public_key", publicKey).put("short_id", options["sid"].orEmpty()))
        }
        outbound.put("tls", tls)
    }

    private fun applyTransport(outbound: JSONObject, options: Map<String, String>) {
        when (val network = options["type"].orEmpty().ifBlank { "tcp" }.lowercase()) {
            "tcp" -> Unit
            "ws" -> {
                val transport = JSONObject().put("type", "ws")
                options["path"]?.takeIf(String::isNotBlank)?.let { transport.put("path", it) }
                options["host"]?.takeIf(String::isNotBlank)?.let { transport.put("headers", JSONObject().put("Host", it)) }
                outbound.put("transport", transport)
            }
            "grpc" -> {
                val service = options["serviceName"] ?: options["service_name"] ?: options["path"].orEmpty().trim('/')
                outbound.put("transport", JSONObject().put("type", "grpc").put("service_name", service))
            }
            else -> throw IllegalArgumentException("Unsupported transport '$network'. Supported transports are tcp, ws and grpc.")
        }
    }

    private fun buildConfig(proxy: JSONObject): String {
        val config = JSONObject()
            .put("log", JSONObject().put("level", "warn"))
            .put("dns", JSONObject()
                .put("servers", JSONArray()
                    .put(JSONObject().put("type", "local").put("tag", "bootstrap"))
                    .put(JSONObject().put("type", "https").put("tag", "remote").put("server", "1.1.1.1")
                        .put("server_port", 443).put("path", "/dns-query")
                        .put("tls", JSONObject().put("enabled", true).put("server_name", "cloudflare-dns.com"))
                        .put("detour", "proxy"))
                ).put("final", "remote").put("strategy", "prefer_ipv4"))
            .put("inbounds", JSONArray().put(JSONObject()
                .put("type", "tun").put("tag", "tun-in")
                .put("address", JSONArray().put("172.19.0.1/30").put("fdfe:dcba:9876::1/126"))
                .put("mtu", 1400).put("auto_route", true)
                .put("stack", "system").put("dns_mode", "hijack")))
            .put("outbounds", JSONArray().put(proxy)
                .put(JSONObject().put("type", "direct").put("tag", "direct"))
                .put(JSONObject().put("type", "block").put("tag", "block")))
            .put("route", JSONObject().put("final", "proxy").put("auto_detect_interface", true))
        if (!proxy.getString("server").matches(IP_LITERAL)) proxy.put("domain_resolver", "bootstrap")
        return config.toString()
    }

    private fun parseUri(text: String, expectedScheme: String): URI {
        val parsed = try { URI(text) } catch (_: Exception) { throw IllegalArgumentException("The $expectedScheme link is malformed.") }
        require(parsed.scheme.equals(expectedScheme, ignoreCase = true)) { "Invalid $expectedScheme link." }
        return parsed
    }

    private fun query(uri: URI): Map<String, String> {
        if (uri.rawQuery.isNullOrBlank()) return emptyMap()
        return uri.rawQuery.split('&').associate { decode(it.substringBefore('=')) to decode(it.substringAfter('=', "")) }
    }

    private fun decode(value: String): String = URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name())

    private fun decodeBase64(value: String): String {
        // Subscription providers may wrap Base64 across lines or use Base64URL.
        val normalized = value.filterNot(Char::isWhitespace).replace('-', '+').replace('_', '/')
        val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
        return try { String(Base64.getDecoder().decode(padded), StandardCharsets.UTF_8).trim() }
        catch (_: Exception) { throw IllegalArgumentException("The encoded proxy link is not valid Base64.") }
    }

    private val UUID_PATTERN = Regex("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val IP_LITERAL = Regex("(?i)(?:[0-9]{1,3}\\.){3}[0-9]{1,3}|[0-9a-f:]+")
    private const val MAX_SUBSCRIPTION_ENTRIES = 200
}
