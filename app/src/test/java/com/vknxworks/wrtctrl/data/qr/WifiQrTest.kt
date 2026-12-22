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

    @Test fun nothingToJoinWith() {
        assertNull(WifiQr.text("Office", "12345678", "wpa2"))   // enterprise: needs a username too
        assertNull(WifiQr.text("Old", "abcde", "wep-open"))
        assertNull(WifiQr.text("Home", "", "psk2"))             // the password couldn't be read
        assertNull(WifiQr.text("", "12345678", "psk2"))
    }

    @Test fun longestNameAndPasswordStillFitACode() {
        assertNotNull(WifiQr.code("ü".repeat(16), ";".repeat(63), "sae-mixed", hidden = true))
    }
}
