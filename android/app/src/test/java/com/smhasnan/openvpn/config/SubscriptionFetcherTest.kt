package com.smhasnan.openvpn.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionFetcherTest {
    @Test fun acceptsHttpsDnsUrlWithoutEmbeddedCredentials() {
        val uri = SubscriptionFetcher.validateUrl("https://sub.example.net:8443/path?token=abc")
        assertEquals("https", uri.scheme)
        assertEquals("sub.example.net", uri.host)
        assertEquals(8443, uri.port)
    }

    @Test fun rejectsCleartextHttp() {
        val error = runCatching {
            SubscriptionFetcher.validateUrl("http://sub.example.net/list")
        }.exceptionOrNull()
        assertTrue(error?.message?.contains("HTTPS") == true)
    }

    @Test fun rejectsEmbeddedCredentialsAndFragments() {
        val credentials = runCatching {
            SubscriptionFetcher.validateUrl("https://user:pass@sub.example.net/list")
        }.exceptionOrNull()
        assertTrue(credentials?.message?.contains("credentials") == true)

        val fragment = runCatching {
            SubscriptionFetcher.validateUrl("https://sub.example.net/list#section")
        }.exceptionOrNull()
        assertTrue(fragment?.message?.contains("fragments") == true)
    }

    @Test fun rejectsIpLiteralHosts() {
        val error = runCatching {
            SubscriptionFetcher.validateUrl("https://127.0.0.1/subscription")
        }.exceptionOrNull()
        assertTrue(error?.message?.contains("DNS hostname") == true)
    }
}
