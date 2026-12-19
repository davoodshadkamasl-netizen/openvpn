package com.smhasnan.openvpn.config

import org.json.JSONException
import org.json.JSONObject

/** Structural validation; ConfigImporter also invokes the pinned Libbox checkConfig(). */
object SingBoxConfigValidator {
    private val supportedOutboundTypes = setOf("shadowsocks", "vmess", "vless", "trojan", "hysteria", "hysteria2", "tuic", "socks", "http", "ssh")
    data class Result(val protocol: String, val serverHost: String?, val serverPort: String?)

    fun validate(source: String): Result {
        require(source.isNotBlank()) { "The JSON configuration is empty." }
        require(source.toByteArray(Charsets.UTF_8).size <= ImportFilePolicy.MAX_FILE_BYTES) { "The JSON configuration is too large." }
        val root = try { JSONObject(source) } catch (_: JSONException) {
            throw IllegalArgumentException("The selected file is not valid JSON.")
        }
        val endpointArray = root.optJSONArray("endpoints")
        if (endpointArray != null) {
            val wg = (0 until endpointArray.length()).mapNotNull { endpointArray.optJSONObject(it) }
                .firstOrNull { it.optString("type").equals("wireguard", true) }
            if (wg != null) {
                require(wg.optString("private_key").isNotBlank()) { "The WireGuard endpoint has no private_key." }
                require(wg.optJSONArray("address")?.length()?.let { it > 0 } == true) { "The WireGuard endpoint has no interface address." }
                val peers = wg.optJSONArray("peers")
                require(peers != null && peers.length() > 0) { "The WireGuard endpoint has no peers." }
                val peer = peers.getJSONObject(0)
                require(peer.optString("public_key").isNotBlank()) { "The WireGuard peer has no public_key." }
                require(peer.optJSONArray("allowed_ips")?.length()?.let { it > 0 } == true) { "The WireGuard peer has no allowed_ips." }
                // Preserve Cloudflare WARP identity after generated-config validation.
                // The importer stores this Result rather than the parser label.
                val peerAddress = peer.optString("address")
                val protocol = if (peerAddress.equals("engage.cloudflareclient.com", ignoreCase = true) ||
                    peerAddress.endsWith(".engage.cloudflareclient.com", ignoreCase = true)) "WARP" else "WIREGUARD"
                return Result(protocol, peerAddress.takeIf { it.isNotBlank() },
                    peer.optInt("port", -1).takeIf { it in 1..65535 }?.toString())
            }
        }
        val outbounds = root.optJSONArray("outbounds")
            ?: throw IllegalArgumentException("This JSON is not a sing-box configuration: outbounds is missing.")
        require(outbounds.length() > 0) { "The sing-box configuration has no outbounds." }
        val selected = (0 until outbounds.length()).mapNotNull { outbounds.optJSONObject(it) }
            .firstOrNull { it.optString("type").lowercase() in supportedOutboundTypes }
            ?: throw IllegalArgumentException("No supported sing-box outbound was found.")
        val type = selected.optString("type").lowercase()
        require(selected.optString("server").isNotBlank()) { "The " + type + " outbound is missing its server address." }
        val port = selected.optInt("server_port", -1)
        require(port in 1..65535) { "The " + type + " outbound has an invalid or missing server_port." }
        return Result(type.uppercase(), selected.getString("server"), port.toString())
    }
}
