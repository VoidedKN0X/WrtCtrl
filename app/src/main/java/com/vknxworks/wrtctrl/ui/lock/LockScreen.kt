package com.vknxworks.wrtctrl.ui.lock

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.BoxWithConstraints
import android.widget.Toast
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.text.style.TextOverflow
import com.vknxworks.wrtctrl.ui.theme.pulseBackground
import com.vknxworks.wrtctrl.ui.components.ShieldScreen
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.vknxworks.wrtctrl.ui.components.CtrlSectionLabel
import com.vknxworks.wrtctrl.ui.theme.CtrlColors
import com.vknxworks.wrtctrl.ui.theme.CtrlType
import com.vknxworks.wrtctrl.ui.theme.SystemSans
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import com.vknxworks.wrtctrl.ui.components.PillButton
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.wrtctrl.AppContainer
import com.vknxworks.wrtctrl.R
import com.vknxworks.wrtctrl.container
import com.vknxworks.wrtctrl.data.lock.AppLock
import com.vknxworks.wrtctrl.data.lock.LockVault
import com.vknxworks.wrtctrl.data.lock.PinRequest
import com.vknxworks.wrtctrl.ui.components.ConfirmDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Covers the whole app while it's locked (and, for a moment at start-up, while the lock setting is
 * read), so nothing behind it is shown or can be tapped.
 */
@Composable
fun LockScreen(activity: FragmentActivity) {
    val state by AppLock.state.collectAsStateWithLifecycle()
    // Back leaves the app instead of reaching the screens behind the lock.
    BackHandler { activity.moveTaskToBack(true) }
    Surface(Modifier.fillMaxSize().pulseBackground(), color = androidx.compose.ui.graphics.Color.Transparent, contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onBackground) {
        if (state == AppLock.State.LOCKED) {
            PinOrLost(activity)
        }
    }
}

@Composable
private fun PinOrLost(activity: FragmentActivity) {
    val c = LocalContext.current.container
    val vault = c.vault
    when {
        AppLock.legacy || AppLock.unsure -> LegacyLockedScreen(activity)
        AppLock.renewing -> PinSetupScreen(
            activity,
            vault,
            title = stringResource(R.string.lock_renew_title),
            intro = stringResource(R.string.lock_renew_intro, LockVault.PIN_MIN),
            verifyCurrent = false,
            cancellable = false,
            onDone = { pin ->
                check(withContext(Dispatchers.Default) { vault.changePin(pin) }) { "locked" }
                // Locked while the PIN was being saved: the new PIN counts, and it is asked for now.
                if (vault.isOpen) c.onUnlocked() else AppLock.lock()
            },
            onCancel = {},
        )
        AppLock.resetting -> PinSetupScreen(
            activity,
            vault,
            title = stringResource(R.string.pin_choose_title),
            intro = stringResource(R.string.pin_change_intro, LockVault.PIN_MIN),
            verifyCurrent = false,
            cancellable = true,
            onDone = { pin -> c.resetLostLock(pin) },
            onCancel = { AppLock.resetting = false },
        )
        else -> PinLockScreen(activity)
    }
}

/**
 * PIN screens on top of the unlocked app: choosing a PIN after updating from the old lock, turning the
 * lock on or off, changing the PIN, and confirming a change ("Confirm changes").
 */
@Composable
fun LockOverlays(activity: FragmentActivity) {
    val context = LocalContext.current
    val texts = LocalResources.current
    val c = context.container
    val vault = c.vault
    val confirm = AppLock.confirm
    when {
        AppLock.legacy -> PinSetupScreen(
            activity,
            vault,
            title = stringResource(R.string.pin_choose_title),
            intro = stringResource(R.string.pin_migrate_intro),
            verifyCurrent = false,
            cancellable = false,
            onDone = { pin -> c.enableLock(pin, defaultBackgroundChecks(c)) },
            onCancel = {},
        )
        confirm != null -> ConfirmChangeScreen(activity, onResult = { ok -> confirm.complete(ok) })
        else -> when (AppLock.request) {
            PinRequest.ENABLE -> PinSetupScreen(
                activity,
                vault,
                title = stringResource(R.string.pin_choose_title),
                intro = stringResource(R.string.pin_choose_intro, LockVault.PIN_MIN),
                verifyCurrent = false,
                cancellable = true,
                onDone = { pin -> c.enableLock(pin, defaultBackgroundChecks(c)); AppLock.request = null },
                onCancel = { AppLock.request = null },
            )
            PinRequest.CHANGE -> PinSetupScreen(
                activity,
                vault,
                title = stringResource(R.string.pin_change_title),
                intro = stringResource(R.string.pin_change_intro, LockVault.PIN_MIN),
                verifyCurrent = true,
                cancellable = true,
                onDone = { pin ->
                    // Locked meanwhile: the old PIN stays, and saying nothing would look as if the new one counts.
                    check(withContext(Dispatchers.Default) { vault.changePin(pin) }) { "locked" }
                    AppLock.request = null
                },
                onCancel = { AppLock.request = null },
            )
            PinRequest.DISABLE -> PinSetupScreen(
                activity,
                vault,
                title = stringResource(R.string.pin_disable_title),
                intro = stringResource(R.string.pin_disable_intro),
                verifyCurrent = true,
                verifyOnly = true,
                cancellable = true,
                onDone = { c.disableLock(); AppLock.request = null },
                onCancel = { AppLock.request = null },
            )
            // With the PIN first: an app left open must not let somebody else's finger in for good.
            PinRequest.FINGERPRINT -> PinSetupScreen(
                activity,
                vault,
                title = stringResource(R.string.lock_fingerprint_prompt_title),
                intro = "",
                verifyCurrent = true,
                verifyOnly = true,
                cancellable = true,
                checkPin = vault::allowFingerprint,
                failed = R.string.lock_fingerprint_failed,
                onDone = {
                    // A fresh key each time, bound to the fingerprints the phone knows now.
                    val cipher = checkNotNull(withContext(Dispatchers.Default) { vault.biometricEnrolCipher() })
                    AppLock.biometricPrompt(
                        activity, texts.getString(R.string.lock_fingerprint_prompt_title), texts.getString(R.string.lock_fingerprint_prompt_subtitle), cipher,
                        onError = { if (it != null) Toast.makeText(activity, it, Toast.LENGTH_LONG).show() },
                    ) { unlocked ->
                        if (!vault.finishBiometricEnrol(unlocked)) Toast.makeText(activity, R.string.lock_fingerprint_failed, Toast.LENGTH_SHORT).show()
                    }
                    AppLock.request = null
                },
                onCancel = { AppLock.request = null },
            )
            null -> Unit
        }
    }
}

/**
 * Waits until the app is really back on screen: resumed, with its window focused. A fingerprint prompt asked
 * for earlier (while the app is still coming back from the background) is dropped by the system, on some
 * phones without any answer, which used to leave fingerprint unlock not working until the app was closed.
 */
private suspend fun awaitOnScreen(lifecycle: Lifecycle, windowInfo: WindowInfo) {
    lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
    snapshotFlow { windowInfo.isWindowFocused }.first { it }
}

/** Background checks stay on when they're in use (notifications), so turning the lock on doesn't silently stop them. */
private suspend fun defaultBackgroundChecks(c: AppContainer): Boolean {
    val n = c.notifySettings.current()
    return n.polling || n.push
}

@Composable
private fun LegacyLockedScreen(activity: FragmentActivity) {
    ShieldScreen()
    var error by remember { mutableStateOf<String?>(null) }
    fun unlock() = AppLock.legacyAuthenticate(activity) { error = it }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val windowInfo = LocalWindowInfo.current
    LaunchedEffect(AppLock.lockCount, AppLock.returns) {
        // No screen lock or fingerprint on the phone any more: there's nothing to confirm with, and
        // anyone holding the phone could already open it, so go straight to choosing a PIN.
        // When it isn't known whether the lock was on, only a phone without a screen lock opens without asking.
        if (if (AppLock.unsure) !AppLock.screenLockSet(activity) else !AppLock.legacyAvailable(activity)) {
            AppLock.markUnlocked()
            return@LaunchedEffect
        }
        // Asked for on every lock and every return, once the app is really on screen.
        awaitOnScreen(lifecycle, windowInfo)
        unlock()
    }
    Box(Modifier.fillMaxSize().systemBarsPadding().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 360.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            LockBadge()
            CtrlSectionLabel(stringResource(R.string.signal_lock_label))
            Text(stringResource(R.string.signal_locked), style = LockedTitle, textAlign = TextAlign.Center)
            Text(
                stringResource(if (AppLock.unsure) R.string.lock_unsure_body else R.string.pin_legacy_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center) }
            PillButton(stringResource(R.string.lock_unlock), onClick = { unlock() }, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun LockBadge() {
    Box(
        Modifier.size(72.dp).clip(RoundedCornerShape(24.dp)).background(CtrlColors.Accent),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Outlined.Lock, null, Modifier.size(30.dp), tint = CtrlColors.OnAccent) }
}

@Composable
private fun FingerprintButton(onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = KeyShape,
        border = BorderStroke(1.dp, CtrlColors.AccentText),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = CtrlColors.AccentText),
        modifier = Modifier.heightIn(min = 56.dp),
    ) {
        Icon(Icons.Outlined.Fingerprint, null, Modifier.size(24.dp))
        Spacer(Modifier.size(10.dp))
        Text(stringResource(R.string.pin_use_fingerprint))
    }
}

/** The lock screen when the PIN's key is lost: what happened, and the ways in. */
@Composable
private fun LostKeyFrame(title: String, message: String, error: String?, actions: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize().pulseBackground(), color = androidx.compose.ui.graphics.Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground) {
        // Scrolls when it doesn't fit (the phone on its side, large text): the way back in may not be below the edge.
        Box(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(32.dp), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 360.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LockBadge()
                Spacer(Modifier.height(12.dp))
                Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                if (error != null) Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                actions()
            }
        }
    }
}

/** The lock screen: PIN pad, fingerprint, and "Forgot PIN?". */
@Composable
private fun PinLockScreen(activity: FragmentActivity) {
    val c = LocalContext.current.container
    val texts = LocalResources.current
    val vault = c.vault
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val shake = remember { Animatable(0f) }
    var pin by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var lockout by remember { mutableLongStateOf(vault.lockoutRemaining()) }
    var forgetting by remember { mutableStateOf(false) }
    // The second question: for good?
    var sure by remember { mutableStateOf(false) }
    // The key behind the PIN can't be used, so no PIN opens this lock; the routers themselves are still there.
    var keyLost by remember { mutableStateOf(vault.pinKeyLost) }
    var tryPin by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    // The fingerprint was asked for and can't open it either.
    var fingerprintFailed by remember { mutableStateOf(false) }
    var resetting by remember { mutableStateOf(false) }
    val bioAvailable = remember(AppLock.lockCount, AppLock.returns) {
        vault.biometricEnabled && AppLock.biometricAvailable(activity) && !vault.pinRequired()
    }
    val wrongText = stringResource(R.string.pin_wrong)
    val changedText = stringResource(R.string.pin_fingerprint_changed)
    val failedText = stringResource(R.string.pin_fingerprint_failed)
    val promptTitle = stringResource(R.string.lock_prompt_title)
    val promptSubtitle = stringResource(R.string.lock_prompt_subtitle)

    LaunchedEffect(lockout > 0) {
        while (lockout > 0) {
            delay(500)
            lockout = vault.lockoutRemaining()
        }
    }

    fun askFingerprint() {
        val cipher = runCatching { vault.biometricUnlockCipher() }.getOrNull() ?: run {
            message = when {
                vault.fingerprintsChanged -> texts.getString(if (vault.pinKeyLost) R.string.lock_lost_fingerprint_changed else R.string.pin_fingerprint_changed)
                vault.pinKeyLost -> texts.getString(R.string.lock_lost_fingerprint_failed)
                else -> null
            }
            if (vault.pinKeyLost) fingerprintFailed = true
            return
        }
        AppLock.biometricPrompt(activity, promptTitle, promptSubtitle, cipher, onError = { message = it }) { unlocked ->
            when {
                !vault.unlockWithBiometric(unlocked) -> {
                    message = texts.getString(if (vault.pinKeyLost) R.string.lock_lost_fingerprint_failed else R.string.pin_fingerprint_failed)
                    if (vault.pinKeyLost) fingerprintFailed = true
                }
                vault.pinKeyLost -> AppLock.renewing = true
                else -> c.onUnlocked()
            }
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val windowInfo = LocalWindowInfo.current
    // Offered on every lock and every time you come back to the lock screen, once the app is really on screen.
    LaunchedEffect(AppLock.lockCount, AppLock.returns) {
        // Asked of the secure hardware itself, before any PIN: a phone update can make the key behind it useless.
        keyLost = withContext(Dispatchers.Default) { vault.checkPinKey() } == LockVault.PinKey.Lost
        if (keyLost || !bioAvailable) return@LaunchedEffect
        awaitOnScreen(lifecycle, windowInfo)
        askFingerprint()
    }

    fun submit() {
        if (checking || lockout > 0 || pin.length < LockVault.PIN_MIN) return
        val entered = pin
        checking = true
        scope.launch {
            // Slow on purpose (it makes guessing slow too), so off the main thread.
            val result = withContext(Dispatchers.Default) { vault.unlockWithPin(entered) }
            pin = ""
            if (result == LockVault.PinResult.Ok) {
                checking = false
                c.onUnlocked()
            } else {
                // Is it the PIN, or can the phone not use the key behind it?
                keyLost = withContext(Dispatchers.Default) { vault.checkPinKey() } == LockVault.PinKey.Lost
                checking = false
                if (keyLost) tryPin = false
                lockout = vault.lockoutRemaining()
                message = when {
                    keyLost -> null
                    result == LockVault.PinResult.NotTried -> texts.getString(R.string.lock_no_answer)
                    else -> wrongText
                }
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                for (x in listOf(18f, -14f, 10f, -6f, 0f)) shake.animateTo(x, tween(45))
            }
        }
    }

    if (keyLost && !tryPin) {
        val fingerprint = vault.biometricEnabled && AppLock.biometricAvailable(activity)
        val ownerKnown = remember(AppLock.returns) { AppLock.screenLockSet(activity) }
        LostKeyFrame(
            title = stringResource(R.string.signal_locked),
            message = stringResource(R.string.lock_key_lost) + " " + stringResource(
                when {
                    fingerprint && !fingerprintFailed -> R.string.lock_key_lost_fingerprint
                    ownerKnown -> R.string.lock_key_lost_reset
                    else -> R.string.lock_key_lost_forgot
                },
            ),
            error = message,
        ) {
            if (fingerprint) FingerprintButton { message = null; askFingerprint() }
            TextButton(
                enabled = !asking,
                onClick = {
                    asking = true
                    message = null
                    scope.launch {
                        keyLost = withContext(Dispatchers.Default) { vault.checkPinKey() } == LockVault.PinKey.Lost
                        asking = false
                        if (keyLost) message = texts.getString(R.string.lock_key_still_lost)
                    }
                },
            ) { Text(stringResource(R.string.lock_try_again), color = CtrlColors.AccentText) }
            TextButton(onClick = { message = null; tryPin = true }) { Text(stringResource(R.string.lock_try_pin), color = CtrlColors.AccentText) }
            // Only when the fingerprint doesn't do: these two lose something.
            if (!fingerprint || fingerprintFailed) {
                if (ownerKnown) TextButton(onClick = { resetting = true }) { Text(stringResource(R.string.lock_reset_keep), color = CtrlColors.Muted) }
                else TextButton(onClick = { sure = false; forgetting = true }) { Text(stringResource(R.string.pin_forgot), color = CtrlColors.Muted) }
            }
        }
    } else PinPadScreen(
        title = stringResource(R.string.signal_locked),
        titleDescription = stringResource(R.string.lock_title),
        message = when {
            lockout > 0 -> stringResource(R.string.pin_lockout, ((lockout + 999) / 1000).toInt())
            message != null -> message!!
            vault.biometricEnabled && vault.pinRequired() -> stringResource(R.string.pin_enter_restart)
            else -> stringResource(R.string.pin_enter)
        },
        isError = lockout > 0 || message != null,
        pin = pin,
        shake = shake.value,
        checking = checking,
        enabled = lockout == 0L && !checking,
        onDigit = { d ->
            if (pin.length < LockVault.PIN_MAX) {
                message = null
                pin += d
                if (pin.length == vault.pinLength) submit()
            }
        },
        onBackspace = { pin = pin.dropLast(1) },
        onConfirm = ::submit,
        showConfirm = pin.length >= LockVault.PIN_MIN && pin.length != vault.pinLength,
        // The fingerprint key sits on the keypad (bottom left), outlined in the accent.
        onFingerprint = if (bioAvailable) ::askFingerprint else null,
        bottom = {
            // With the PIN's key lost, this would erase what can still be saved.
            if (keyLost) TextButton(onClick = { message = null; tryPin = false }) { Text(stringResource(R.string.cancel)) }
            else TextButton(onClick = { sure = false; forgetting = true }) { Text(stringResource(R.string.pin_forgot)) }
        },
    )
    if (resetting) {
        ConfirmDialog(
            title = stringResource(R.string.lock_reset_keep),
            body = stringResource(R.string.lock_reset_keep_body),
            confirmLabel = stringResource(R.string.lock_reset_keep_confirm),
            onDismiss = { resetting = false },
            onConfirm = {
                resetting = false
                // Only the phone's owner may do this. The screen lock may have been taken off meanwhile; then nobody confirms it.
                if (AppLock.screenLockSet(activity)) {
                    AppLock.screenLockAuthenticate(activity, onCancel = {}) { error ->
                        if (error == null) AppLock.resetting = true else message = error
                    }
                }
            },
        )
    }
    if (forgetting) {
        ConfirmDialog(
            title = stringResource(if (sure) R.string.lock_erase_sure_title else R.string.pin_forgot_title),
            body = stringResource(if (sure) R.string.lock_erase_sure_body else R.string.pin_forgot_body),
            confirmLabel = stringResource(if (sure) R.string.pin_forgot_confirm else R.string.lock_erase_continue),
            onDismiss = { forgetting = false },
            onConfirm = {
                if (!sure) {
                    sure = true
                    return@ConfirmDialog
                }
                forgetting = false
                if (!AppLock.screenLockSet(activity)) {
                    // No screen lock on the phone to confirm with: nothing is left to protect after this.
                    c.resetLock()
                } else if (!activity.isFinishing && !activity.isDestroyed) {
                    // Only the phone's owner may reset it: confirm with the phone's own screen lock first.
                    AppLock.screenLockAuthenticate(activity, onCancel = {}) { error ->
                        if (error == null) c.resetLock() else message = error
                    }
                }
            },
        )
    }
}

/** "Confirm changes": the fingerprint or the PIN before something changes on a router. */
@Composable
private fun ConfirmChangeScreen(activity: FragmentActivity, onResult: (Boolean) -> Unit) {
    ShieldScreen()
    val c = LocalContext.current.container
    val texts = LocalResources.current
    val vault = c.vault
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val shake = remember { Animatable(0f) }
    var pin by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var lockout by remember { mutableLongStateOf(vault.lockoutRemaining()) }
    val bioAvailable = remember(AppLock.returns) {
        vault.biometricEnabled && AppLock.biometricAvailable(activity) && !vault.pinRequired()
    }
    val wrongText = stringResource(R.string.pin_wrong)
    val failedText = stringResource(R.string.pin_fingerprint_failed)
    val promptTitle = stringResource(R.string.lock_confirm_title)
    val promptSubtitle = stringResource(R.string.lock_confirm_subtitle)

    BackHandler { onResult(false) }
    LaunchedEffect(lockout > 0) {
        while (lockout > 0) {
            delay(500)
            lockout = vault.lockoutRemaining()
        }
    }

    fun askFingerprint() {
        val cipher = vault.biometricUnlockCipher() ?: return
        AppLock.biometricPrompt(activity, promptTitle, promptSubtitle, cipher, onError = { message = it }) { unlocked ->
            if (vault.unlockWithBiometric(unlocked)) onResult(true) else message = failedText
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val windowInfo = LocalWindowInfo.current
    // Offered when the screen opens and again every time you come back to it, once the app is really on screen.
    LaunchedEffect(AppLock.returns) {
        if (!bioAvailable) return@LaunchedEffect
        awaitOnScreen(lifecycle, windowInfo)
        askFingerprint()
    }

    fun submit() {
        if (checking || lockout > 0 || pin.length < LockVault.PIN_MIN) return
        val entered = pin
        checking = true
        scope.launch {
            val result = withContext(Dispatchers.Default) { vault.unlockWithPin(entered) }
            checking = false
            pin = ""
            if (result == LockVault.PinResult.Ok) {
                onResult(true)
            } else {
                lockout = vault.lockoutRemaining()
                message = if (result == LockVault.PinResult.NotTried) texts.getString(R.string.lock_no_answer) else wrongText
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                for (x in listOf(18f, -14f, 10f, -6f, 0f)) shake.animateTo(x, tween(45))
            }
        }
    }

    PinPadScreen(
        title = stringResource(R.string.lock_confirm_title),
        message = when {
            lockout > 0 -> stringResource(R.string.pin_lockout, ((lockout + 999) / 1000).toInt())
            message != null -> message!!
            else -> stringResource(R.string.pin_confirm_body)
        },
        isError = lockout > 0 || message != null,
        pin = pin,
        shake = shake.value,
        checking = checking,
        enabled = lockout == 0L && !checking,
        onDigit = { d ->
            if (pin.length < LockVault.PIN_MAX) {
                message = null
                pin += d
                if (pin.length == vault.pinLength) submit()
            }
        },
        onBackspace = { pin = pin.dropLast(1) },
        onConfirm = ::submit,
        showConfirm = pin.length >= LockVault.PIN_MIN && pin.length != vault.pinLength,
        // The fingerprint key sits on the keypad (bottom left), outlined in the accent.
        onFingerprint = if (bioAvailable) ::askFingerprint else null,
        bottom = {
            TextButton(onClick = { onResult(false) }) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/**
 * Choosing a PIN (twice), changing it (current, then new twice) or confirming it, to turn the lock off or the fingerprint
 * on. [onDone] runs in a coroutine; when it fails, the page stays and says [failed]. While a PIN is checked or saved, Back
 * and Cancel do nothing: it would go on underneath, and count.
 */
@Composable
private fun PinSetupScreen(
    activity: FragmentActivity,
    vault: LockVault,
    title: String,
    intro: String,
    verifyCurrent: Boolean,
    cancellable: Boolean,
    onDone: suspend (String) -> Unit,
    onCancel: () -> Unit,
    verifyOnly: Boolean = false,
    checkPin: (String) -> LockVault.PinResult = vault::unlockWithPin,
    failed: Int = if (verifyOnly) R.string.lock_off_failed else R.string.pin_save_failed,
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val shake = remember { Animatable(0f) }
    // 0 = current PIN, 1 = new PIN, 2 = repeat new PIN
    var step by remember { mutableIntStateOf(if (verifyCurrent) 0 else 1) }
    var pin by remember { mutableStateOf("") }
    var first by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    // Only checking the current PIN waits; choosing a new one after the fingerprint opened the lock does not.
    var lockout by remember { mutableLongStateOf(if (verifyCurrent) vault.lockoutRemaining() else 0L) }

    LaunchedEffect(lockout > 0) {
        while (lockout > 0) {
            delay(500)
            lockout = vault.lockoutRemaining()
        }
    }

    BackHandler {
        if (busy) return@BackHandler
        if (cancellable) onCancel() else activity.moveTaskToBack(true)
    }

    fun wrong(text: Int) {
        message = text
        pin = ""
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch { for (x in listOf(18f, -14f, 10f, -6f, 0f)) shake.animateTo(x, tween(45)) }
    }

    fun finish(newPin: String) {
        busy = true
        saving = true
        scope.launch {
            runCatching { onDone(newPin) }.onFailure {
                busy = false
                saving = false
                wrong(failed)
            }
        }
    }

    fun next() {
        if (busy || lockout > 0) return
        when (step) {
            0 -> {
                if (pin.length < LockVault.PIN_MIN) return
                val entered = pin
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.Default) { checkPin(entered) }
                    busy = false
                    if (result == LockVault.PinResult.Ok) {
                        pin = ""
                        message = null
                        if (verifyOnly) finish(entered) else step = 1
                    } else {
                        lockout = vault.lockoutRemaining()
                        wrong(if (result == LockVault.PinResult.NotTried) R.string.lock_no_answer else R.string.pin_wrong)
                    }
                }
            }
            1 -> {
                if (pin.length < LockVault.PIN_MIN) return
                if (pin.toSet().size == 1 || "0123456789012".contains(pin) || "9876543210987".contains(pin)) {
                    wrong(R.string.pin_too_easy)
                    return
                }
                first = pin
                pin = ""
                message = null
                step = 2
            }
            else -> {
                if (pin != first) {
                    first = ""
                    step = 1
                    wrong(R.string.pin_mismatch)
                    return
                }
                finish(pin)
            }
        }
    }

    PinPadScreen(
        title = title,
        message = when {
            saving -> stringResource(R.string.lock_saving)
            lockout > 0 -> stringResource(R.string.pin_lockout, ((lockout + 999) / 1000).toInt())
            message != null -> stringResource(message!!)
            step == 0 -> stringResource(R.string.pin_current)
            step == 1 -> intro
            else -> stringResource(R.string.pin_repeat)
        },
        isError = !saving && (lockout > 0 || message != null),
        pin = pin,
        shake = shake.value,
        checking = busy,
        enabled = !busy && lockout == 0L,
        onDigit = { d -> if (pin.length < LockVault.PIN_MAX) { message = null; pin += d } },
        onBackspace = { pin = pin.dropLast(1) },
        onConfirm = ::next,
        showConfirm = pin.length >= LockVault.PIN_MIN,
        confirmLabel = stringResource(if (step == 2 || (step == 0 && verifyOnly)) R.string.pin_done else R.string.pin_next),
        bottom = { if (cancellable) TextButton(onClick = onCancel, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
    )
}

private val LockedTitle = TextStyle(fontFamily = SystemSans, fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.035).em)
private val KeyShape = RoundedCornerShape(22.dp)

@Composable
private fun PinPadScreen(
    title: String,
    message: String,
    isError: Boolean,
    pin: String,
    shake: Float,
    checking: Boolean,
    enabled: Boolean,
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    onConfirm: () -> Unit,
    showConfirm: Boolean,
    confirmLabel: String = stringResource(R.string.pin_ok),
    titleDescription: String? = null,
    onFingerprint: (() -> Unit)? = null,
    bottom: @Composable () -> Unit,
) {
    // No floating windows over the PIN pad, and hidden from apps that misuse accessibility.
    ShieldScreen()
    val haptics = LocalHapticFeedback.current
    Surface(Modifier.fillMaxSize().pulseBackground(), color = androidx.compose.ui.graphics.Color.Transparent, contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onBackground) {
        BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()) {
            // Low and wide (the phone on its side): the digits next to the dots, or they would be below the edge.
            val low = maxHeight < 480.dp && maxWidth > maxHeight
            val gap = if (low) 8.dp else 12.dp
            val head: @Composable () -> Unit = {
                if (!low) {
                    LockBadge()
                    Spacer(Modifier.height(28.dp))
                }
                CtrlSectionLabel(stringResource(R.string.signal_lock_label))
                Spacer(Modifier.height(8.dp))
                Text(
                    title,
                    style = LockedTitle,
                    textAlign = TextAlign.Center,
                    modifier = if (titleDescription != null) Modifier.semantics { contentDescription = titleDescription } else Modifier,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isError) CtrlColors.Error else CtrlColors.Muted,
                    textAlign = TextAlign.Center,
                    minLines = 2,
                    modifier = Modifier.widthIn(max = 340.dp).keepsHeight(),
                )
                Spacer(Modifier.height(28.dp))
                Box(Modifier.height(20.dp).offset { IntOffset(shake.roundToInt(), 0) }, contentAlignment = Alignment.Center) {
                    if (checking) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = CtrlColors.AccentText)
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            repeat(maxOf(pin.length, LockVault.PIN_MIN)) { i ->
                                val cell = RoundedCornerShape(5.dp)
                                if (i < pin.length) {
                                    Box(Modifier.size(14.dp).clip(cell).background(CtrlColors.Accent))
                                } else {
                                    Box(Modifier.size(14.dp).border(2.dp, CtrlColors.PinEmpty, cell))
                                }
                            }
                        }
                    }
                }
            }
            val keys: @Composable () -> Unit = {
                Column(Modifier.widthIn(max = 360.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
                    listOf("123", "456", "789").forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                            row.forEach { d ->
                                DigitKey(d.toString(), enabled, Modifier.weight(1f)) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onDigit(d)
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                        // Bottom left: the fingerprint (outlined in the accent) when it's on, else OK for PINs
                        // that aren't checked automatically.
                        if (onFingerprint != null && !showConfirm) {
                            PadKey(
                                enabled = enabled,
                                onClick = onFingerprint,
                                label = stringResource(R.string.pin_use_fingerprint),
                                modifier = Modifier.weight(1f).border(1.dp, CtrlColors.AccentText, KeyShape),
                            ) { Icon(Icons.Outlined.Fingerprint, null, Modifier.size(26.dp), tint = CtrlColors.AccentText) }
                        } else {
                            PadKey(
                                enabled = enabled && showConfirm,
                                onClick = onConfirm,
                                label = confirmLabel,
                                modifier = Modifier.weight(1f).then(
                                    if (showConfirm) Modifier.background(CtrlColors.Accent, KeyShape) else Modifier,
                                ),
                            ) {
                                if (showConfirm) Text(confirmLabel, style = MaterialTheme.typography.labelLarge, color = CtrlColors.OnAccent, maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = MaterialTheme.typography.labelLarge.fontSize * 0.6f, maxFontSize = MaterialTheme.typography.labelLarge.fontSize, stepSize = 1.sp))
                            }
                        }
                        DigitKey("0", enabled, Modifier.weight(1f)) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onDigit('0')
                        }
                        PadKey(
                            enabled = enabled && pin.isNotEmpty(),
                            onClick = onBackspace,
                            label = stringResource(R.string.pin_delete),
                            modifier = Modifier.weight(1f),
                        ) { Icon(Icons.AutoMirrored.Outlined.Backspace, null, Modifier.size(24.dp), tint = CtrlColors.Muted) }
                    }
                }
                Spacer(Modifier.height(if (low) 0.dp else 16.dp))
                bottom()
            }
            if (low) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) { head() }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        CompositionLocalProvider(LocalKeyHeight provides 56.dp) { keys() }
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    head()
                    Spacer(Modifier.height(36.dp))
                    keys()
                }
            }
        }
    }
}

/** As tall as the tallest it was at this width: a long message that goes away at the first digit doesn't move the keys under your finger. */
@Composable
internal fun Modifier.keepsHeight(): Modifier {
    val was = remember { TallestAtWidth() }
    return layout { content, room ->
        val p = content.measure(room)
        layout(p.width, was.with(room.maxWidth, p.height)) { p.place(0, 0) }
    }
}

internal class TallestAtWidth {
    private var width = -1
    private var height = 0

    fun with(atWidth: Int, tall: Int): Int {
        height = if (atWidth == width) maxOf(height, tall) else tall
        width = atWidth
        return height
    }
}

/** A keypad key without the digit style (fingerprint, OK, delete). */
@Composable
private fun PadKey(enabled: Boolean, onClick: () -> Unit, label: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .height(68.dp)
            .clip(KeyShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** How tall the keys are: lower when the phone is on its side. */
private val LocalKeyHeight = compositionLocalOf { 68.dp }

@Composable
private fun DigitKey(label: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(LocalKeyHeight.current)
            .background(CtrlColors.Surface, KeyShape)
            .border(1.dp, CtrlColors.Outline, KeyShape)
            // After the background: drawn inside the clip, it was gone once a pressed key had been disabled and enabled again.
            .clip(KeyShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = CtrlType.Key, color = if (enabled) CtrlColors.Text else CtrlColors.Stopped) }
}
