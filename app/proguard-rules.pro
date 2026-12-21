# Production R8 / ProGuard rules for IDMuslim

-keepattributes Signature,*Annotation*,EnclosingMethod,InnerClasses,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Explicit @Keep annotations
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep <fields>;
    @androidx.annotation.Keep <methods>;
}

# Firebase Firestore / Auth / Messaging data models
-keepclassmembers class * {
    @com.google.firebase.firestore.PropertyName <fields>;
    @com.google.firebase.firestore.PropertyName <methods>;
}
-keep class com.example.data.** { *; }

# Room & SQLCipher
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class net.sqlcipher.** { *; }
-keep class net.sqlcipher.database.** { *; }
-dontwarn net.sqlcipher.**

# Moshi / Retrofit / OkHttp
-keepclassmembers class * {
    @com.squareup.moshi.Json <fields>;
    @com.squareup.moshi.FromJson <methods>;
    @com.squareup.moshi.ToJson <methods>;
}
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-dontwarn okhttp3.**
-dontwarn retrofit2.**

# WebView JS Bridge (PayPal Hosted Buttons)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Stripe Android SDK
-keep class com.stripe.android.** { *; }
-dontwarn com.stripe.android.**

# PDFBox & ZXing
-keep class com.tom_roush.pdfbox.** { *; }
-dontwarn com.tom_roush.pdfbox.**
-keep class com.google.zxing.** { *; }
-dontwarn com.google.zxing.**

# Firebase
-dontwarn com.google.firebase.**
-dontwarn com.google.android.gms.**
