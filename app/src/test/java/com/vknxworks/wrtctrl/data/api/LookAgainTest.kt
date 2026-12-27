package com.vknxworks.wrtctrl.data.api

import org.junit.Assert.assertEquals
import org.junit.Test

class LookAgainTest {
    private var at = 1_000L
    private var looks = 0
    private val again = LookAgain { at }

    /** The look itself keeps timing out while the other calls are answered. */
    @Test fun manyAnswersMakeOneLook() {
        repeat(20) { again.heard(true) { looks++ }; at += 1_000 }
        assertEquals(1, looks)
        at += 10_000
        again.heard(true) { looks++ }
        assertEquals(2, looks)
    }

    @Test fun nothingWithoutAnError() {
        repeat(20) { again.heard(false) { looks++ } }
        assertEquals(0, looks)
        again.heard(true) { looks++ }
        assertEquals(1, looks)
    }
}
