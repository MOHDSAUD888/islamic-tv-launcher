package com.gathin.friendglobe

import com.gathin.friendglobe.security.HashedSecret
import com.gathin.friendglobe.security.PinCrypto
import com.gathin.friendglobe.security.PinLockManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinCryptoAndLockTest {

    @Test
    fun isValidPinAccepts4To6AsciiDigitsOnly() {
        assertTrue(PinCrypto.isValidPin("0000"))
        assertTrue(PinCrypto.isValidPin("1234"))
        assertTrue(PinCrypto.isValidPin("12345"))
        assertTrue(PinCrypto.isValidPin("987654"))

        assertFalse(PinCrypto.isValidPin(""))
        assertFalse(PinCrypto.isValidPin("123"))
        assertFalse(PinCrypto.isValidPin("1234567"))
        assertFalse(PinCrypto.isValidPin("12a4"))
        assertFalse(PinCrypto.isValidPin("12 4"))
        assertFalse(PinCrypto.isValidPin(" 1234"))
        assertFalse(PinCrypto.isValidPin("1234 "))
        assertFalse(PinCrypto.isValidPin("12-34"))
        // Arabic-Indic and Devanagari Unicode digits must be rejected
        assertFalse(PinCrypto.isValidPin("\u0661\u0662\u0663\u0664"))
        assertFalse(PinCrypto.isValidPin("\u0967\u0968\u0969\u096A"))
    }

    @Test
    fun hashAndVerifySecretWithFastIterations() {
        val hashed = PinCrypto.hashSecret("2580", iterations = 1_000)
        assertEquals(PinCrypto.ALGORITHM, hashed.algorithm)
        assertEquals(1_000, hashed.iterations)
        assertTrue(hashed.hashBase64.isNotBlank())
        assertTrue(hashed.saltBase64.isNotBlank())

        assertTrue(PinCrypto.verifySecret("2580", hashed))
        assertFalse(PinCrypto.verifySecret("2581", hashed))
        assertFalse(PinCrypto.verifySecret("", hashed))

        val hashedAgain = PinCrypto.hashSecret("2580", iterations = 1_000)
        assertNotEquals(hashed.saltBase64, hashedAgain.saltBase64)
        assertNotEquals(hashed.hashBase64, hashedAgain.hashBase64)
        assertTrue(PinCrypto.verifySecret("2580", hashedAgain))
    }

    @Test
    fun defaultIterationsEndToEndWorks() {
        assertEquals(120_000, PinCrypto.DEFAULT_ITERATIONS)
        val hashed = PinCrypto.hashSecret("4826")
        assertEquals(120_000, hashed.iterations)
        assertEquals(PinCrypto.ALGORITHM, hashed.algorithm)
        assertTrue(PinCrypto.verifySecret("4826", hashed))
        assertFalse(PinCrypto.verifySecret("4827", hashed))
    }

    @Test
    fun verifySecretReturnsFalseOnMalformedStoredHash() {
        val valid = PinCrypto.hashSecret("1234", iterations = 1_000)

        assertFalse(PinCrypto.verifySecret("1234", HashedSecret("", valid.saltBase64, 1_000, PinCrypto.ALGORITHM)))
        assertFalse(PinCrypto.verifySecret("1234", HashedSecret(valid.hashBase64, "", 1_000, PinCrypto.ALGORITHM)))
        assertFalse(PinCrypto.verifySecret("1234", HashedSecret("!!!not-base64!!!", valid.saltBase64, 1_000, PinCrypto.ALGORITHM)))
        assertFalse(PinCrypto.verifySecret("1234", HashedSecret(valid.hashBase64, "!!!not-base64!!!", 1_000, PinCrypto.ALGORITHM)))
        assertFalse(PinCrypto.verifySecret("1234", HashedSecret(valid.hashBase64, valid.saltBase64, 0, PinCrypto.ALGORITHM)))
        assertFalse(PinCrypto.verifySecret("1234", HashedSecret(valid.hashBase64, valid.saltBase64, -5, PinCrypto.ALGORITHM)))
        assertFalse(PinCrypto.verifySecret("1234", HashedSecret(valid.hashBase64, valid.saltBase64, 1_000, "NoSuchAlgorithm")))
        assertFalse(PinCrypto.verifySecret("1234", HashedSecret(valid.hashBase64, valid.saltBase64, 1_000, "")))
    }

    @Test
    fun generateAndVerifyRecoveryCode() {
        val regex = Regex("^[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}$")
        val code1 = PinCrypto.generateRecoveryCode()
        val code2 = PinCrypto.generateRecoveryCode()

        assertTrue("Expected format XXXX-XXXX-XXXX, got $code1", regex.matches(code1))
        assertTrue("Expected format XXXX-XXXX-XXXX, got $code2", regex.matches(code2))
        assertNotEquals(code1, code2)

        val stored = PinCrypto.hashRecoveryCode(code1, iterations = 1_000)
        val noHyphensLower = code1.replace("-", "").lowercase()
        val spaced = code1.replace("-", "  ") + " "

        assertTrue(PinCrypto.verifyRecoveryCode(code1, stored))
        assertTrue(PinCrypto.verifyRecoveryCode(noHyphensLower, stored))
        assertTrue(PinCrypto.verifyRecoveryCode(spaced, stored))
        assertFalse(PinCrypto.verifyRecoveryCode(code2, stored))
        assertFalse(PinCrypto.verifyRecoveryCode("ABCD-EFGH", stored))
        assertFalse(PinCrypto.verifyRecoveryCode("", stored))
    }

    @Test
    fun normalizeRecoveryCodeStripsHyphensAndWhitespace() {
        assertEquals("ABCDEFGHJKLM", PinCrypto.normalizeRecoveryCode(" abcd-efgh jklm\t\n"))
    }

    @Test
    fun lockoutDurationMatchesExactSchedule() {
        val expected = listOf(
            0 to 0L,
            1 to 0L,
            2 to 0L,
            3 to 0L,
            4 to 0L,
            5 to 30_000L,
            6 to 60_000L,
            7 to 120_000L,
            8 to 300_000L,
            9 to 900_000L,
            10 to 1_800_000L,
            11 to 1_800_000L,
            12 to 1_800_000L
        )
        for ((attempts, durationMs) in expected) {
            assertEquals("attempts=$attempts", durationMs, PinLockManager.lockoutDurationMs(attempts))
        }
        assertEquals(4, PinLockManager.FREE_ATTEMPTS_BEFORE_LOCKOUT)
        assertEquals(1_800_000L, PinLockManager.MAX_LOCKOUT_MS)
    }

    @Test
    fun remainingLockoutHandlesClockTamperingAndReboot() {
        val baseWall = 1_700_000_000_000L
        val baseElapsed = 500_000L
        val boot = 7

        // Build state with 5 failed attempts -> 30s lockout
        var state = PinLockManager.reset()
        repeat(5) {
            state = PinLockManager.recordFailure(state, baseWall, baseElapsed, boot)
        }
        assertEquals(5, state.failedAttempts)
        assertEquals(baseWall + 30_000L, state.lockoutUntilWallMs)
        assertEquals(baseElapsed + 30_000L, state.lockoutUntilElapsedMs)

        // Active delay
        assertEquals(
            20_000L,
            PinLockManager.remainingLockoutMs(state, baseWall + 10_000L, baseElapsed + 10_000L, boot)
        )

        // Backward wall clock change on same boot does NOT bypass lockout and is capped at MAX_LOCKOUT_MS
        assertEquals(
            PinLockManager.MAX_LOCKOUT_MS,
            PinLockManager.remainingLockoutMs(state, baseWall - 3_600_000L, baseElapsed + 10_000L, boot)
        )

        // Forward wall clock manipulation does NOT bypass lockout when same boot (uses elapsedRealtime)
        assertEquals(
            25_000L,
            PinLockManager.remainingLockoutMs(state, baseWall + 3_600_000L, baseElapsed + 5_000L, boot)
        )

        // Reboot detected via lower elapsedRealtime -> falls back to remWall capped at MAX_LOCKOUT_MS
        assertEquals(
            18_000L,
            PinLockManager.remainingLockoutMs(state, baseWall + 12_000L, 1_000L, boot)
        )
        assertEquals(
            PinLockManager.MAX_LOCKOUT_MS,
            PinLockManager.remainingLockoutMs(state, baseWall - 99_999_999L, 1_000L, boot)
        )

        // Reboot detected via bootCount change -> falls back to remWall
        assertEquals(
            15_000L,
            PinLockManager.remainingLockoutMs(state, baseWall + 15_000L, baseElapsed + 15_000L, boot + 1)
        )

        // Expired delay returns 0
        assertEquals(
            0L,
            PinLockManager.remainingLockoutMs(state, baseWall + 30_000L, baseElapsed + 30_000L, boot)
        )
        assertEquals(
            0L,
            PinLockManager.remainingLockoutMs(state, baseWall + 60_000L, baseElapsed + 60_000L, boot)
        )
    }

    @Test
    fun recordFailureIncrementsAndResetClearsState() {
        var state = PinLockManager.reset()
        assertEquals(5, PinLockManager.remainingFreeAttempts(state.failedAttempts))

        state = PinLockManager.recordFailure(state, 1000L, 100L, 1)
        assertEquals(1, state.failedAttempts)
        assertEquals(0L, state.lockoutUntilWallMs)
        assertEquals(0L, state.lockoutUntilElapsedMs)
        assertEquals(4, PinLockManager.remainingFreeAttempts(state.failedAttempts))

        state = PinLockManager.recordFailure(state, 2000L, 200L, 1)
        state = PinLockManager.recordFailure(state, 3000L, 300L, 1)
        state = PinLockManager.recordFailure(state, 4000L, 400L, 1)
        assertEquals(4, state.failedAttempts)
        assertEquals(0L, state.lockoutUntilWallMs)
        assertEquals(1, PinLockManager.remainingFreeAttempts(state.failedAttempts))

        state = PinLockManager.recordFailure(state, 5000L, 500L, 1)
        assertEquals(5, state.failedAttempts)
        assertEquals(35_000L, state.lockoutUntilWallMs)
        assertEquals(30_500L, state.lockoutUntilElapsedMs)
        assertEquals(500L, state.lastElapsedMs)
        assertEquals(1, state.bootCount)
        assertEquals(0, PinLockManager.remainingFreeAttempts(state.failedAttempts))

        val cleared = PinLockManager.reset()
        assertEquals(0, cleared.failedAttempts)
        assertEquals(0L, cleared.lockoutUntilWallMs)
        assertEquals(0L, cleared.lockoutUntilElapsedMs)
        assertEquals(0L, cleared.lastElapsedMs)
        assertEquals(-1, cleared.bootCount)
        assertEquals(0L, PinLockManager.remainingLockoutMs(cleared, 0L, 0L, 1))
    }

    @Test
    fun formatCountdownUsesCeilingSecondsAsMmSs() {
        assertEquals("00:00", PinLockManager.formatCountdown(0L))
        assertEquals("00:00", PinLockManager.formatCountdown(-500L))
        assertEquals("00:01", PinLockManager.formatCountdown(1L))
        assertEquals("00:30", PinLockManager.formatCountdown(30_000L))
        assertEquals("01:02", PinLockManager.formatCountdown(61_200L))
        assertEquals("30:00", PinLockManager.formatCountdown(1_800_000L))
    }
}
