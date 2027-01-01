package com.vknxworks.wrtctrl.data.qr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WifiQrTest {
    @Test fun wpa2Network() {
        assertEquals("WIFI:T:WPA;S:Home;P:correct horse;;", WifiQr.text("Home", "correct horse", "psk2"))
        assertEquals("WIFI:T:WPA;S:Home;P:correct horse;;", WifiQr.text("Home", "correct horse", "psk-mixed+ccmp"))
    }

    @Test fun wpa3OnlyIsSaeAndMixedStaysWpa() {
        assertEquals("WIFI:T:SAE;S:Home;P:12345678;;", WifiQr.text("Home", "12345678", "sae"))
        assertEquals("WIFI:T:WPA;S:Home;P:12345678;;", WifiQr.text("Home", "12345678", "sae-mixed"))
    }

    @Test fun openNetworksCarryNoPassword() {
        assertEquals("WIFI:T:nopass;S:Guests;;", WifiQr.text("Guests", "", "none"))
        assertEquals("WIFI:T:nopass;S:Guests;;", WifiQr.text("Guests", "ignored", ""))
        assertEquals("WIFI:T:nopass;S:Guests;;", WifiQr.text("Guests", "", "owe"))
    }

    @Test fun specialCharactersAreEscaped() {
        assertEquals("WIFI:T:WPA;S:Caf\\;e \\\"A\\, B\\\";P:p\\:a\\\\ss\\;word;;", WifiQr.text("Caf;e \"A, B\"", "p:a\\ss;word", "psk2"))
    }

    @Test fun hiddenNetworkSaysSo() {
        assertEquals("WIFI:T:WPA;S:Quiet;P:12345678;H:true;;", WifiQr.text("Quiet", "12345678", "psk2", hidden = true))
    }

    @Test fun otherSpellingsOpenWrtKnows() {
        assertEquals("WIFI:T:WPA;S:Home;P:12345678;;", WifiQr.text("Home", "12345678", "wpa-psk2"))
        assertEquals("WIFI:T:SAE;S:Home;P:12345678;;", WifiQr.text("Home", "12345678", "psk3"))
        assertEquals("WIFI:T:WPA;S:Home;P:12345678;;", WifiQr.text("Home", "12345678", "psk3-mixed"))
        assertEquals("WIFI:T:WEP;S:Old;P:abcde;;", WifiQr.text("Old", "abcde", "wep-open"))
    }

    @Test fun aWepKeyComesFromItsSlot() {
        fun of(encryption: String, vararg options: Pair<String, String>) = WifiQr.key(encryption) { options.toMap()[it].orEmpty() }
        val slots = arrayOf("key" to "2", "key1" to "first", "key2" to "s:other", "key4" to "0123456789")
        assertEquals("other", of("wep-open", *slots))
        assertEquals("first", of("wep", "key1" to "first"))
        assertEquals("1abcd", of("wep", "key" to "1abcd", "key1" to "first"))
        assertEquals("", of("wep-open", "key" to "3", "key1" to "first"))
        assertEquals("s:secret1", of("psk2", "key" to "s:secret1", "key1" to "first"))
        assertEquals("2", of("psk2", *slots))
    }

    @Test fun nothingToJoinWith() {
        assertNull(WifiQr.text("Office", "12345678", "wpa2"))   // enterprise: needs a username too
        for (e in listOf("wpa", "wpa3-mixed", "8021x", "dpp")) assertNull(e, WifiQr.text("Office", "12345678", e))
        assertNull(WifiQr.text("Old", "", "wep-open"))
        assertNull(WifiQr.text("Home", "", "psk2"))             // the password couldn't be read
        assertNull(WifiQr.text("", "12345678", "psk2"))
    }

    @Test fun longestNameAndPasswordStillFitACode() {
        assertNotNull(WifiQr.code("ü".repeat(16), ";".repeat(63), "sae-mixed", hidden = true))
    }
}
