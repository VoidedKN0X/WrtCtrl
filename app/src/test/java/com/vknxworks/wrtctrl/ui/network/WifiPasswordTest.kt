package com.vknxworks.wrtctrl.ui.network

import com.vknxworks.wrtctrl.data.qr.onePassword
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiPasswordTest {
    @Test
    fun `only a network with one password for everybody has the field`() {
        listOf("psk", "psk2", "psk2+ccmp", "psk-mixed", "psk3", "psk3-mixed", "sae", "sae-mixed", "wpa-psk2").forEach { assertTrue(it, onePassword(it)) }
        listOf("", "none", "owe", "wep", "wep-open", "wep-shared", "wpa", "wpa2", "wpa3", "wpa3-mixed", "wpa3-192", "8021x", "dpp").forEach { assertFalse(it, onePassword(it)) }
    }

    @Test
    fun `what a router takes as a new password`() {
        val hex = "0aF3".repeat(16)
        assertFalse(keyFits("", "psk2"))
        assertFalse(keyFits("1234567", "psk2"))
        assertTrue(keyFits("12345678", "psk2"))
        assertTrue(keyFits("x".repeat(63), "psk2"))
        assertFalse(keyFits("x".repeat(64), "psk2"))
        assertFalse(keyFits("\u00fc".repeat(32), "psk2"))
        assertTrue(keyFits(hex, "psk2"))
        assertFalse(keyFits("a".repeat(65), "psk2"))
        assertFalse(keyFits(hex, "sae"))
        assertFalse(keyFits(hex, "sae-mixed"))
        assertFalse(keyFits(hex, "psk3"))
    }
}
