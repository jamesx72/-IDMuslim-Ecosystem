package com.example

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.security.CommunityBadgeProof
import com.example.security.CommunityBadgeState
import com.example.security.CommunityBadgeVerifier
import com.example.security.OfflineVerificationVerdict
import com.example.ui.components.CommunityBadgeProofDialog
import com.example.ui.components.VerifiedCommunityBadgeCard
import com.example.ui.theme.IDMuslimTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CommunityBadgeVerifierTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `verified active member with community produces valid ECDSA P-256 proof`() {
        val now = 1_760_000_000L
        val proof = CommunityBadgeVerifier.evaluateAndVerify(
            memberId = "IDM-BADGE-01",
            fullName = "Amina Benali",
            communityAffiliation = "Grande Mosquée de Lyon",
            verificationStatus = "VERIFIED",
            isVerified = true,
            isAccountSuspended = false,
            tier = "EMERALD",
            nowSeconds = now
        )

        assertEquals(CommunityBadgeState.VERIFIED_PROOF, proof.state)
        assertTrue(proof.isProofVerified)
        assertEquals(OfflineVerificationVerdict.VALID_DEVICE_KEY, proof.verdict)
        assertTrue(proof.keyFingerprintSha256.isNotBlank())
        assertTrue(proof.signaturePreview.isNotBlank())
        assertTrue(proof.signedTokenUrl.startsWith("https://verify.idmuslim.org/portal?t="))

        val reVerified = CommunityBadgeVerifier.verifyExistingToken(
            rawToken = proof.signedTokenUrl,
            expectedMemberId = "IDM-BADGE-01",
            expectedCommunity = "Grande Mosquée de Lyon",
            nowSeconds = now + 60L
        )
        assertEquals(CommunityBadgeState.VERIFIED_PROOF, reVerified.state)
    }

    @Test
    fun `unverified member stays pending without signed token`() {
        val proof = CommunityBadgeVerifier.evaluateAndVerify(
            memberId = "IDM-PEND-01",
            fullName = "Youssef Test",
            communityAffiliation = "IDMuslim Global",
            verificationStatus = "UNVERIFIED",
            isVerified = false,
            isAccountSuspended = false
        )

        assertEquals(CommunityBadgeState.PENDING_VERIFICATION, proof.state)
        assertFalse(proof.isProofVerified)
        assertEquals("", proof.signedTokenUrl)
    }

    @Test
    fun `suspended or revoked member produces revoked badge state`() {
        val proof = CommunityBadgeVerifier.evaluateAndVerify(
            memberId = "IDM-REV-01",
            fullName = "Revoked Member",
            communityAffiliation = "IDMuslim Global",
            verificationStatus = "REVOKED",
            isVerified = true,
            isAccountSuspended = false
        )

        assertEquals(CommunityBadgeState.REVOKED_OR_SUSPENDED, proof.state)
        assertFalse(proof.isProofVerified)
        assertEquals("", proof.signedTokenUrl)
    }

    @Test
    fun `blank community affiliation produces unattested state`() {
        val proof = CommunityBadgeVerifier.evaluateAndVerify(
            memberId = "IDM-NOCOM-01",
            fullName = "No Community",
            communityAffiliation = "   ",
            verificationStatus = "VERIFIED",
            isVerified = true,
            isAccountSuspended = false
        )

        assertEquals(CommunityBadgeState.UNATTESTED_NO_COMMUNITY, proof.state)
        assertFalse(proof.isProofVerified)
    }

    @Test
    fun `community mismatch or expired token fails cryptographic proof verification`() {
        val now = 1_760_000_000L
        val proof = CommunityBadgeVerifier.evaluateAndVerify(
            memberId = "IDM-BADGE-02",
            fullName = "Nadia Haddad",
            communityAffiliation = "Paris Community",
            verificationStatus = "VERIFIED",
            isVerified = true,
            isAccountSuspended = false,
            nowSeconds = now
        )
        assertEquals(CommunityBadgeState.VERIFIED_PROOF, proof.state)

        // Community mismatch must fail closed.
        val mismatch = CommunityBadgeVerifier.verifyExistingToken(
            rawToken = proof.signedTokenUrl,
            expectedMemberId = "IDM-BADGE-02",
            expectedCommunity = "Different Community",
            nowSeconds = now + 30L
        )
        assertEquals(CommunityBadgeState.PROOF_FAILED, mismatch.state)
        assertFalse(mismatch.isProofVerified)

        // Expired proof (>24h) must fail closed.
        val expired = CommunityBadgeVerifier.verifyExistingToken(
            rawToken = proof.signedTokenUrl,
            expectedMemberId = "IDM-BADGE-02",
            expectedCommunity = "Paris Community",
            nowSeconds = now + (25L * 3600L)
        )
        assertEquals(CommunityBadgeState.PROOF_FAILED, expired.state)
        assertEquals(OfflineVerificationVerdict.EXPIRED, expired.verdict)

        // Tampered token must fail closed.
        val tampered = proof.signedTokenUrl.dropLast(4) + "AAAA"
        val invalid = CommunityBadgeVerifier.verifyExistingToken(
            rawToken = tampered,
            expectedMemberId = "IDM-BADGE-02",
            expectedCommunity = "Paris Community",
            nowSeconds = now + 10L
        )
        assertEquals(CommunityBadgeState.PROOF_FAILED, invalid.state)
    }

    @Test
    fun `badge card displays verified proof pill and opens inspector dialog`() {
        val proof = CommunityBadgeProof(
            state = CommunityBadgeState.VERIFIED_PROOF,
            communityName = "IDMuslim Global",
            memberId = "IDM-UI-42",
            keyFingerprintSha256 = "AB12:CD34:EF56:7890",
            nonce = "0123456789abcdef",
            issuedAtSeconds = 1_760_000_000L,
            expiresAtSeconds = 1_760_086_400L,
            signaturePreview = "MEUCIQDf123456…aBcDeF12",
            signedTokenUrl = "https://verify.idmuslim.org/portal?t=signed",
            detailFr = "Preuve vérifiée",
            detailEn = "Verified via ECDSA P-256"
        )
        var clicked = false
        var reverified = false

        composeTestRule.setContent {
            IDMuslimTheme {
                VerifiedCommunityBadgeCard(
                    proof = proof,
                    isVerifying = false,
                    isFrench = false,
                    onClick = { clicked = true },
                    onReverify = { reverified = true }
                )
            }
        }

        composeTestRule.onNodeWithTag("community_badge_card").assertExists()
        composeTestRule.onNodeWithTag("community_badge_status_pill", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithText("ECDSA P-256 Proof Verified", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag("community_badge_fingerprint", useUnmergedTree = true).assertExists()

        composeTestRule.onNodeWithTag("community_badge_quick_reverify_button").performClick()
        assertTrue(reverified)

        composeTestRule.onNodeWithTag("community_badge_card").performClick()
        assertTrue(clicked)
    }

    @Test
    fun `proof dialog displays honest failed state without copy button`() {
        val failedProof = CommunityBadgeProof(
            state = CommunityBadgeState.PROOF_FAILED,
            communityName = "IDMuslim Global",
            memberId = "IDM-FAIL-01",
            detailFr = "Signature invalide",
            detailEn = "Invalid ECDSA P-256 signature"
        )
        composeTestRule.setContent {
            IDMuslimTheme {
                CommunityBadgeProofDialog(
                    proof = failedProof,
                    isVerifying = false,
                    isFrench = false,
                    onReverify = {},
                    onDismiss = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("community_badge_proof_dialog").assertExists()
        composeTestRule.onNodeWithText("Cryptographic Proof Failed").assertExists()
        composeTestRule.onNodeWithTag("community_badge_copy_proof_button").assertDoesNotExist()
    }
}
