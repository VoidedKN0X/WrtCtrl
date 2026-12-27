package com.vknxworks.wrtctrl.data.api

import android.os.SystemClock

/**
 * When "can't reach" is remembered and the router answers a request, it's worth another look. One call that keeps timing out
 * while others are answered would start one after every answer, so at most one in [pause] ms. Main thread only.
 */
class LookAgain(private val pause: Long = 30_000, private val now: () -> Long = SystemClock::elapsedRealtime) {
    private var last: Long? = null

    fun heard(unreachable: Boolean, look: () -> Unit) {
        if (!unreachable) return
        val at = now()
        if (last?.let { at - it < pause } == true) return
        last = at
        look()
    }
}
