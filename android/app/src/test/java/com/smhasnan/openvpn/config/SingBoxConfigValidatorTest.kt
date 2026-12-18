package com.smhasnan.openvpn.config

import org.junit.Assert.assertEquals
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
    fun acceptsWireGuardEndpointAndExtractsPeerMetadata() {
        val result = SingBoxConfigValidator.validate(
            """{"endpoints":[{"type":"wireguard","tag":"wg-ep","private_key":"private","address":["10.0.0.2/32"],"peers":[{"address":"edge.example.net","port":51820,"public_key":"public","allowed_ips":["0.0.0.0/0"]}]}],"route":{"final":"wg-ep"}}""",
        )

        assertEquals("WIREGUARD", result.protocol)
        assertEquals("edge.example.net", result.serverHost)
        assertEquals("51820", result.serverPort)
    }
}
