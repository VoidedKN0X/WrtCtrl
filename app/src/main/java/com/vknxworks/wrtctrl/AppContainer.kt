package com.vknxworks.wrtctrl

import android.content.Context
import com.vknxworks.wrtctrl.data.api.SignIns
import com.vknxworks.wrtctrl.data.lock.AppLock
import com.vknxworks.wrtctrl.data.lock.LockPrefs
import com.vknxworks.wrtctrl.data.lock.LockReset
import com.vknxworks.wrtctrl.data.lock.LockVault
import com.vknxworks.wrtctrl.data.lock.SealNow
import com.vknxworks.wrtctrl.data.router.CleartextPolicy
import com.vknxworks.wrtctrl.data.router.RouterStore
import com.vknxworks.wrtctrl.data.router.Sessions
import com.vknxworks.wrtctrl.data.router.Changes
import com.vknxworks.wrtctrl.data.router.ClientNotes
import com.vknxworks.wrtctrl.data.notify.CheckStore
import com.vknxworks.wrtctrl.data.notify.Notifier
import com.vknxworks.wrtctrl.data.notify.NotifySettingsRepository
import com.vknxworks.wrtctrl.data.notify.RefusedNotice
import com.vknxworks.wrtctrl.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.work.WorkManager
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Manual dependency container; one per process. */
class AppContainer(val context: Context) {
    /**
     * Work that outlives a screen (saving settings, refreshes). A failure in one of these
     * (a router that went away, storage that can't be read right now) must never take the app down, also
     * not while it's closing: the next refresh tries again.
     */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> })

    val settings = SettingsRepository(context, appScope)

    /**
     * Shared HTTP client. Each router gets a copy with its own certificate pin, so a pinned certificate
     * is only ever accepted for the router it belongs to. Redirects are not followed: ubus never
     * redirects, and following one could send the session to another host. Plain HTTP only goes to
     * router addresses the user accepted it for ([CleartextPolicy]), checked on every request.
     */
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor(CleartextPolicy.interceptor)
        .addNetworkInterceptor(CleartextPolicy.interceptor)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", "WrtCtrl/${BuildConfig.VERSION_NAME} (Android)")
                    .build(),
            )
        }
        .build()

    /** The app lock's PIN, fingerprint key and the key that seals router logins while locked. */
    val vault = LockVault(context, "wrtctrl")
    val lockPrefs = LockPrefs(context)

    /** Router logins are sealed with the app PIN: the lock is on and background checks are off. */
    fun sealing(): Boolean = vault.enabled && !lockPrefs.backgroundChecks

    /** Background work (notifications) can't read the logins right now. */
    fun backgroundBlocked(): Boolean = sealing() && !vault.isOpen

    /** The same for whoever writes a login, also while the lock is being turned off. */
    private val sealNow = SealNow(::sealing)
    val routerStore = RouterStore(context, vault) { sealNow() }
    /** Which saved sign-ins were refused: those aren't sent again by themselves. */
    private val refusals by lazy { context.getSharedPreferences(SignIns.PREFS, Context.MODE_PRIVATE) }
    val refusedNotice = RefusedNotice(
        refused = { refusals.getStringSet(SignIns.KEY, null).orEmpty() },
        told = { refusals.getStringSet(RefusedNotice.KEY, null).orEmpty() },
        keep = { refusals.edit().putStringSet(RefusedNotice.KEY, it).apply() },
        cancel = { Notifier.cancel(context, RefusedNotice.key(it)) },
    )
    private val signIns = SignIns(
        load = { refusals.getStringSet(SignIns.KEY, null).orEmpty() },
        save = {
            refusals.edit().putStringSet(SignIns.KEY, it).apply()
            refusedNotice.changed(it)
        },
    )
    val sessions = Sessions(routerStore, http, appScope, signIns, initiallyLocked = sealing())

    /** Every configuration change goes through here: uci apply with rollback, then confirm. */
    val changes = Changes()

    val notifySettings = NotifySettingsRepository(settings.safe, appScope)

    /** Removes a router and everything WrtCtrl keeps about it on the phone. What to say about it, with the router's name, or null. */
    suspend fun removeRouter(id: String): Int? = withContext(Dispatchers.IO) {
        val all = runCatching { sessions.remove(id) }.getOrNull() ?: return@withContext R.string.remove_not_saved
        CheckStore.forget(context, id)
        ClientNotes.forget(context, id)
        Notifier.cancelRouter(context, id)
        if (all) null else R.string.remove_aside_left
    }

    /** Turns the app lock on with [pin]. [backgroundChecks]: keep notifications working while locked. */
    suspend fun enableLock(pin: String, backgroundChecks: Boolean) {
        // Unlocked first, so the lock screen doesn't flash up while the PIN is being saved.
        AppLock.markUnlocked()
        withContext(Dispatchers.Default) {
            lockPrefs.backgroundChecks = backgroundChecks
            vault.setUp(pin)
            // The PIN counts from here on; what fails now is done at the next unlock.
            runCatching { routerStore.resealAll() }
        }
        // Only the old lock's switch, which no longer counts once there is a PIN: the PIN is on, whether this is saved or not.
        runCatching { settings.update(quiet = true) { it.copy(lockOnOpen = false) } }
    }

    /** Turns the app lock off (after the PIN was confirmed): logins go back to Keystore-only encryption. */
    suspend fun disableLock() {
        // Without its settings nothing changes: "Confirm changes" would stay on in them, and look like the old lock.
        val was = settings.saved() ?: throw IOException("the settings can't be read")
        withContext(Dispatchers.Default) {
            sealNow.turnOff(
                vault,
                sealAgain = {
                    // Still on: sealed again at once, and "Confirm changes" as it was. What can't be saved now either is sealed at the next unlock.
                    withContext(NonCancellable) {
                        runCatching { routerStore.resealAll() }
                        runCatching { settings.update(quiet = true) { it.copy(lockOnOpen = was.lockOnOpen, lockChanges = was.lockChanges) } }
                    }
                },
            ) {
                routerStore.resealAll()
                settings.update(quiet = true) { it.copy(lockOnOpen = false, lockChanges = false) }
            }
        }
        lockPrefs.backgroundChecks = false
        sessions.setLocked(false)
    }

    /**
     * Switches "Background checks while locked" (only while unlocked, so every login can be re-encrypted). False when the
     * logins couldn't be written the other way just now; nothing changed then.
     */
    suspend fun setBackgroundChecks(on: Boolean): Boolean = withContext(Dispatchers.Default) {
        val was = lockPrefs.backgroundChecks
        // First, so that a login renewed meanwhile is already written the new way.
        lockPrefs.backgroundChecks = on
        runCatching { routerStore.resealAll() }.onFailure { lockPrefs.backgroundChecks = was }.isSuccess
    }

    /**
     * The PIN chosen after resetting a lock whose key was lost. It takes the place of the old one in one step. Routers and
     * settings stay; logins sealed with the lost lock can't be opened any more, and WrtCtrl asks for them again.
     */
    suspend fun resetLostLock(pin: String) {
        withContext(Dispatchers.Default) { vault.setUp(pin) }
        // Locked while the PIN was being saved: the new PIN counts, and it is asked for now.
        if (vault.isOpen) onUnlocked() else AppLock.lock()
    }

    /**
     * "Forgot PIN?": the PIN can't be recovered, and skipping it would make the lock pointless, so everything the app
     * keeps in its own storage is erased with it (Android does that in one go and closes the app). Nothing outside
     * that storage is touched.
     * It is written down before anything goes and finished at the next start when it is cut off ([LockReset]).
     */
    fun resetLock() {
        appScope.launch { runReset() }
    }

    /** At the start, before anything is shown: finishes a reset that was cut off. */
    fun finishReset() {
        if (vault.unfinishedReset != null) appScope.launch { runReset() }
    }

    private suspend fun runReset() {
        // The push address stops working before it's forgotten here.
        // Can't be written down (a full phone): nothing is touched, and the lock stays on.
        if (runCatching { vault.startReset(LockReset.ERASE) }.isFailure) return LockReset.tellFailed(context)
        runCatching { com.vknxworks.wrtctrl.data.notify.Push.unregister(context) }
        val ok = LockReset.run(vault, LockReset.ERASE, eraseAll = { LockReset.eraseApp(context) }) { error("WrtCtrl erases everything") }
        if (!ok) LockReset.tellFailed(context)
    }

    /** Locked: wipe the key from memory and drop the client that holds the login. */
    fun onLocked() {
        vault.close()
        if (sealing()) sessions.setLocked(true)
    }

    /**
     * The home-screen widget and the Quick Settings tile were removed. An install that had the widget placed
     * still has its 30-minute refresh job and its saved snapshot: stop the job and delete the file. Runs off
     * the main thread and is harmless when there is nothing to clean up.
     */
    fun cleanUpRemovedWidget() {
        appScope.launch(Dispatchers.IO) {
            runCatching {
                val wm = WorkManager.getInstance(context)
                wm.cancelUniqueWork("wrtctrl-widget")
                wm.cancelUniqueWork("wrtctrl-widget-now")
            }
            runCatching { File(context.noBackupFilesDir, "widget.json").delete() }
        }
    }

    fun onUnlocked() {
        AppLock.markUnlocked()
        sessions.setLocked(false)
        // Seal any login left unsealed (WrtCtrl stopped between setting up the lock and sealing them).
        if (vault.enabled) appScope.launch(Dispatchers.Default) { runCatching { routerStore.resealAll() } }
    }

    init {
        // A router backup that was on its way when the app was closed: it holds passwords and keys.
        runCatching { com.vknxworks.wrtctrl.data.api.BackupCopy.clear(context.noBackupFilesDir) }
        // Encryption at rest: what an older version saved as ordinary data (the device nicknames and notes,
        // the background checks' saved state) is sealed once, in the background. Nothing waits for it:
        // both kinds are read either way.
        appScope.launch(Dispatchers.IO) {
            runCatching { ClientNotes.migrate(context) }
            CheckStore.sealExisting(context)
            // Without the lock's seal nothing else moves the logins to a new Keystore key, while the old one still works.
            if (!sealing()) runCatching { routerStore.resealAll() }
        }
    }
}

val Context.container: AppContainer
    get() = (applicationContext as WrtCtrlApp).container
