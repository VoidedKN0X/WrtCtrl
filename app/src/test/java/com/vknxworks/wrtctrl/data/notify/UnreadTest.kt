package com.vknxworks.wrtctrl.data.notify

import com.vknxworks.wrtctrl.R
import org.junit.Assert.assertEquals
import org.junit.Test

class UnreadTest {
    private fun check(prev: CheckState, refused: Boolean) =
        unread("a", "Home", "127.0.0.1", NotifySettings(), prev, 1, refused) { id, _ -> "text $id" }

    @Test
    fun whatIsntMarkedKeepsItsMessageAfterTwoChecks() {
        val r = check(CheckState(), refused = false)
        assertEquals(emptyList<Alert>(), r.post)
        val second = check(r.state, refused = false)
        assertEquals(listOf("text ${R.string.nt_unreachable_title}"), second.post.map { it.title })
        assertEquals(emptyList<Alert>(), check(second.state, refused = false).post)
    }

    @Test
    fun aRefusalIsLeftToItsNoticeAndCantReachGoes() {
        val r = check(CheckState(failures = 3, unreachableNotified = true), refused = true)
        assertEquals(emptyList<Alert>(), r.post)
        assertEquals(listOf("a:unreachable"), r.cancel)
        assertEquals(false, r.state.unreachableNotified)
        assertEquals(emptyList<Alert>(), check(r.state, refused = true).post)
    }
}
