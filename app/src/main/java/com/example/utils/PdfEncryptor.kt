package com.example.utils

import android.content.Context
import android.util.Base64
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.Arrays

object PdfEncryptor {

    private var isInitialized = false

    fun init(context: Context) {
        if (!isInitialized) {
            PDFBoxResourceLoader.init(context.applicationContext)
            isInitialized = true
        }
    }

    /**
     * Applies AES-256 PDF password protection using PDFBox.
     * Uses a distinct random 256-bit owner password and fails closed on error
     * (never returns unencrypted PDF bytes when encryption was requested).
     */
    fun encryptPdf(context: Context, pdfBytes: ByteArray, userPassword: String): ByteArray {
        require(userPassword.isNotBlank()) { "Le mot de passe PDF ne peut pas être vide." }

        init(context)

        val ownerBytes = ByteArray(32)
        SecureRandom().nextBytes(ownerBytes)
        val ownerPassword = Base64.encodeToString(ownerBytes, Base64.NO_WRAP)
        Arrays.fill(ownerBytes, 0.toByte())

        var document: PDDocument? = null
        return try {
            document = PDDocument.load(ByteArrayInputStream(pdfBytes))
            val accessPermission = AccessPermission().apply {
                setCanExtractContent(false)
                setCanModify(false)
                setCanModifyAnnotations(false)
            }

            val spp = StandardProtectionPolicy(ownerPassword, userPassword, accessPermission).apply {
                encryptionKeyLength = 256
            }

            document.protect(spp)

            ByteArrayOutputStream().use { outStream ->
                document.save(outStream)
                outStream.toByteArray()
            }
        } catch (e: Exception) {
            throw SecurityException("Échec du chiffrement AES-256 du PDF : ${e.message}", e)
        } finally {
            try {
                document?.close()
            } catch (_: Exception) {
            }
        }
    }
}
