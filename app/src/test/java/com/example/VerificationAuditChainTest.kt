package com.example

import com.example.security.AuditCategory
import com.example.security.RawAuditEntry
import com.example.security.VerificationAuditChain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VerificationAuditChainTest {

    @Test
    fun `buildChainedEntries links genesis and sequential SHA-256 hashes newest first`() {
        val raw = listOf(
            RawAuditEntry("e2", 1_700_000_010_000L, "VERIFICATION_SCAN", "Scanned IDM-123", "Paris", true),
            RawAuditEntry("e1", 1_700_000_000_000L, "PROFILE_UPDATE", "Updated residency", "Paris", true)
        )

        val chained = VerificationAuditChain.buildChainedEntries(raw)

        assertEquals(2, chained.size)
        // Newest entry first for UI
        assertEquals("e2", chained[0].id)
        assertEquals("e1", chained[1].id)
        // Oldest entry links to GENESIS
        assertEquals("GENESIS", chained[1].previousHashShort)
        // Newest entry links to oldest entry hash prefix
        assertEquals(chained[1].entryHashSha256.take(12).uppercase(), chained[0].previousHashShort)
        // 64 hex chars for SHA-256
        assertEquals(64, chained[0].entryHashSha256.length)
        assertEquals(VerificationAuditChain.computeChainRootSha256(chained), chained[0].entryHashSha256)
    }

    @Test
    fun `tampering with timestamp or description changes the chain root hash`() {
        val baseline = listOf(
            RawAuditEntry("e1", 1_700_000_000_000L, "VERIFICATION_SCAN", "Status: VERIFIED", "Lyon", true),
            RawAuditEntry("e2", 1_700_000_060_000L, "QR_ISSUED", "Issued offline QR", "Lyon", true)
        )
        val tamperedDesc = listOf(
            RawAuditEntry("e1", 1_700_000_000_000L, "VERIFICATION_SCAN", "Status: REVOKED", "Lyon", true),
            RawAuditEntry("e2", 1_700_000_060_000L, "QR_ISSUED", "Issued offline QR", "Lyon", true)
        )
        val tamperedTime = listOf(
            RawAuditEntry("e1", 1_700_000_000_001L, "VERIFICATION_SCAN", "Status: VERIFIED", "Lyon", true),
            RawAuditEntry("e2", 1_700_000_060_000L, "QR_ISSUED", "Issued offline QR", "Lyon", true)
        )

        val rootBase = VerificationAuditChain.computeChainRootSha256(VerificationAuditChain.buildChainedEntries(baseline))
        val rootDesc = VerificationAuditChain.computeChainRootSha256(VerificationAuditChain.buildChainedEntries(tamperedDesc))
        val rootTime = VerificationAuditChain.computeChainRootSha256(VerificationAuditChain.buildChainedEntries(tamperedTime))

        assertNotEquals(rootBase, rootDesc)
        assertNotEquals(rootBase, rootTime)
    }

    @Test
    fun `mergeAndDeduplicate prefers cloud copy within two second window and keeps offline entries`() {
        val cloud = listOf(
            RawAuditEntry("c1", 1_700_000_010_500L, "VERIFICATION_SCAN", "Scanned IDM-9", "Marseille", true)
        )
        val local = listOf(
            RawAuditEntry("l1", 1_700_000_010_000L, "VERIFICATION_SCAN", "Scanned IDM-9", "Marseille", false),
            RawAuditEntry("l2", 1_700_000_020_000L, "PROFILE_UPDATE", "Offline edit", "Marseille", false)
        )

        val merged = VerificationAuditChain.mergeAndDeduplicate(cloud, local)

        assertEquals(2, merged.size)
        assertEquals("l2", merged[0].id)
        assertEquals("c1", merged[1].id)
        assertTrue(merged[1].isCloudBacked)
    }

    @Test
    fun `classifyCategory maps audit actions accurately and formatIsoUtc outputs UTC Z string`() {
        assertEquals(AuditCategory.VERIFICATION, VerificationAuditChain.classifyCategory("VERIFICATION_SCAN"))
        assertEquals(AuditCategory.VAULT_DOCUMENTS, VerificationAuditChain.classifyCategory("WALLET_DOC_SAVED"))
        assertEquals(AuditCategory.PAYMENTS, VerificationAuditChain.classifyCategory("STRIPE_PAYMENT_SUCCESS"))
        assertEquals(AuditCategory.IDENTITY_SECURITY, VerificationAuditChain.classifyCategory("PROFILE_UPDATE"))
        assertEquals(AuditCategory.OTHER, VerificationAuditChain.classifyCategory("CREATE_POST"))
        assertEquals("1970-01-01T00:00:00Z", VerificationAuditChain.formatIsoUtc(0L))
    }
}
