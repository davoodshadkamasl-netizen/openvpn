package com.smhasnan.openvpn.config

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyLinkDocumentImportPolicyTest {
    @Test fun recognizesProxyLinkDocumentsWithoutReclassifyingOpenVpnCompanions() {
        assertTrue(ImportFilePolicy.isProxyLinkFile("share.txt"))
        assertTrue(ImportFilePolicy.isProxyLinkFile("subscription.uri"))
        assertFalse(ImportFilePolicy.isProfileFile("certificate.txt"))
        assertTrue(ImportFilePolicy.isProfileFile("profile.ovpn"))
        assertTrue(ImportFilePolicy.isProfileFile("sing-box.json"))
        assertTrue(ImportFilePolicy.isProxyLinkCandidate("shared-config.conf"))
        assertTrue(ImportFilePolicy.isProxyLinkCandidate("links.data"))
        assertFalse(ImportFilePolicy.isProxyLinkCandidate("profile.ovpn"))
        assertFalse(ImportFilePolicy.isProxyLinkCandidate("sing-box.json"))
    }
}
