package com.smhasnan.openvpn.config

import org.json.JSONException
import org.json.JSONObject
import io.nekohasekai.libbox.checkConfig

/**
 * Conservative structural validation for sing-box JSON imports.
 *
 * This does not replace Libbox's runtime parser. A profile is marked SING_BOX
 * only when it has a recognizable sing-box outbound endpoint and required
 * endpoint fields. Full schema validation happens when the engine is started.
 */
object SingBoxConfigValidator {
    private val endpointTypes = setOf(
        "shadowsocks", "vmess", "vless", "trojan", "hysteria", "hysteria2",
        "tuic", "socks", "http", "ssh", "wireguard",
    )

    data class Result(
        val protocol: String,
        val serverHost: String?,
        val serverPort: String?,
    )

    fun validate(source: String): Result {
        require(source.isNotBlank()) { "The JSON configuration is empty." }
        require(source.toByteArray(Charsets.UTF_8).size <= ImportFilePolicy.MAX_FILE_BYTES) {
            "The JSON configuration is too large."
        }
        val root = try {
            JSONObject(source)
        } catch (_: JSONException) {
            throw IllegalArgumentException("The selected file is not valid JSON.")
        }
        val outbounds = root.optJSONArray("outbounds")
            ?: throw IllegalArgumentException("This JSON is not a sing-box configuration: outbounds is missing.")
        require(outbounds.length() > 0) { "The sing-box configuration has no outbounds." }

        val endpoints = mutableListOf<JSONObject>()
        for (index in 0 until outbounds.length()) {
            val outbound = outbounds.optJSONObject(index) ?: continue
            val type = outbound.optString("type").lowercase()
            if (type in endpointTypes) endpoints += outbound
        }
        require(endpoints.isNotEmpty()) {
            "No supported sing-box outbound was found. Supported types include VLESS, VMess, Trojan, WireGuard and Shadowsocks."
        }

        // Structural checks provide useful import errors; Libbox validates the
        // complete schema and protocol-specific options without opening a TUN.
        try {
            checkConfig(source)
        } catch (error: Exception) {
            val detail = error.message.orEmpty()
                .replace(Regex("[\\r\\n\\t]+"), " ")
                .take(240)
            throw IllegalArgumentException(
                if (detail.isBlank()) "Libbox rejected this sing-box configuration."
                else "Libbox rejected this sing-box configuration: $detail",
            )
        }

        val selected = endpoints.first()
        val type = selected.optString("type").lowercase()
        if (type == "wireguard") {
            val peers = selected.optJSONArray("peers")
            require(peers != null && peers.length() > 0) {
                "The WireGuard outbound has no peers."
            }
        } else {
            require(selected.optString("server").isNotBlank()) {
                "The $type outbound is missing its server address."
            }
            val port = selected.optInt("server_port", -1)
            require(port in 1..65535) {
                "The $type outbound has an invalid or missing server_port."
            }
        }
        val host = selected.optString("server").takeIf { it.isNotBlank() }
        val port = selected.optInt("server_port", -1).takeIf { it in 1..65535 }?.toString()
        return Result(type.uppercase(), host, port)
    }
}
