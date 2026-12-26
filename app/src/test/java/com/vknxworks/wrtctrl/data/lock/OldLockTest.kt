package com.vknxworks.wrtctrl.data.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OldLockTest {
    private var pin = false
    private val lock = OldLock { pin }
    private fun state() = lock.legacy to lock.unsure

    @Test fun unreadableWithoutAPinAsksOnceAndNeverForANewPin() {
        lock.settings(was = true, real = false)
        assertEquals(false to true, state())
        lock.opened()
        assertEquals(false to false, state())
        // The careful settings once more, for example after a "Try again" that didn't work.
        lock.settings(was = true, real = false)
        assertEquals(false to false, state())
    }

    @Test fun unreadableWithAPinIsThePinsBusiness() {
        pin = true
        lock.settings(was = true, real = false)
        assertEquals(false to false, state())
    }

    @Test fun readableWithoutAnOldLockAsksNothing() {
        lock.settings(was = false, real = true)
        assertEquals(false to false, state())
    }

    @Test fun readableWithAnOldLockMovesToAPin() {
        lock.settings(was = true, real = true)
        assertEquals(true to false, state())
        pin = true
        assertEquals(false to false, state())
    }

    @Test fun backToReadableDecidesAsUsual() {
        lock.settings(was = true, real = false)
        lock.opened()
        lock.settings(was = true, real = true)
        assertTrue(lock.legacy)
        lock.settings(was = false, real = true)
        assertFalse(lock.legacy)
    }

    @Test fun backToReadableBeforeAnybodyWasAsked() {
        lock.settings(was = true, real = false)
        lock.settings(was = false, real = true)
        assertEquals(false to false, state())
    }

    /** What was read before a later failure still counts. */
    @Test fun unreadableLaterChangesNothing() {
        lock.settings(was = false, real = true)
        lock.settings(was = true, real = false)
        assertEquals(false to false, state())
        lock.settings(was = true, real = true)
        lock.settings(was = true, real = false)
        assertEquals(true to false, state())
    }
}
