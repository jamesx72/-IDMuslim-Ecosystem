package com.example

import com.example.security.BiometricHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BiometricPolicyTest {

    @Test
    fun resolveAutoLockTimeoutMillis_mapsAllSupportedLabels() {
        assertEquals(0L, BiometricHelper.resolveAutoLockTimeoutMillis("Immédiat"))
        assertEquals(60_000L, BiometricHelper.resolveAutoLockTimeoutMillis("1 min"))
        assertEquals(300_000L, BiometricHelper.resolveAutoLockTimeoutMillis("5 min"))
        assertEquals(900_000L, BiometricHelper.resolveAutoLockTimeoutMillis("15 min"))
        assertNull(BiometricHelper.resolveAutoLockTimeoutMillis("Jamais"))
        assertEquals(300_000L, BiometricHelper.resolveAutoLockTimeoutMillis("inconnu"))
    }

    @Test
    fun shouldLockSession_respectsEnabledAuthAndElapsedTimeout() {
        val now = 1_000_000L

        assertFalse(
            BiometricHelper.shouldLockSession(
                isLockEnabled = false,
                isAuthenticated = true,
                lastActiveMillis = 0L,
                nowMillis = now,
                timeoutLabel = "Immédiat",
                returningFromBackground = true
            )
        )
        assertFalse(
            BiometricHelper.shouldLockSession(
                isLockEnabled = true,
                isAuthenticated = false,
                lastActiveMillis = 0L,
                nowMillis = now,
                timeoutLabel = "Immédiat",
                returningFromBackground = true
            )
        )
        assertTrue(
            BiometricHelper.shouldLockSession(
                isLockEnabled = true,
                isAuthenticated = true,
                lastActiveMillis = now - 5_000L,
                nowMillis = now,
                timeoutLabel = "Immédiat",
                returningFromBackground = true
            )
        )
        assertFalse(
            BiometricHelper.shouldLockSession(
                isLockEnabled = true,
                isAuthenticated = true,
                lastActiveMillis = now - 30_000L,
                nowMillis = now,
                timeoutLabel = "1 min"
            )
        )
        assertTrue(
            BiometricHelper.shouldLockSession(
                isLockEnabled = true,
                isAuthenticated = true,
                lastActiveMillis = now - 60_000L,
                nowMillis = now,
                timeoutLabel = "1 min"
            )
        )
        assertFalse(
            BiometricHelper.shouldLockSession(
                isLockEnabled = true,
                isAuthenticated = true,
                lastActiveMillis = 0L,
                nowMillis = now,
                timeoutLabel = "Jamais",
                returningFromBackground = true
            )
        )
    }
}
