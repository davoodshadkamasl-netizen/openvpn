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
        val links = source.lineSequence().map(String::trim)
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
            else -> throw IllegalArgumentException("Unsupported link scheme. Supported links: vless://, vmess://, trojan:// and ss://.")
        }
        return Parsed(buildConfig(outbound), outbound.getString("type").uppercase(), outbound.getString("server"), outbound.getInt("server_port"))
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
                .put("mtu", 1400).put("auto_route", true).put("strict_route", true)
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
        val normalized = value.replace('-', '+').replace('_', '/')
        val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
        return try { String(Base64.getDecoder().decode(padded), StandardCharsets.UTF_8).trim() }
        catch (_: Exception) { throw IllegalArgumentException("The encoded proxy link is not valid Base64.") }
    }

    private val UUID_PATTERN = Regex("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val IP_LITERAL = Regex("(?i)(?:[0-9]{1,3}\\.){3}[0-9]{1,3}|[0-9a-f:]+")
    private const val MAX_SUBSCRIPTION_ENTRIES = 200
}
