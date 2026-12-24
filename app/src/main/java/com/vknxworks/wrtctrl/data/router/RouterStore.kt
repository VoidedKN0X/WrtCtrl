package com.vknxworks.wrtctrl.data.router

import android.content.Context
import android.content.SharedPreferences
import com.vknxworks.wrtctrl.data.lock.LockVault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** The [RouterStore] on the phone. */
fun RouterStore(context: Context, vault: LockVault, sealing: () -> Boolean) = RouterStore(
    context.getSharedPreferences("routers", Context.MODE_PRIVATE),
    KeystoreCrypto,
    object : Sealer {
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
 * and never leaves it, see [KeystoreCrypto]. Nothing here is backed up or moved to another phone (see data_extraction_rules).
 */
class RouterStore(
    private val sp: SharedPreferences,
    private val box: SecretBox,
    lock: Sealer,
    /** Whether new secrets are also sealed with the app lock's key (app lock on, background checks off). */
    private val sealing: () -> Boolean,
) {
    private val texts = SavedTexts(box, lock)

    // Before the list below is read: that sets it.
    private var damagedList = false
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val listSerializer = ListSerializer(Router.serializer())

    private val _routers = MutableStateFlow(load().also(CleartextPolicy::syncSaved))
    val routers: StateFlow<List<Router>> = _routers.asStateFlow()

    private val _activeId = MutableStateFlow(sp.getString(KEY_ACTIVE, null)?.takeIf { id -> _routers.value.any { it.id == id } }
        ?: _routers.value.firstOrNull()?.id)
    val activeId: StateFlow<String?> = _activeId.asStateFlow()

    /** There is a saved list of routers, but it can't be read. It is put aside, never written over. */
    val damaged: Boolean get() = damagedList

    private fun load(): List<Router> = try {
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

    @Synchronized
    fun remove(id: String) {
        val list = _routers.value.filterNot { it.id == id }
        sp.edit()
            .putString(KEY_ROUTERS, json.encodeToString(listSerializer, list))
            .remove(secretKey(id, "password")).remove(secretKey(id, "session"))
            .remove(secretKey(id, "session_at")).remove(secretKey(id, "session_timeout"))
            .apply()
        CleartextPolicy.syncSaved(list)
        _routers.value = list
        if (_activeId.value == id) setActive(list.firstOrNull()?.id)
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

    /** Saves a login. What [s] says it couldn't open stays as it was saved. Throws when it can't be saved; nothing changed then. */
    @Synchronized
    fun saveSecrets(id: String, s: RouterSecrets) {
        val e = sp.edit()
        fun put(what: String, plain: String) {
            if (plain.isEmpty() && what in s.unreadable) return
            e.putString(secretKey(id, what), texts.write(plain, sealing()))
        }
        put("password", s.password)
        put("session", s.session)
        e.putLong(secretKey(id, "session_at"), s.sessionIssuedAt).putLong(secretKey(id, "session_timeout"), s.sessionTimeout)
        check(e.commit()) { "not saved" }
    }

    /**
     * Stores every router's secrets again, sealed with the app lock's key or not, and with a new Keystore key when they
     * have one from an earlier version. All or nothing: it throws when one can't be written the other way now. What can't
     * be opened any more stays as it is.
     */
    @Synchronized
    fun resealAll(seal: Boolean) {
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

    /** Deletes every router and its secrets ("Forgot PIN?"). */
    @Synchronized
    fun removeAll() {
        sp.edit().clear().commit()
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
