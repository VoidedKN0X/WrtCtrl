package com.vknxworks.wrtctrl.data.router

import android.content.SharedPreferences
import com.vknxworks.wrtctrl.data.lock.TwicePrefs
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Saved routers and logins must survive a secure storage that fails, byte for byte. */
class RouterStoreTest {
    private class Box : SecretBox {
        var failing = 0
        var dead = setOf<String>()
        override fun encrypt(plain: String) = "new:$plain"
        override fun decrypt(encoded: String): Secret = when {
            encoded.isEmpty() -> Secret.Text("")
            failing > 0 -> { failing--; Secret.Unreadable(busy = true) }
            encoded.substringBefore(':') in dead -> Secret.Unreadable(busy = false)
            else -> Secret.Text(encoded.substringAfter(':'))
        }
        override fun isOld(encoded: String) = encoded.startsWith("old:")
        override fun pause() = Unit
    }

    private class Lock(override var isOpen: Boolean = true, override var isOn: Boolean = true) : Sealer {
        override fun isSealed(plain: String) = plain.startsWith("<")
        override fun seal(plain: String) = if (isOpen) "<$plain" else null
        override fun open(sealed: String) = if (isOpen) sealed.removePrefix("<") else null
    }

    private val list = """[{"id":"a","name":"Home","url":"https://router.example","username":"root"}]"""
    private val map = mutableMapOf<String, Any?>(
        "routers" to list, "secret_a_password" to "old:secret", "secret_a_session" to "old:t1", "secret_a_session_at" to 5L,
    )
    private val box = Box()
    private val lock = Lock()
    private var seal = false
    private fun store() = RouterStore(FakePrefs(map), box, lock) { seal }

    @Test fun oneFailureAtTheStartChangesNothing() {
        val before = map.toMap()
        for (sealed in listOf(true, false)) {
            box.failing = 1
            assertThrows(StorageBusyException::class.java) { store().resealAll { sealed } }
            assertEquals(before, map)
        }
        box.failing = 1
        assertEquals("secret", store().secrets("a", wait = true).password)
    }

    @Test fun deadKeysLeaveEveryLoginAsItWas() {
        box.dead = setOf("old")
        val before = map.toMap()
        val s = store()
        s.resealAll { true }
        assertEquals(before, map)
        val login = s.secrets("a")
        assertEquals(setOf("password", "session"), login.unreadable)
        assertFalse(login.busy)
        assertEquals("Home", s.routers.value.single().name)
    }

    @Test fun aNewSessionDoesNotEraseAPasswordThatCannotBeOpened() {
        map["secret_a_session"] = "new:t1"
        box.dead = setOf("old")
        val s = store()
        s.saveSecrets("a", s.secrets("a").copy(session = "t2", sessionIssuedAt = 9))
        assertEquals("old:secret", map["secret_a_password"])
        assertEquals("new:t2", map["secret_a_session"])
    }

    @Test fun signingInAgainReplacesALostLogin() {
        box.dead = setOf("old")
        store().saveSecrets("a", RouterSecrets(password = "other", session = "t2"))
        assertEquals("new:other", map["secret_a_password"])
    }

    @Test fun lockedNothingIsWritten() {
        val s = store()
        s.resealAll { true }
        seal = true
        lock.isOpen = false
        val before = map.toMap()
        assertThrows(LockedException::class.java) { s.saveSecrets("a", RouterSecrets(session = "t2")) }
        assertThrows(LockedException::class.java) { s.resealAll { false } }
        assertEquals(before, map)
    }

    /** Decided outside it, the answer could be out of date when the login is written: see SealNow. */
    @Test fun whetherToSealIsAskedUnderTheStoresOwnLock() {
        var asked = 0
        lateinit var s: RouterStore
        s = RouterStore(FakePrefs(map), box, lock) { assertTrue(Thread.holdsLock(s)); asked++; true }
        s.resealAll()
        s.saveSecrets("a", RouterSecrets(password = "secret", session = "t2"))
        s.renewSecrets("a", RouterSecrets(password = "secret", session = "t3"))
        assertEquals(3, asked)
        assertEquals("new:<t3", map["secret_a_session"])
    }

    @Test fun aDamagedListIsSaidAndKept() {
        map["routers"] = "x$list"
        val s = store()
        assertTrue(s.damaged)
        assertTrue(s.routers.value.isEmpty())
        assertEquals("x$list", map["routers"])
        s.save(Router(id = "b", name = "New", url = "https://other.example"))
        assertFalse(s.damaged)
        assertEquals("x$list", map.entries.single { it.key.startsWith("routers_unreadable_") }.value)
        assertEquals("old:secret", map["secret_a_password"])
    }

    // On the phone: two files. Android reads a broken one as an empty one, without a word.
    private val dir = java.nio.file.Files.createTempDirectory("routers").toFile()
    private val xml = File(dir, "shared_prefs/routers.xml").apply { parentFile!!.mkdirs() }
    private val copy = File(dir, "no_backup/routers.copy")

    @After fun clean() { dir.deleteRecursively() }

    private fun start() = RouterStore(TwicePrefs(FakePrefs(map), xml, copy, null) { it.run() }, box, lock) { seal }
    private fun damage() { map.clear(); xml.writeText("\u0000\u0000") }

    @Test fun theRoutersComeBackFromTheCopy() {
        assertEquals("Home", start().routers.value.single().name)
        damage()
        val s = start()
        assertFalse(s.damaged)
        assertEquals("Home", s.routers.value.single().name)
        assertEquals("secret", s.secrets("a").password)
        assertEquals(5L, s.secrets("a").sessionIssuedAt)
    }

    @Test fun withBothDamagedItIsNotNoRouters() {
        start()
        val whole = copy.readText()
        damage()
        copy.writeText("x")
        val s = start()
        assertTrue(s.damaged && s.unread)
        assertEquals(emptyList<Router>(), s.routers.value)
        s.resealAll { false }
        s.setActive(null)
        assertEquals("not written over", "x", copy.readText())
        assertFalse(s.readAgain())
        copy.writeText(whole)
        assertTrue(s.readAgain())
        assertFalse(s.damaged)
        assertEquals("a", s.activeId.value)
        assertEquals("secret", start().secrets("a").password)
    }

    @Test fun aNewRouterAfterThatPutsTheOldFilesAside() {
        start()
        damage()
        copy.writeText("x")
        val s = start()
        s.saveSecrets("b", RouterSecrets(password = "other"))
        s.save(Router(id = "b", name = "New", url = "https://other.example"))
        s.setActive("b")
        assertFalse(s.damaged)
        assertEquals(listOf("New"), start().routers.value.map { it.name })
        assertEquals("other", start().secrets("b").password)
        assertTrue(copy.parentFile!!.listFiles()!!.any { ".unreadable-" in it.name && it.readText() == "x" })
    }

    /** They came back while the new one was being added: both are there. */
    @Test fun aNewRouterNeverHidesRoutersThatAreBack() {
        start()
        val whole = copy.readText()
        damage()
        copy.writeText("x")
        val s = start()
        copy.writeText(whole)
        s.saveSecrets("b", RouterSecrets(password = "other"))
        s.save(Router(id = "b", name = "New", url = "https://other.example"))
        assertEquals(listOf("Home", "New"), start().routers.value.map { it.name })
        assertEquals("secret", start().secrets("a").password)
    }

    /** A full phone: it is still there, now and at the next start, and isn't deleted by a later save either. */
    @Test fun removingThatCouldNotBeSavedChangesNothing() {
        start()
        val prefs = FakePrefs(map)
        val s = RouterStore(TwicePrefs(prefs, xml, copy, null) { it.run() }, box, lock) { seal }
        val inTheWay = File(copy.path + ".tmp/x").apply { parentFile!!.mkdirs(); writeText("x") }
        prefs.full = true
        assertTrue(runCatching { s.remove("a") }.isFailure)
        assertEquals("secret", s.secrets("a").password)
        prefs.full = false
        inTheWay.parentFile!!.deleteRecursively()
        s.setActive("a")
        for (it in listOf(s, start())) {
            assertEquals("a", it.routers.value.single().id)
            assertEquals("secret", it.secrets("a").password)
        }
        s.remove("a")
        assertTrue(start().routers.value.isEmpty())
        assertEquals("", start().secrets("a").password)
    }

    /** What was set aside may hold the login of one that was removed: it goes with the last one, not before. */
    @Test fun theLastOneTakesWhatWasSetAsideAlong() {
        start()
        damage()
        copy.writeText("x")
        val s = start()
        s.saveSecrets("b", RouterSecrets(password = "other"))
        s.save(Router(id = "b", name = "New", url = "https://other.example"))
        s.save(Router(id = "c", name = "New", url = "https://other.example"))
        fun asides() = copy.parentFile!!.list()!!.count { ".unreadable-" in it } + xml.parentFile!!.list()!!.count { ".unreadable-" in it }
        assertTrue(asides() > 0)
        assertTrue(s.remove("b"))
        assertTrue("one is left", asides() > 0)
        assertTrue(s.remove("c"))
        assertEquals(0, asides())
    }

    /** An earlier version could write the login of a removed router back: it goes at the next start, the others stay. */
    @Test fun aLoginLeftBehindByARemovedOneIsDeleted() {
        map["secret_gone_password"] = "new:left"
        map["secret_gone_session_at"] = 7L
        val mine = map.filterKeys { it.startsWith("secret_a_") }
        store()
        assertTrue(map.keys.none { it.startsWith("secret_gone_") })
        assertEquals(mine, map.filterKeys { it.startsWith("secret_a_") })
    }

    /** Without a list that was really read nobody knows whose logins they are: nothing is deleted. */
    @Test fun loginsStayWhenTheListWasNotRead() {
        map["secret_gone_password"] = "new:left"
        val whole = map.toMap()
        map["routers"] = "not a list"
        store()
        assertTrue(map.keys.containsAll(whole.keys))
        map.remove("routers")
        store()
        assertEquals(whole - "routers", map)
        map["routers"] = "[]"
        map["routers_unreadable_1"] = "not a list"
        store()
        assertTrue(map.keys.containsAll(whole.keys))
    }

    /** An answer that was on the way when the router was removed must not bring its login back. */
    @Test fun aLateSessionOfARemovedRouterIsNotSaved() {
        val s = start()
        s.renewSecrets("a", RouterSecrets(password = "secret", session = "t2"))
        assertEquals("t2", start().secrets("a").session)
        assertTrue(s.remove("a"))
        s.renewSecrets("a", RouterSecrets(password = "secret", session = "t3"))
        assertEquals("", start().secrets("a").password + start().secrets("a").session)
    }

    @Test fun theLastOneTakesTheLoginsOfADamagedListAlong() {
        map["routers"] = "not a list"
        val s = start()
        assertTrue(s.damaged)
        s.save(Router(id = "b", name = "New", url = "https://other.example"))
        assertTrue(map.keys.any { "_unreadable_" in it } && map.keys.any { it.startsWith("secret_a_") })
        s.remove("b")
        assertEquals(emptyList<String>(), map.keys.filter { "_unreadable_" in it || it.startsWith("secret_") })
    }
}

private class FakePrefs(private val map: MutableMap<String, Any?>) : SharedPreferences {
    var full = false
    override fun getAll() = map.toMap()
    override fun getString(k: String, d: String?) = map[k] as String? ?: d
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(k: String, d: Set<String>?) = map[k] as Set<String>? ?: d
    override fun getInt(k: String, d: Int) = d
    override fun getLong(k: String, d: Long) = map[k] as Long? ?: d
    override fun getFloat(k: String, d: Float) = d
    override fun getBoolean(k: String, d: Boolean) = d
    override fun contains(k: String) = k in map
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit() = object : SharedPreferences.Editor {
        val next = map.toMutableMap()
        private fun put(k: String, v: Any?) = apply { next[k] = v }
        override fun putString(k: String, v: String?) = put(k, v)
        override fun putStringSet(k: String, v: Set<String>?) = put(k, v)
        override fun putInt(k: String, v: Int) = put(k, v)
        override fun putLong(k: String, v: Long) = put(k, v)
        override fun putFloat(k: String, v: Float) = put(k, v)
        override fun putBoolean(k: String, v: Boolean) = put(k, v)
        override fun remove(k: String) = apply { next.remove(k) }
        override fun clear() = apply { next.clear() }
        override fun commit(): Boolean { if (!full) { map.clear(); map.putAll(next) }; return !full }
        override fun apply() { commit() }
    }
}
