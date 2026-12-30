package com.vknxworks.wrtctrl.data.notify

import com.vknxworks.wrtctrl.R
import org.junit.Assert.assertEquals
import org.junit.Test

class UnreadTest {
    private fun check(prev: CheckState, refused: Boolean, lost: Boolean = false) =
        unread("a", "Home", "127.0.0.1", NotifySettings(), prev, 1, refused, lost) { id, _ -> "text $id" }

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

    @Test
    fun aLostLoginIsSaidAtOnceAndOnceAndNotAsARouterThatIsAway() {
        val first = check(CheckState(), refused = false, lost = true)
        assertEquals(listOf("text ${R.string.nt_refused_title}" to "text ${R.string.error_login_lost}"), first.post.map { it.title to it.text })
        assertEquals(LOST, first.state.lastResult)
        assertEquals(false, first.state.seeded)
        assertEquals(emptyList<Alert>(), check(first.state, refused = false, lost = true).post)
        // An older version had said "unreachable": the right sentence takes its place.
        assertEquals(1, check(CheckState(failures = 5, unreachableNotified = true, lastResult = "fail"), refused = false, lost = true).post.size)
    }

    @Test
    fun signedInAgainARouterThatIsAwayIsSaidAfterTwoChecks() {
        val lost = check(CheckState(), refused = false, lost = true)
        val away = check(lost.state, refused = false)
        assertEquals(emptyList<Alert>(), away.post)
        assertEquals(listOf("a:unreachable"), away.cancel)
        val second = check(away.state, refused = false)
        assertEquals(listOf("text ${R.string.nt_unreachable_title}"), second.post.map { it.title })
        assertEquals(emptyList<String>(), second.cancel)
    }
}
