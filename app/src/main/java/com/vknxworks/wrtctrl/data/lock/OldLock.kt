package com.vknxworks.wrtctrl.data.lock

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The lock from before the PIN: the phone's own screen lock. Whether it was on is in the settings, so while those can't be
 * read it isn't known. Then it counts as on: the screen lock is asked for once per start ([unsure]), without the move to a
 * PIN that follows an old lock that really was on ([legacy]). Nothing of this is written.
 */
class OldLock(private val pinSet: () -> Boolean) {
    private var on by mutableStateOf(false)
    private var unknown by mutableStateOf(false)

    /** The saved settings were read since the start: what they said about the old lock is known from then on. */
    @Volatile private var known = false

    /** The owner was asked since the start, or there was no screen lock to ask for. */
    @Volatile private var asked = false

    /** Still on: confirm once with it, then choose a PIN. */
    val legacy: Boolean get() = on && !pinSet()

    /** Not known, and nobody confirmed anything since the start. */
    val unsure: Boolean get() = unknown && !pinSet()

    /** [was]: what the settings say. [real]: they are the saved ones, not the careful ones that count while those can't be read. */
    fun settings(was: Boolean, real: Boolean) {
        if (real) {
            known = true
            on = was
            unknown = false
        } else if (!known) {
            unknown = !asked
        }
    }

    /** The app was opened. */
    fun opened() {
        if (!unknown) return
        asked = true
        unknown = false
    }
}
