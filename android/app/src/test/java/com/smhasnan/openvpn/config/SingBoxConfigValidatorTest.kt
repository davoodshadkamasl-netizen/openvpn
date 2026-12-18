package com.smhasnan.openvpn.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SingBoxConfigValidatorTest {
    @Test
    fun acceptsVlessOutboundAndExtractsNonSecretEndpointMetadata() {
        val result = SingBoxConfigValidator.validate(
            """{"outbounds":[{"type":"vless","tag":"proxy","server":"edge.example.net","server_port":443,"uuid":"00000000-0000-0000-0000-000000000000"}]}""",
        )

        assertEquals("VLESS", result.protocol)
        assertEquals("edge.example.net", result.serverHost)
        assertEquals("443", result.serverPort)
    }

    @Test
    fun rejectsJsonWithoutSingBoxOutbounds() {
        val error = runCatching {
            SingBoxConfigValidator.validate("""{"servers":[]}""")
        }.exceptionOrNull()

        assertEquals(
            "This JSON is not a sing-box configuration: outbounds is missing.",
            error?.message,
        )
    }

    @Test
    fun rejectsOutboundWithInvalidPort() {
        val error = runCatching {
            SingBoxConfigValidator.validate(
                """{"outbounds":[{"type":"trojan","server":"edge.example.net","server_port":70000,"password":"secret"}]}""",
            )
        }.exceptionOrNull()

        assertEquals("The trojan outbound has an invalid or missing server_port.", error?.message)
    }

    @Test
    fun acceptsWireGuardPeerBasedOutbound() {
        val result = SingBoxConfigValidator.validate(
            """{"outbounds":[{"type":"wireguard","peers":[{"address":"edge.example.net:51820","public_key":"key"}]}]}""",
        )

        assertEquals("WIREGUARD", result.protocol)
        assertNull(result.serverHost)
        assertNull(result.serverPort)
    }
}
