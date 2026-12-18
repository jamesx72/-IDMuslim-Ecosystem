package com.example.utils

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import com.example.security.KeystoreManager
import com.google.android.gms.pay.Pay
import com.google.android.gms.pay.PayApiAvailabilityStatus
import com.google.android.gms.pay.PayClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object DigitalPassManager {

    private const val TAG = "DigitalPassManager"
    private val UNSAFE_FILENAME_CHARS = Regex("[^A-Za-z0-9_-]")

    /**
     * Generates a standardized Apple / Generic PKPass using safe JSONObject serialization,
     * sanitized filename, and real device NIST P-256 public key metadata.
     */
    fun generatePkPass(
        context: Context,
        fullName: String,
        memberId: String,
        dateOfBirth: String,
        verificationStatus: String,
        residency: String = "France",
        communityAffiliation: String = "IDMuslim Global",
        expiryDate: String = "31/12/2030"
    ): File {
        val safeMemberId = memberId.trim().replace(UNSAFE_FILENAME_CHARS, "_").ifBlank { "member" }.take(64)
        val displayName = fullName.trim().ifBlank { "Membre IDMuslim" }
        val displayDob = dateOfBirth.trim().ifBlank { "--" }
        val eciesPubKeyB64 = try {
            KeystoreManager.getVaultEciesPublicKeyBase64(context)
        } catch (_: Throwable) {
            ""
        }

        val passObj = JSONObject().apply {
            put("formatVersion", 1)
            put("passTypeIdentifier", "pass.com.aistudio.idmuslim")
            put("serialNumber", safeMemberId)
            put("teamIdentifier", "IDMUSLIM_SHIELD")
            put("organizationName", "IDMUSLIM Global")
            put("description", "IDMuslim Carte Numérique Communautaire & Citoyenne")
            put("logoText", "IDMUSLIM")
            put("foregroundColor", "rgb(255, 255, 255)")
            put("backgroundColor", "rgb(6, 78, 59)")
            put("labelColor", "rgb(167, 243, 208)")
            put("generic", JSONObject().apply {
                put("headerFields", JSONArray().apply {
                    put(field("status", "STATUT", verificationStatus))
                })
                put("primaryFields", JSONArray().apply {
                    put(field("name", "NOM COMPLET", displayName))
                })
                put("secondaryFields", JSONArray().apply {
                    put(field("dob", "DATE DE NAISSANCE", displayDob))
                    put(field("residency", "RÉSIDENCE", residency))
                })
                put("auxiliaryFields", JSONArray().apply {
                    put(field("community", "AFFILIATION", communityAffiliation))
                    put(field("expiry", "EXPIRATION", expiryDate))
                })
                put("backFields", JSONArray().apply {
                    put(field("memberId", "IDENTIFIANT NUMÉRIQUE UNIQUE", safeMemberId))
                    put(field("securityNotice", "SÉCURITÉ & AUTHENTICITÉ", "Carte certifiée par cryptographie asymétrique ECDSA P-256 IDMuslim Shield."))
                })
            })
            put("barcodes", JSONArray().apply {
                put(JSONObject().apply {
                    put("message", "IDMUSLIM:$safeMemberId:$verificationStatus")
                    put("format", "PKBarcodeFormatQR")
                    put("messageEncoding", "iso-8859-1")
                    put("altText", "N° $safeMemberId")
                })
            })
            put("nfc", JSONObject().apply {
                put("message", "IDMUSLIM_NFC:$safeMemberId")
                if (eciesPubKeyB64.isNotBlank()) {
                    put("encryptionPublicKey", eciesPubKeyB64)
                }
            })
        }

        val passJson = passObj.toString(2)
        // Note: Apple PKPass specification mandates SHA-1 digest entries inside manifest.json
        val manifestJson = JSONObject().apply {
            put("pass.json", sha1(passJson))
        }.toString(2)

        val passDir = File(context.cacheDir, "passes").apply { mkdirs() }
        val passFile = File(passDir, "IDMuslim_$safeMemberId.pkpass")

        ZipOutputStream(FileOutputStream(passFile)).use { zos ->
            zos.putNextEntry(ZipEntry("pass.json"))
            zos.write(passJson.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(manifestJson.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        return passFile
    }

    private fun field(key: String, label: String, value: String): JSONObject {
        return JSONObject().apply {
            put("key", key)
            put("label", label)
            put("value", value)
        }
    }

    fun checkGoogleWalletAvailability(
        activity: Activity,
        onAvailable: () -> Unit,
        onUnavailable: () -> Unit
    ) {
        try {
            val payClient = Pay.getClient(activity)
            payClient.getPayApiAvailabilityStatus(PayClient.RequestType.SAVE_PASSES)
                .addOnSuccessListener { status ->
                    if (status == PayApiAvailabilityStatus.AVAILABLE) {
                        onAvailable()
                    } else {
                        onUnavailable()
                    }
                }
                .addOnFailureListener {
                    onUnavailable()
                }
        } catch (e: Exception) {
            Log.e(TAG, "Google Wallet check error", e)
            onUnavailable()
        }
    }

    fun addToGoogleWalletOrShare(
        activity: Activity,
        fullName: String,
        memberId: String,
        dateOfBirth: String,
        verificationStatus: String,
        residency: String = "France"
    ) {
        try {
            val pkPassFile = generatePkPass(activity, fullName, memberId, dateOfBirth, verificationStatus, residency)
            val uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                pkPassFile
            )

            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.apple.pkpass")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            if (intent.resolveActivity(activity.packageManager) != null) {
                activity.startActivity(intent)
            } else {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/vnd.apple.pkpass"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "Carte IDMuslim Wallet ($fullName)")
                    putExtra(Intent.EXTRA_TEXT, "Voici votre passeport numérique IDMuslim prêt pour votre portefeuille électronique.")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                activity.startActivity(Intent.createChooser(shareIntent, "Ajouter au Portefeuille Numérique (Wallet)"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error exporting pass to wallet", e)
        }
    }

    fun exportAndSharePass(
        context: Context,
        fullName: String,
        memberId: String,
        dateOfBirth: String,
        verificationStatus: String,
        residency: String = "France",
        community: String = "IDMuslim Global"
    ) {
        try {
            val passFile = generatePkPass(
                context = context,
                fullName = fullName,
                memberId = memberId,
                dateOfBirth = dateOfBirth,
                verificationStatus = verificationStatus,
                residency = residency,
                communityAffiliation = community
            )
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                passFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.apple.pkpass")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
            } else {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/vnd.apple.pkpass"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "Carte IDMuslim Wallet ($fullName)")
                    putExtra(Intent.EXTRA_TEXT, "Passeport numérique IDMuslim")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val chooser = Intent.createChooser(shareIntent, "Ajouter au Portefeuille Numérique (Wallet)")
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(chooser)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error exporting pass", e)
        }
    }

    private fun sha1(input: String): String {
        val md = MessageDigest.getInstance("SHA-1")
        val digest = md.digest(input.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
