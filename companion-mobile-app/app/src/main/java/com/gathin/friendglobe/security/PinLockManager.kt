package com.gathin.friendglobe.security

import java.util.Locale

data class LockoutState(
    val failedAttempts: Int = 0,
    val lockoutUntilWallMs: Long = 0L,
    val lockoutUntilElapsedMs: Long = 0L,
    val lastElapsedMs: Long = 0L,
    val bootCount: Int = -1
)

/** Pure Kotlin escalating lockout calculator resistant to wall-clock changes and reboots. */
object PinLockManager {

    const val FREE_ATTEMPTS_BEFORE_LOCKOUT = 4
    const val MAX_LOCKOUT_MS = 30 * 60_000L

    fun lockoutDurationMs(failedAttempts: Int): Long = when {
        failedAttempts <= FREE_ATTEMPTS_BEFORE_LOCKOUT -> 0L
        failedAttempts == 5 -> 30_000L
        failedAttempts == 6 -> 60_000L
        failedAttempts == 7 -> 120_000L
        failedAttempts == 8 -> 300_000L
        failedAttempts == 9 -> 900_000L
        else -> MAX_LOCKOUT_MS
    }

    fun remainingLockoutMs(
        state: LockoutState,
        nowWallMs: Long,
        nowElapsedMs: Long,
        currentBootCount: Int
    ): Long {
        if (state.lockoutUntilWallMs <= 0L && state.lockoutUntilElapsedMs <= 0L) {
            return 0L
        }

        val rebooted =
            (state.bootCount >= 0 && currentBootCount >= 0 && state.bootCount != currentBootCount) ||
                (state.lastElapsedMs > 0L && nowElapsedMs < state.lastElapsedMs)

        val remWall = (state.lockoutUntilWallMs - nowWallMs).coerceAtLeast(0L)
        if (rebooted) {
            return remWall.coerceAtMost(MAX_LOCKOUT_MS)
        }

        val remElapsed = (state.lockoutUntilElapsedMs - nowElapsedMs).coerceAtLeast(0L)
        return maxOf(remWall, remElapsed).coerceAtMost(MAX_LOCKOUT_MS)
    }

    fun recordFailure(
        state: LockoutState,
        nowWallMs: Long,
        nowElapsedMs: Long,
        currentBootCount: Int
    ): LockoutState {
        val nextAttempts = state.failedAttempts + 1
        val duration = lockoutDurationMs(nextAttempts)
        return LockoutState(
            failedAttempts = nextAttempts,
            lockoutUntilWallMs = if (duration > 0L) nowWallMs + duration else 0L,
            lockoutUntilElapsedMs = if (duration > 0L) nowElapsedMs + duration else 0L,
            lastElapsedMs = nowElapsedMs,
            bootCount = currentBootCount
        )
    }

    fun reset(): LockoutState = LockoutState()

    fun remainingFreeAttempts(failedAttempts: Int): Int =
        (5 - failedAttempts).coerceAtLeast(0)

    fun formatCountdown(remainingMs: Long): String {
        val totalSeconds = if (remainingMs <= 0L) 0L else (remainingMs + 999L) / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}
