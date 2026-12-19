package com.smhasnan.openvpn.config

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class SingBoxUriParserTest {
    @Test fun parsesVlessTlsWebSocketLinkIntoTunConfig() {
        val parsed = SingBoxUriParser.parse("vless://123e4567-e89b-12d3-a456-426614174000@edge.example.com:443?encryption=none&security=tls&sni=cdn.example.com&type=ws&host=cdn.example.com&path=%2Fv1#edge")
        val root = JSONObject(parsed.config)
        val outbound = root.getJSONArray("outbounds").getJSONObject(0)
        assertEquals("vless", outbound.getString("type"))
        assertEquals("edge.example.com", outbound.getString("server"))
        assertEquals("ws", outbound.getJSONObject("transport").getString("type"))
        assertEquals("cdn.example.com", outbound.getJSONObject("tls").getString("server_name"))
        assertEquals("tun", root.getJSONArray("inbounds").getJSONObject(0).getString("type"))
    }

    @Test fun parsesVmessBase64Json() {
        val payload = Base64.getEncoder().encodeToString("""{"add":"vmess.example.com","port":"8443","id":"123e4567-e89b-12d3-a456-426614174000","aid":"0","net":"tcp","tls":"tls","sni":"vmess.example.com"}""".toByteArray())
        val parsed = SingBoxUriParser.parse("vmess://$payload")
        assertEquals("VMESS", parsed.protocol)
        assertEquals(8443, parsed.serverPort)
    }


    @Test fun parsesHysteria2TlsAndSalamanderObfuscation() {
        val parsed = SingBoxUriParser.parse(
            "hysteria2://secret%2Bpassword@edge.example.net:443/?sni=cdn.example.net&obfs=salamander&obfs-password=mask"
        )
        val config = JSONObject(parsed.config)
        val outbound = config.getJSONArray("outbounds").getJSONObject(0)
        assertEquals("HYSTERIA2", parsed.protocol)
        assertEquals("secret+password", outbound.getString("password"))
        assertEquals("cdn.example.net", outbound.getJSONObject("tls").getString("server_name"))
        assertEquals("salamander", outbound.getJSONObject("obfs").getString("type"))
    }

    @Test fun rejectsHysteria2WithInsecureTls() {
        val error = runCatching {
            SingBoxUriParser.parse("hysteria2://secret@edge.example.net:443/?insecure=1")
        }.exceptionOrNull()
        assertEquals("Hysteria2 link disables TLS certificate verification. Import was rejected.", error?.message)
    }

    @Test fun parsesTrojanAndShadowsocksLinks() {
        val trojan = SingBoxUriParser.parse("trojan://secret@trojan.example.com:443?sni=trojan.example.com")
        assertEquals("TROJAN", trojan.protocol)
        val ssPayload = Base64.getEncoder().encodeToString("aes-128-gcm:secret@ss.example.com:8388".toByteArray())
        val ss = SingBoxUriParser.parse("ss://$ssPayload")
        assertEquals("SHADOWSOCKS", ss.protocol)
        assertEquals(8388, ss.serverPort)
    }

    @Test fun rejectsInsecureTlsAndUnsupportedTransport() {
        val insecure = runCatching { SingBoxUriParser.parse("trojan://secret@edge.example.com:443?allowInsecure=1") }.exceptionOrNull()
        assertTrue(insecure?.message?.contains("verification") == true)
        val transport = runCatching { SingBoxUriParser.parse("vless://123e4567-e89b-12d3-a456-426614174000@edge.example.com:443?type=httpupgrade") }.exceptionOrNull()
        assertTrue(transport?.message?.contains("Unsupported transport") == true)
    }

    @Test fun preservesPlusInSip002CredentialsAndRejectsVlessInsecureFlag() {
        val userInfo = Base64.getEncoder().encodeToString("aes-128-gcm:p+ass".toByteArray())
        val parsed = SingBoxUriParser.parse("ss://$userInfo@ss.example.com:8388")
        val outbound = JSONObject(parsed.config).getJSONArray("outbounds").getJSONObject(0)
        assertEquals("p+ass", outbound.getString("password"))

        val insecure = runCatching {
            SingBoxUriParser.parse("vless://123e4567-e89b-12d3-a456-426614174000@edge.example.com:443?security=tls&allowInsecure=1")
        }.exceptionOrNull()
        assertTrue(insecure?.message?.contains("verification") == true)
    }

    @Test fun parsesSubscriptionEntriesSeparately() {
        val links = "vless://123e4567-e89b-12d3-a456-426614174000@one.example.com:443?security=tls\n# comment\ntrojan://pass@two.example.com:443"
        assertEquals(2, SingBoxUriParser.parseSubscription(links).size)
    }

    @Test fun parsesBase64EncodedSubscriptionAndWrappedBase64() {
        val links = "vless://123e4567-e89b-12d3-a456-426614174000@one.example.com:443?security=tls\\ntrojan://pass@two.example.com:443"
        val encoded = Base64.getEncoder().encodeToString(links.toByteArray())
        assertEquals(2, SingBoxUriParser.parseSubscription(encoded).size)

        val wrapped = encoded.chunked(24).joinToString("\\n")
        assertEquals(2, SingBoxUriParser.parseSubscription(wrapped).size)
    }
    @Test fun parsesStandardWireGuardConfigIntoSingBoxEndpoint() {
        val source = """
            [Interface]
            PrivateKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
            Address = 10.2.0.2/32
            DNS = 10.2.0.1
            MTU = 1420
            [Peer]
            PublicKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
            AllowedIPs = 0.0.0.0/0, ::/0
            Endpoint = 185.177.125.13:51820
            PersistentKeepalive = 25
        """.trimIndent()
        val parsed = SingBoxUriParser.parseWireGuardConfig(source)
        val root = JSONObject(parsed.config)
        val endpoint = root.getJSONArray("endpoints").getJSONObject(0)
        val peer = endpoint.getJSONArray("peers").getJSONObject(0)
        assertEquals("WIREGUARD", parsed.protocol)
        assertEquals("wireguard", endpoint.getString("type"))
        assertEquals("10.2.0.2/32", endpoint.getJSONArray("address").getString(0))
        assertEquals("185.177.125.13", peer.getString("address"))
        assertEquals(51820, peer.getInt("port"))
        assertEquals(25, peer.getInt("persistent_keepalive_interval"))
        assertEquals("wg-ep", root.getJSONObject("route").getString("final"))
        assertEquals("10.2.0.1", root.getJSONObject("dns").getJSONArray("servers").getJSONObject(0).getString("server"))
    }

    @Test fun recognizesCloudflareWarpWireGuardProfile() {
        val source = """
            [Interface]
            PrivateKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
            Address = 172.16.0.2/32
            DNS = 1.1.1.1
            MTU = 1280

            [Peer]
            PublicKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
            AllowedIPs = 0.0.0.0/0, ::/0
            Endpoint = engage.cloudflareclient.com:2408
            PersistentKeepalive = 25
        """.trimIndent()

        val parsed = SingBoxUriParser.parseWireGuardConfig(source)
        val root = JSONObject(parsed.config)
        val endpoint = root.getJSONArray("endpoints").getJSONObject(0)
        val peer = endpoint.getJSONArray("peers").getJSONObject(0)

        assertEquals("WARP", parsed.protocol)
        assertEquals("engage.cloudflareclient.com", peer.getString("address"))
        assertEquals(2408, peer.getInt("port"))
        assertEquals("172.16.0.2/32", endpoint.getJSONArray("address").getString(0))
    }

    @Test fun rejectsUnsupportedWireGuardPeerDirective() {
        val source = """
            [Interface]
            PrivateKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
            Address = 10.0.0.2/32
            [Peer]
            PublicKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
            AllowedIPs = 0.0.0.0/0
            Endpoint = vpn.example:51820
            Jc = 4
        """.trimIndent()
        val error = runCatching { SingBoxUriParser.parseWireGuardConfig(source) }.exceptionOrNull()
        assertTrue(error?.message?.contains("Unsupported [Peer] setting") == true)
    }

}
