package com.example.data

import androidx.annotation.Keep
import com.google.firebase.firestore.IgnoreExtraProperties

@Keep
@IgnoreExtraProperties
data class FamilyMember(
    val id: String = "",
    val fullName: String = "",
    val dateOfBirth: String = "",
    val relation: String = "",
    val createdAt: Long = System.currentTimeMillis()
)
