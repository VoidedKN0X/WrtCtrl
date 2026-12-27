package com.vknxworks.wrtctrl

import com.vknxworks.wrtctrl.ui.components.OverlayShield
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.fragment.app.FragmentActivity
import com.vknxworks.wrtctrl.data.lock.AppLock
import com.vknxworks.wrtctrl.ui.lock.LockOverlays
import com.vknxworks.wrtctrl.ui.lock.LockScreen
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.wrtctrl.ui.components.ScreenPrivacy
import com.vknxworks.wrtctrl.ui.nav.AppRoot
import com.vknxworks.wrtctrl.ui.theme.WrtCtrlTheme
import com.vknxworks.wrtctrl.ui.theme.SignalSystemBars
import com.vknxworks.wrtctrl.ui.theme.isSystemDark
import com.vknxworks.wrtctrl.ui.theme.signalBarStyle
import com.vknxworks.wrtctrl.ui.components.WindowPrivacy
import com.vknxworks.wrtctrl.ui.components.LocalAppCovered
import com.vknxworks.wrtctrl.ui.components.ApplyDialog
import com.vknxworks.wrtctrl.ui.components.NotSavedNotice
import com.vknxworks.wrtctrl.ui.components.SettingsNotice
import com.vknxworks.wrtctrl.ui.nav.Shortcuts

/**
 * Whether this process has shown the app before. Opened from the recent apps after Android ended it, the app comes back
 * with its saved state: that is opening it too, turning the phone isn't.
 */
private var openedBefore = false

/** A FragmentActivity (not just a ComponentActivity) because the fingerprint prompt needs one. */
class MainActivity : FragmentActivity() {
    private val handledIntents = HandledIntents()

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        handledIntents.save(outState)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Debug builds only (QA on a phone with a password manager): no autofill pop-ups over the test's fields.
        // Release builds keep the normal autofill behaviour.
        if (BuildConfig.DEBUG) window.decorView.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        // Secure from the first frame (the lock is still being checked); lifted below once it's known.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        isSystemDark().let { dark -> enableEdgeToEdge(statusBarStyle = signalBarStyle(dark), navigationBarStyle = signalBarStyle(dark)) }
        // An app shortcut; not again when the activity is recreated (rotation).
        if (handledIntents.shouldTake(savedInstanceState, intent)) {
            handledIntents.taken(intent)
            runCatching { Shortcuts.handle(intent) }
        }
        val c = container
        AppLock.attach(this, c)
        // Not again when the activity is recreated (rotation).
        if (savedInstanceState == null) {
            c.cleanUpRemovedWidget()
        }
        if (savedInstanceState == null || !openedBefore) c.sessions.newStart()
        openedBefore = true
        setContent {
            val settings by c.settings.settings.collectAsStateWithLifecycle()
            val lock by AppLock.state.collectAsStateWithLifecycle()
            // A lock or PIN screen covers the app (also "Confirm changes" and choosing a PIN).
            val covered = lock != AppLock.State.UNLOCKED || AppLock.legacy || AppLock.request != null || AppLock.confirm != null
            // "Hide in screenshots" and "Hide in recent apps" (both off by default). FLAG_SECURE is always on
            // for sign-in and the lock and PIN screens, and with the app lock on Recents always
            // shows a blank card (a preview there would show your routers without the PIN).
            val secure = settings.hideScreenshots || covered || ScreenPrivacy.forced > 0
            WindowPrivacy(this, secure, hideRecents = settings.hideRecents || c.vault.enabled || AppLock.legacy)
            // No other app's floating window over the lock, PIN, password and confirm screens.
            OverlayShield(this, covered || ScreenPrivacy.shielded > 0)
            // Bars in the background colour, icons light in dark mode and dark in light mode.
            SignalSystemBars(this)
            WrtCtrlTheme(settings.theme, settings.dynamicColor) {
                Box(Modifier.fillMaxSize()) {
                    // The app stays underneath the lock (so nothing you typed is lost), but hidden from
                    // TalkBack and other accessibility services, which could otherwise read or tap it.
                    val hidden = lock != AppLock.State.UNLOCKED
                    // Closing (Back on the first screen, or swiped away): no new windows from here on.
                    val closing = isFinishing || isDestroyed
                    // Dialogs, sheets and menus of the app wait while the lock or a PIN screen covers it,
                    // instead of staying on top of it (where they could still be tapped).
                    CompositionLocalProvider(LocalAppCovered provides (covered || closing)) {
                        Box(if (hidden) Modifier.fillMaxSize().clearAndSetSemantics { } else Modifier.fillMaxSize()) { AppRoot() }
                        // Every configuration change: saving, the rollback countdown and the outcome.
                        if (lock == AppLock.State.UNLOCKED) ApplyDialog()
                        // Not while a PIN screen covers the app: this is a window of its own.
                        if (!covered && !closing) SettingsNotice(c.settings.safe)
                        NotSavedNotice(c.settings.notSaved)
                    }
                    CompositionLocalProvider(LocalAppCovered provides closing) {
                        if (lock == AppLock.State.UNLOCKED) {
                            // Choosing or changing the app PIN, and "Confirm changes".
                            LockOverlays(this@MainActivity)
                        } else {
                            // Covers everything until unlocked (and while the lock setting is read at start-up).
                            LockScreen(this@MainActivity)
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handledIntents.taken(intent)
        setIntent(intent)
        // MainActivity can be opened by other apps: an intent that can't be read is ignored.
        runCatching { Shortcuts.handle(intent) }
    }
}
