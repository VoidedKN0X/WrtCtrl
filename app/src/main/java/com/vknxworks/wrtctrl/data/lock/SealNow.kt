package com.vknxworks.wrtctrl.data.lock

/**
 * Whether a login that is written now is sealed with the app lock: as [wanted] says, but not while the lock is being
 * turned off, because its key goes in a moment and what is sealed with it is lost then.
 *
 * A store asks under its own lock and writes before it lets go of it. So what was sealed just before is unsealed by
 * [turnOff]'s own turn, and what comes later isn't sealed. Only for writing: whether a locked app may use its logins is
 * something else.
 */
class SealNow(@PublishedApi internal val wanted: () -> Boolean) {
    @Volatile @PublishedApi internal var leaving = false

    /** [then]: what the settings are about to say, when that isn't saved yet. */
    operator fun invoke(then: () -> Boolean = wanted): Boolean = !leaving && then()

    /**
     * [LockVault.turnOff], with nothing sealed any more from before [unseal] until the lock is off, or on again for good.
     * Cut off in between, the lock is still on and the next unlock seals. Inline, so that both may suspend.
     */
    inline fun turnOff(vault: LockVault, sealAgain: () -> Unit = {}, unseal: () -> Unit = {}) {
        leaving = true
        try {
            vault.turnOff(sealAgain = { leaving = false; sealAgain() }, unseal = unseal)
        } finally {
            leaving = false
        }
    }
}
