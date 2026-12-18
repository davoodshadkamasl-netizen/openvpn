package com.smhasnan.openvpn.config

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportFilePolicyTest {
    @Test fun recognizesProxyLinkDocumentsWithoutReclassifyingOpenVpnCompanions() {
        assertTrue(ImportFilePolicy.isProxyLinkFile("share.txt"))
        assertTrue(ImportFilePolicy.isProxyLinkFile("subscription.uri"))
        assertFalse(ImportFilePolicy.isProfileFile("certificate.txt"))
        assertTrue(ImportFilePolicy.isProfileFile("profile.ovpn"))
        assertTrue(ImportFilePolicy.isProfileFile("sing-box.json"))
    }
}
