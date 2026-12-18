package com.example.network.gemini

import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Gemini assistant client.
 *
 * Security policy:
 * - Zero Gemini API keys are read from `BuildConfig` or passed in URL query strings on device.
 * - Live requests are proxied strictly through the authenticated Firebase Cloud Function
 *   `askGemini` (`functions/index.js`), which keeps `GEMINI_API_KEY` server-side.
 * - Falls back gracefully to the built-in offline knowledge base when unauthenticated
 *   or when the backend callable is unavailable.
 */
object GeminiClient {
    private const val TAG = "GeminiClient"
    private const val CLOUD_CALL_TIMEOUT_MS = 18_000L

    suspend fun askQuestion(question: String): String = withContext(Dispatchers.IO) {
        val cleanQuestion = question.trim()
        if (cleanQuestion.isNotEmpty() && isFirebaseSignedIn()) {
            try {
                val result = withTimeoutOrNull(CLOUD_CALL_TIMEOUT_MS) {
                    FirebaseFunctions.getInstance()
                        .getHttpsCallable("askGemini")
                        .call(hashMapOf("question" to cleanQuestion.take(4000)))
                        .awaitTask()
                }
                val answer = (result?.data as? Map<*, *>)?.get("answer")?.toString()
                if (!answer.isNullOrBlank()) {
                    return@withContext answer
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Cloud Function askGemini unavailable (${e.javaClass.simpleName}); using offline knowledge base.")
            }
        }

        // Offline / Built-in Knowledge Base for standard questions
        val lower = cleanQuestion.lowercase()
        return@withContext when {
            "prière" in lower || "salat" in lower || "horaire" in lower || "fajr" in lower -> {
                "📖 **Les 5 Prières Quotidiennes (As-Salat)** :\n\n" +
                "1. **Fajr** : 2 unités (Rak'at) à l'aube.\n" +
                "2. **Dhuhr** : 4 unités au zénith du soleil.\n" +
                "3. **Asr** : 4 unités l'après-midi.\n" +
                "4. **Maghrib** : 3 unités juste après le coucher du soleil.\n" +
                "5. **Isha** : 4 unités à la nuit tombée.\n\n" +
                "💡 *Rappel :* La prière est le second pilier de l'Islam et le pilier central de la foi. Consultez l'onglet Horaires dans l'application pour vos horaires géolocalisés précis."
            }
            "ablution" in lower || "wudu" in lower || "woudou" in lower || "laver" in lower -> {
                "💧 **Les étapes des Grandes et Petites Ablutions (Al-Wudu)** :\n\n" +
                "1. Formuler l'intention sincère (An-Niyya) et dire *Bismillah*.\n" +
                "2. Laver les mains 3 fois jusqu'aux poignets.\n" +
                "3. Rincer la bouche (Madmada) 3 fois.\n" +
                "4. Rincer le nez (Istinshaq) 3 fois.\n" +
                "5. Laver l'ensemble du visage 3 fois.\n" +
                "6. Laver les bras jusqu'aux coudes 3 fois (en commençant par le droit).\n" +
                "7. Passer les mains mouillées sur la tête puis nettoyer les oreilles 1 fois.\n" +
                "8. Laver les pieds jusqu'aux chevilles 3 fois (droit puis gauche).\n\n" +
                "✨ *Invocation finale :* « Ash-hadu an la ilaha illallah wahdahu la sharika lah... »"
            }
            "zakat" in lower || "aumône" in lower || "nisab" in lower -> {
                "💰 **La Zakat Al-Maal (Aumône Légale Obligatoire)** :\n\n" +
                "• **Taux :** 2,5 % de l'épargne cumulée sur une année lunaire (Al-Hawl).\n" +
                "• **Condition (Nisab) :** Équivalent d'environ 85g d'or pur ou 595g d'argent.\n" +
                "• **Bénéficiaires :** Les pauvres, les nécessiteux, les endettés et les autres catégories mentionnées dans la sourate At-Tawba (9:60).\n\n" +
                "💡 La Zakat purifie les biens et renforce la solidarité fraternelle dans la communauté."
            }
            "ramadan" in lower || "jeûne" in lower || "sawm" in lower -> {
                "🌙 **Le Jeûne du Ramadan (As-Sawm)** :\n\n" +
                "• **Définition :** S'abstenir de manger, boire et relations intimes de l'aube (Fajr) jusqu'au coucher du soleil (Maghrib).\n" +
                "• **Piliers :** L'intention (Niyya) la veille et l'abstinence des interdits.\n" +
                "• **Mérites :** Mois de la révélation du Coran, de la Nuit du Destin (Laylat Al-Qadr) et de la miséricorde divine."
            }
            "carte" in lower || "id" in lower || "vérification" in lower || "statut" in lower -> {
                "🛡️ **Identité Numérique & Vérification IDMuslim** :\n\n" +
                "Votre carte d'identité numérique IDMuslim certifie votre appartenance communautaire et garantit la protection de vos données grâce au chiffrement AES-256 / Room chiffré.\n\n" +
                "• **Niveau 1 (Bronze) :** Compte créé avec email/authentification.\n" +
                "• **Niveau 2 (Argent) :** Document d'identité (CNI / Passeport) validé.\n" +
                "• **Niveau 3 (Émeraude / Or) :** Validation biométrique (Liveness Check) + Rattachement Mosquée partenaire."
            }
            else -> {
                "Assalamu alaykum. Merci pour votre question sur : « $cleanQuestion ».\n\n" +
                "📚 En Islam, la recherche du savoir (*Talab al-'Ilm*) est une obligation pour chaque croyant. Les fondements reposent sur les cinq piliers de l'Islam (Attestation de foi, Prière, Zakat, Jeûne du Ramadan, Pèlerinage à La Mecque) et les six piliers de la foi (Iman).\n\n" +
                "Pour les questions de jurisprudence (*Fiqh*) détaillées ou spécifiques à votre situation personnelle, nous vous invitons également à solliciter l'imam de votre mosquée locale partenaire répertoriée dans l'application."
            }
        }
    }

    private fun isFirebaseSignedIn(): Boolean = try {
        FirebaseAuth.getInstance().currentUser != null
    } catch (_: Throwable) {
        false
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result ->
            if (cont.isActive) cont.resume(result)
        }
        addOnFailureListener { exc ->
            if (cont.isActive) cont.resumeWithException(exc)
        }
        addOnCanceledListener {
            if (cont.isActive) cont.cancel()
        }
    }
}
