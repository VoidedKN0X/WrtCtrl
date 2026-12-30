package com.vknxworks.wrtctrl.data.router

import android.content.Context
import android.content.SharedPreferences
import com.vknxworks.wrtctrl.data.lock.LockVault
import com.vknxworks.wrtctrl.data.lock.TwicePrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.IOException

/** The [RouterStore] on the phone. */
fun RouterStore(context: Context, vault: LockVault, sealing: () -> Boolean) = RouterStore(
    TwicePrefs.of(context, "routers"),
    KeystoreCrypto,
    object : Sealer {
        override val isOn get() = vault.enabled
        override val isOpen get() = vault.isOpen
        override fun isSealed(plain: String) = LockVault.isSealed(plain)
        override fun seal(plain: String) = vault.seal(plain)
        override fun open(sealed: String) = vault.open(sealed)
    },
    sealing,
)

/**
 * Saved routers and the active one. Router settings are plain JSON; every secret (password and
 * ubus session) is encrypted with an AES-GCM key that lives in the Android Keystore
 * and never leaves it, see [KeystoreCrypto]. On the phone all of it is kept twice ([TwicePrefs]). Nothing here is backed up or moved to another phone (see data_extraction_rules).
 */
class RouterStore(
    private val sp: SharedPreferences,
    private val box: SecretBox,
    lock: Sealer,
    /**
     * Whether secrets written now are also sealed with the app lock's key (app lock on, background checks off). Asked only
     * under this store's own lock, see [com.vknxworks.wrtctrl.data.lock.SealNow].
     */
    private val sealing: () -> Boolean,
) {
    private val texts = SavedTexts(box, lock)
    private val twice = sp as? TwicePrefs

    // Before the list below is read: that sets it.
    private var damagedList = false
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val listSerializer = ListSerializer(Router.serializer())

    private val _routers = MutableStateFlow(load().also(CleartextPolicy::syncSaved))
    val routers: StateFlow<List<Router>> = _routers.asStateFlow()

    private val _activeId = MutableStateFlow(savedActive())
    val activeId: StateFlow<String?> = _activeId.asStateFlow()

    init {
        dropOrphans()
    }

    /**
     * Logins of routers that are no longer in the list: an earlier version could write one back when an answer came after
     * the router was removed. Only with a list that was really read, and never while an unreadable one is kept aside, because
     * its logins are still under their own names. Not saved now: at the next start.
     */
    private fun dropOrphans() {
        val all = sp.all.keys
        if (unread || damagedList || KEY_ROUTERS !in all || all.any { it.startsWith(KEY_ROUTERS + "_unreadable_") }) return
        val old = all.filter { key -> key.startsWith("secret_") && _routers.value.none { key.startsWith(secretKey(it.id, "")) } }
        if (old.isEmpty()) return
        val edit = sp.edit()
        old.forEach { edit.remove(it) }
        edit.apply()
    }

    /** There is a saved list of routers, but it can't be read. It is put aside, never written over. */
    val damaged: Boolean get() = damagedList

    private fun savedActive() = sp.getString(KEY_ACTIVE, null)?.takeIf { id -> _routers.value.any { it.id == id } }
        ?: _routers.value.firstOrNull()?.id

    /** Neither of the two files could be read. [readAgain] may help. */
    val unread: Boolean get() = twice?.unreadable == true

    /** Looks at both files again. True when the routers are back. */
    @Synchronized
    fun readAgain(): Boolean {
        if (!unread || twice?.reload() != true) return false
        damagedList = false
        _routers.value = load().also(CleartextPolicy::syncSaved)
        _activeId.value = savedActive()
        return true
    }

    /** Before the first router after [unread] is saved: the old files are put aside, or nothing is saved. */
    private fun makeRoom() {
        if (!unread || readAgain()) return
        if (twice?.startNew() != true) throw IOException("the old list can't be put aside")
        damagedList = false
    }

    private fun load(): List<Router> = if (unread) {
        damagedList = true
        emptyList()
    } else try {
        sp.getString(KEY_ROUTERS, null)?.let { json.decodeFromString(listSerializer, it) } ?: emptyList()
    } catch (_: Exception) {
        damagedList = true
        emptyList()
    }

    /** The first new list after one that couldn't be read: the old text stays, under another name. */
    private fun SharedPreferences.Editor.keepDamaged() = apply {
        if (damagedList) sp.getString(KEY_ROUTERS, null)?.let { putString(KEY_ROUTERS + "_unreadable_" + System.currentTimeMillis(), it) }
        damagedList = false
    }

    @Synchronized
    fun save(router: Router) {
        makeRoom()
        val list = _routers.value.filterNot { it.id == router.id } + router
        val sorted = list.sortedBy { s -> _routers.value.indexOfFirst { it.id == s.id }.let { if (it < 0) Int.MAX_VALUE else it } }
        sp.edit().keepDamaged().putString(KEY_ROUTERS, json.encodeToString(listSerializer, sorted)).apply()
        CleartextPolicy.syncSaved(sorted)
        _routers.value = sorted
    }

    @Synchronized
    fun update(id: String, transform: (Router) -> Router) {
        val current = _routers.value.firstOrNull { it.id == id } ?: return
        save(transform(current))
    }

    /**
     * Throws when that can't be saved; the router and its login are still there then. With the last one everything that was
     * set aside goes too, because its login may be in there. False when some of that is left.
     */
    @Synchronized
    fun remove(id: String): Boolean {
        val list = _routers.value.filterNot { it.id == id }
        val before = sp.all.filterKeys { it == KEY_ROUTERS || it.startsWith(secretKey(id, "")) }
        val edit = sp.edit()
            .putString(KEY_ROUTERS, json.encodeToString(listSerializer, list))
            .remove(secretKey(id, "password")).remove(secretKey(id, "session"))
            .remove(secretKey(id, "session_at")).remove(secretKey(id, "session_timeout"))
        if (!edit.commit()) {
            // Preferences keep a save that failed in memory, and the next one that works would write it after all.
            val back = sp.edit()
            for ((k, v) in before) when (v) {
                is String -> back.putString(k, v)
                is Long -> back.putLong(k, v)
            }
            back.apply()
            throw IOException("not saved")
        }
        CleartextPolicy.syncSaved(list)
        _routers.value = list
        if (_activeId.value == id) setActive(list.firstOrNull()?.id)
        return list.isNotEmpty() || dropAsides()
    }

    /** Also the logins of a list that couldn't be read: they stayed under their own names. */
    private fun dropAsides(): Boolean {
        val old = sp.all.keys.filter { it.startsWith(KEY_ROUTERS + "_unreadable_") || it.startsWith("secret_") }
        val edit = sp.edit()
        old.forEach { edit.remove(it) }
        val gone = old.isEmpty() || edit.commit()
        return (twice == null || twice.dropAsides()) && gone
    }

    fun setActive(id: String?) {
        sp.edit().putString(KEY_ACTIVE, id).apply()
        _activeId.value = id
    }

    /** [wait]: when something can't be opened, once more a moment later; off the main thread. */
    fun secrets(id: String, wait: Boolean = false): RouterSecrets {
        var read = SECRETS.associateWith { texts.read(sp.getString(secretKey(id, it), null)) }
        if (wait && read.values.any { it is Secret.Unreadable }) {
            box.pause()
            read = read.mapValues { (what, was) -> if (was is Secret.Unreadable) texts.read(sp.getString(secretKey(id, what), null)) else was }
        }
        fun text(what: String) = (read[what] as? Secret.Text)?.value.orEmpty()
        return RouterSecrets(
            password = text("password"),
            session = text("session"),
            sessionIssuedAt = sp.getLong(secretKey(id, "session_at"), 0),
            sessionTimeout = sp.getLong(secretKey(id, "session_timeout"), 0),
            unreadable = read.filterValues { it is Secret.Unreadable }.keys,
            busy = read.values.any { (it as? Secret.Unreadable)?.busy == true },
        )
    }

    /** A new session for a saved router. One that was removed meanwhile, while its answer was on the way, gets nothing written. */
    @Synchronized
    fun renewSecrets(id: String, s: RouterSecrets) {
        if (_routers.value.any { it.id == id }) saveSecrets(id, s)
    }

    /** Saves a login. What [s] says it couldn't open stays as it was saved. Throws when it can't be saved; nothing changed then. */
    @Synchronized
    fun saveSecrets(id: String, s: RouterSecrets) {
        makeRoom()
        val e = sp.edit()
        val seal = sealing()
        fun put(what: String, plain: String) {
            if (plain.isEmpty() && what in s.unreadable) return
            e.putString(secretKey(id, what), texts.write(plain, seal))
        }
        put("password", s.password)
        put("session", s.session)
        e.putLong(secretKey(id, "session_at"), s.sessionIssuedAt).putLong(secretKey(id, "session_timeout"), s.sessionTimeout)
        check(e.commit()) { "not saved" }
    }

    /**
     * Stores every router's secrets again, sealed with the app lock's key or not, and with a new Keystore key when they
     * have one from an earlier version. All or nothing: it throws when one can't be written the other way now. What can't
     * be opened any more stays as it is. [sealed] is asked once it is this one's turn, so the last change of the settings counts.
     */
    @Synchronized
    fun resealAll(sealed: () -> Boolean = sealing) {
        val seal = sealed()
        val e = sp.edit()
        var changed = false
        for (router in _routers.value) for (what in SECRETS) {
            val key = secretKey(router.id, what)
            val was = sp.getString(key, null) ?: continue
            val now = texts.again(was, seal)
            if (now != was) { e.putString(key, now); changed = true }
        }
        if (changed) check(e.commit()) { "not saved" }
    }

    /** Deletes every router and its secrets ("Forgot PIN?"). Throws when something is left. */
    @Synchronized
    fun removeAll() {
        check(if (twice != null) twice.forget() else sp.edit().clear().commit()) { "not everything could be deleted" }
        damagedList = false
        CleartextPolicy.syncSaved(emptyList())
        _routers.value = emptyList()
        _activeId.value = null
    }

    private fun secretKey(id: String, what: String) = "secret_${id}_$what"

    private companion object {
        const val KEY_ROUTERS = "routers"
        const val KEY_ACTIVE = "active"
        val SECRETS = listOf("password", "session")
    }
}
