package com.gathin.friendglobe.security

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings

/**
 * Local persistence for hashed PIN, hashed recovery code, and lockout metadata.
 * Uses a dedicated SharedPreferences file and synchronous commit() so state survives force-kill.
 */
class PinStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isPinSet(): Boolean {
        val hash = prefs.getString(KEY_PIN_HASH, null)
        val salt = prefs.getString(KEY_PIN_SALT, null)
        return !hash.isNullOrBlank() && !salt.isNullOrBlank()
    }

    fun savePinAndRecovery(pinHash: HashedSecret, recoveryHash: HashedSecret): Boolean {
        return prefs.edit()
            .putHashedSecret(
                hashKey = KEY_PIN_HASH,
                saltKey = KEY_PIN_SALT,
                iterKey = KEY_PIN_ITERATIONS,
                algoKey = KEY_PIN_ALGORITHM,
                secret = pinHash
            )
            .putHashedSecret(
                hashKey = KEY_RECOVERY_HASH,
                saltKey = KEY_RECOVERY_SALT,
                iterKey = KEY_RECOVERY_ITERATIONS,
                algoKey = KEY_RECOVERY_ALGORITHM,
                secret = recoveryHash
            )
            .putLockoutState(PinLockManager.reset())
            .commit()
    }

    fun updatePinAndRecoveryAfterReset(pinHash: HashedSecret, newRecoveryHash: HashedSecret): Boolean =
        savePinAndRecovery(pinHash, newRecoveryHash)

    fun loadPinHash(): HashedSecret? =
        readHashedSecret(KEY_PIN_HASH, KEY_PIN_SALT, KEY_PIN_ITERATIONS, KEY_PIN_ALGORITHM)

    fun loadRecoveryHash(): HashedSecret? =
        readHashedSecret(
            KEY_RECOVERY_HASH,
            KEY_RECOVERY_SALT,
            KEY_RECOVERY_ITERATIONS,
            KEY_RECOVERY_ALGORITHM
        )

    fun loadLockoutState(): LockoutState = LockoutState(
        failedAttempts = prefs.getInt(KEY_FAILED_ATTEMPTS, 0),
        lockoutUntilWallMs = prefs.getLong(KEY_LOCKOUT_UNTIL_WALL_MS, 0L),
        lockoutUntilElapsedMs = prefs.getLong(KEY_LOCKOUT_UNTIL_ELAPSED_MS, 0L),
        lastElapsedMs = prefs.getLong(KEY_LAST_ELAPSED_MS, 0L),
        bootCount = prefs.getInt(KEY_BOOT_COUNT, -1)
    )

    fun saveLockoutState(state: LockoutState): Boolean =
        prefs.edit()
            .putLockoutState(state)
            .commit()

    fun clearLockout(): Boolean =
        saveLockoutState(PinLockManager.reset())

    fun currentBootCount(): Int =
        runCatching {
            Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1)
        }.getOrDefault(-1)

    fun remainingLockoutMs(
        nowWallMs: Long = System.currentTimeMillis(),
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): Long = PinLockManager.remainingLockoutMs(
        state = loadLockoutState(),
        nowWallMs = nowWallMs,
        nowElapsedMs = nowElapsedMs,
        currentBootCount = currentBootCount()
    )

    fun recordFailedAttempt(
        nowWallMs: Long = System.currentTimeMillis(),
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): LockoutState {
        val next = PinLockManager.recordFailure(
            state = loadLockoutState(),
            nowWallMs = nowWallMs,
            nowElapsedMs = nowElapsedMs,
            currentBootCount = currentBootCount()
        )
        saveLockoutState(next)
        return next
    }

    private fun readHashedSecret(
        hashKey: String,
        saltKey: String,
        iterKey: String,
        algoKey: String
    ): HashedSecret? {
        val hash = prefs.getString(hashKey, null)?.takeIf { it.isNotBlank() } ?: return null
        val salt = prefs.getString(saltKey, null)?.takeIf { it.isNotBlank() } ?: return null
        val iterations = prefs.getInt(iterKey, 0)
        val algorithm = prefs.getString(algoKey, null)?.takeIf { it.isNotBlank() } ?: return null
        if (iterations <= 0) return null
        return HashedSecret(hash, salt, iterations, algorithm)
    }

    private fun SharedPreferences.Editor.putHashedSecret(
        hashKey: String,
        saltKey: String,
        iterKey: String,
        algoKey: String,
        secret: HashedSecret
    ): SharedPreferences.Editor = this
        .putString(hashKey, secret.hashBase64)
        .putString(saltKey, secret.saltBase64)
        .putInt(iterKey, secret.iterations)
        .putString(algoKey, secret.algorithm)

    private fun SharedPreferences.Editor.putLockoutState(
        state: LockoutState
    ): SharedPreferences.Editor = this
        .putInt(KEY_FAILED_ATTEMPTS, state.failedAttempts)
        .putLong(KEY_LOCKOUT_UNTIL_WALL_MS, state.lockoutUntilWallMs)
        .putLong(KEY_LOCKOUT_UNTIL_ELAPSED_MS, state.lockoutUntilElapsedMs)
        .putLong(KEY_LAST_ELAPSED_MS, state.lastElapsedMs)
        .putInt(KEY_BOOT_COUNT, state.bootCount)

    private companion object {
        const val PREFS_NAME = "friend_globe_security"

        const val KEY_PIN_HASH = "pin_hash"
        const val KEY_PIN_SALT = "pin_salt"
        const val KEY_PIN_ITERATIONS = "pin_iterations"
        const val KEY_PIN_ALGORITHM = "pin_algorithm"

        const val KEY_RECOVERY_HASH = "recovery_hash"
        const val KEY_RECOVERY_SALT = "recovery_salt"
        const val KEY_RECOVERY_ITERATIONS = "recovery_iterations"
        const val KEY_RECOVERY_ALGORITHM = "recovery_algorithm"

        const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        const val KEY_LOCKOUT_UNTIL_WALL_MS = "lockout_until_wall_ms"
        const val KEY_LOCKOUT_UNTIL_ELAPSED_MS = "lockout_until_elapsed_ms"
        const val KEY_LAST_ELAPSED_MS = "last_elapsed_ms"
        const val KEY_BOOT_COUNT = "boot_count"
    }
}
