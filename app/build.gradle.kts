import java.security.KeyStore

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.idmuslim.jkmxz"
    minSdk = 24
    targetSdk = 36
    versionCode = 2
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    manifestPlaceholders["ADMOB_APP_ID"] = System.getenv("ADMOB_APP_ID")?.trim().takeUnless { it.isNullOrEmpty() }
      ?: "YOUR_ADMOB_APP_ID"
  }

  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH")?.trim().orEmpty()
      if (keystorePath.isNotEmpty()) {
        storeFile = file(keystorePath)
      }
      storePassword = System.getenv("STORE_PASSWORD")?.trim()?.takeIf { it.isNotEmpty() }
      keyAlias = System.getenv("KEY_ALIAS")?.trim()?.takeIf { it.isNotEmpty() }
      keyPassword = System.getenv("KEY_PASSWORD")?.trim()?.takeIf { it.isNotEmpty() }
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  lint {
    abortOnError = true
    checkReleaseBuilds = true
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(libs.pdfbox.android)
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
  implementation(libs.firebase.auth)
  implementation(libs.firebase.firestore)
  implementation(libs.firebase.storage)
  implementation(libs.firebase.messaging)
  implementation(libs.firebase.functions)
  implementation(libs.firebase.appcheck.playintegrity)
  debugImplementation(libs.firebase.appcheck.debug)
  implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.camera.camera2)
  implementation(libs.androidx.camera.core)
  implementation(libs.androidx.camera.lifecycle)
  implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.coil.compose)
  implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  implementation(libs.play.services.location)
  // implementation(libs.play.services.auth)
  implementation(libs.retrofit)
  implementation(libs.androidx.biometric)
  implementation(libs.zxing.core)
  implementation(libs.sqlcipher)
  implementation(libs.androidx.sqlite.ktx)
  implementation(libs.vico.compose)
  implementation(libs.vico.compose.m3)
  implementation(libs.osmdroid.android)
  implementation(libs.play.services.mlkit.text.recognition)
  implementation(libs.play.services.pay)
  implementation(libs.stripe.android)
  implementation(libs.androidx.browser)
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play.services)
  implementation(libs.googleid)
  implementation(libs.adhan)
  implementation(libs.firebase.config)
  implementation(libs.play.services.ads)
  implementation(libs.unity.ads)
  implementation(libs.user.messaging.platform)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}

// Guard release bundling/packaging against AGP 9.1.1 NullPointerException when no signing config is
// provided or when key.password is omitted (PKCS12), resolve root-relative keystore paths safely,
// and preserve externally injected signing configs (init script or -P/-D android.injected.signing.*).
// Leaves signingConfigs and buildTypes untouched.
gradle.taskGraph.whenReady {
  val releaseArtifactTasks = setOf(
    "assembleRelease",
    "bundleRelease",
    "packageRelease",
    "packageReleaseBundle",
    "signReleaseBundle",
    "validateSigningRelease",
    "publishRelease"
  )
  val requiresReleaseSigning = allTasks.any { task ->
    task.project == project && (
      task.name in releaseArtifactTasks ||
        task.name == "packageReleaseApk" ||
        task.name.startsWith("signRelease")
      )
  }

  if (requiresReleaseSigning) {
    fun readGradleOrSysProp(name: String): String {
      return (providers.gradleProperty(name).orNull ?: System.getProperty(name)).orEmpty()
    }

    fun resolveKeystoreFile(rawPath: String): java.io.File {
      val moduleFile = file(rawPath)
      if (moduleFile.isFile) return moduleFile
      val rootFile = rootProject.file(rawPath)
      return if (rootFile.isFile) rootFile else moduleFile
    }

    fun isCompleteSigningData(data: com.android.build.gradle.internal.signing.SigningConfigData?): Boolean {
      if (data == null) return false
      val store = data.storeFile ?: return false
      return store.isFile &&
        !data.storePassword.isNullOrBlank() &&
        !data.keyAlias.isNullOrBlank() &&
        !data.keyPassword.isNullOrBlank()
    }

    fun hasTaskCompleteSigning(): Boolean {
      val fromBundle = allTasks
        .filterIsInstance<com.android.build.gradle.internal.tasks.FinalizeBundleTask>()
        .filter { it.project == project && it.name == "signReleaseBundle" }
        .any { task ->
          runCatching {
            isCompleteSigningData(task.signingConfigData?.signingConfigData?.orNull)
          }.getOrDefault(false)
        }
      if (fromBundle) return true
      return allTasks
        .filterIsInstance<com.android.build.gradle.internal.tasks.ValidateSigningTask>()
        .filter { it.project == project && it.name == "validateSigningRelease" }
        .any { task ->
          runCatching {
            isCompleteSigningData(task.signingConfigData.orNull)
          }.getOrDefault(false)
        }
    }

    fun buildPatchedData(
      taskName: String,
      currentData: com.android.build.gradle.internal.signing.SigningConfigData?,
      rawPathOverride: String?,
      overrideStorePassword: String?,
      overrideKeyAlias: String?,
      overrideKeyPassword: String?,
      overrideStoreType: String?
    ): com.android.build.gradle.internal.signing.SigningConfigData? {
      val currentFile = currentData?.storeFile
      val resolvedOverride = rawPathOverride?.takeIf { it.isNotEmpty() }?.let { resolveKeystoreFile(it) }
      val resolvedCurrent = currentFile?.let { f ->
        if (!f.isAbsolute || !f.isFile) resolveKeystoreFile(f.path) else f
      }
      val fixedFile = when {
        resolvedOverride?.isFile == true -> resolvedOverride
        resolvedCurrent?.isFile == true -> resolvedCurrent
        else -> return null
      }

      val effectiveStorePwd = currentData?.storePassword?.takeIf { it.isNotBlank() }
        ?: overrideStorePassword?.takeIf { it.isNotBlank() }
      val effectiveKeyAlias = currentData?.keyAlias?.takeIf { it.isNotBlank() }
        ?: overrideKeyAlias?.takeIf { it.isNotBlank() }
      val rawKeyPwd = currentData?.keyPassword?.takeIf { it.isNotBlank() }
        ?: overrideKeyPassword?.takeIf { it.isNotBlank() }
      val needsKeyPwdFallback = rawKeyPwd.isNullOrBlank() && !effectiveStorePwd.isNullOrBlank()
      val effectiveKeyPwd = if (needsKeyPwdFallback) effectiveStorePwd else rawKeyPwd
      val effectiveStoreType = currentData?.storeType?.takeIf { it.isNotBlank() }
        ?: overrideStoreType?.takeIf { it.isNotBlank() }

      val pathChanged = currentFile == null ||
        !currentFile.isAbsolute ||
        !currentFile.isFile ||
        currentFile.absolutePath != fixedFile.absolutePath
      val fieldsChanged = currentData == null ||
        currentData.storePassword != effectiveStorePwd ||
        currentData.keyAlias != effectiveKeyAlias ||
        currentData.keyPassword != effectiveKeyPwd ||
        currentData.storeType != effectiveStoreType

      if (!pathChanged && !fieldsChanged) return null

      if (pathChanged) {
        logger.lifecycle(
          "Resolved keystore path '${rawPathOverride ?: currentFile?.path}' to '${fixedFile.absolutePath}' for $taskName."
        )
      }
      if (needsKeyPwdFallback) {
        logger.lifecycle("Defaulted omitted keyPassword to storePassword (PKCS12) for $taskName.")
      }

      val name = currentData?.name ?: "release"
      return com.android.build.gradle.internal.signing.SigningConfigData(
        name,
        effectiveStoreType,
        fixedFile,
        effectiveStorePwd,
        effectiveKeyAlias,
        effectiveKeyPwd
      )
    }

    fun patchSigningTasks(
      rawPathOverride: String?,
      overrideStorePassword: String?,
      overrideKeyAlias: String?,
      overrideKeyPassword: String?,
      overrideStoreType: String?
    ) {
      allTasks
        .filterIsInstance<com.android.build.gradle.internal.tasks.ValidateSigningTask>()
        .filter { it.project == project && it.name == "validateSigningRelease" }
        .forEach { task ->
          runCatching {
            val currentData = task.signingConfigData.orNull
            val fixedData = buildPatchedData(
              task.name,
              currentData,
              rawPathOverride,
              overrideStorePassword,
              overrideKeyAlias,
              overrideKeyPassword,
              overrideStoreType
            ) ?: return@runCatching
            task.signingConfigData.set(fixedData)
          }.onFailure { e ->
            logger.warn("Unable to patch signing config on ${task.name}: ${e.javaClass.simpleName}")
          }
        }
      allTasks
        .filterIsInstance<com.android.build.gradle.internal.tasks.FinalizeBundleTask>()
        .filter { it.project == project && it.name == "signReleaseBundle" }
        .forEach { task ->
          runCatching {
            val provider = task.signingConfigData
            val currentData = provider?.signingConfigData?.orNull
            val fixedData = buildPatchedData(
              task.name,
              currentData,
              rawPathOverride,
              overrideStorePassword,
              overrideKeyAlias,
              overrideKeyPassword,
              overrideStoreType
            ) ?: return@runCatching
            val validationDir = provider?.signingConfigValidationResultDir
              ?: layout.buildDirectory.dir("intermediates/validate_signing_config/release")
            val fixedProvider = com.android.build.gradle.internal.signing.SigningConfigDataProvider(
              providers.provider { fixedData },
              files(fixedData.storeFile!!),
              validationDir
            )
            val field = com.android.build.gradle.internal.tasks.FinalizeBundleTask::class.java
              .getDeclaredField("signingConfigData")
            field.isAccessible = true
            field.set(task, fixedProvider)
          }.onFailure { e ->
            logger.warn("Unable to patch signing config on ${task.name}: ${e.javaClass.simpleName}")
          }
        }
      allTasks
        .filterIsInstance<com.android.build.gradle.tasks.PackageAndroidArtifact>()
        .filter { it.project == project && it.name == "packageRelease" }
        .forEach { task ->
          runCatching {
            val field = com.android.build.gradle.tasks.PackageAndroidArtifact::class.java
              .getDeclaredField("signingConfigData")
            field.isAccessible = true
            val provider = field.get(task) as? com.android.build.gradle.internal.signing.SigningConfigDataProvider
            val currentData = provider?.signingConfigData?.orNull
            val fixedData = buildPatchedData(
              task.name,
              currentData,
              rawPathOverride,
              overrideStorePassword,
              overrideKeyAlias,
              overrideKeyPassword,
              overrideStoreType
            ) ?: return@runCatching
            val validationDir = provider?.signingConfigValidationResultDir
              ?: layout.buildDirectory.dir("intermediates/validate_signing_config/release")
            val fixedProvider = com.android.build.gradle.internal.signing.SigningConfigDataProvider(
              providers.provider { fixedData },
              files(fixedData.storeFile!!),
              validationDir
            )
            field.set(task, fixedProvider)
          }.onFailure { e ->
            logger.warn("Unable to patch signing config on ${task.name}: ${e.javaClass.simpleName}")
          }
        }
    }

    val keystorePath = System.getenv("KEYSTORE_PATH")?.trim().orEmpty()
    val storePassword = System.getenv("STORE_PASSWORD").orEmpty()
    val keyPassword = System.getenv("KEY_PASSWORD").orEmpty()
    val keyAlias = System.getenv("KEY_ALIAS")?.trim().orEmpty()

    val injectedStorePath = readGradleOrSysProp("android.injected.signing.store.file").trim()
    val injectedStorePassword = readGradleOrSysProp("android.injected.signing.store.password")
    val injectedKeyAlias = readGradleOrSysProp("android.injected.signing.key.alias").trim()
    val injectedKeyPassword = readGradleOrSysProp("android.injected.signing.key.password")
    val injectedStoreType = readGradleOrSysProp("android.injected.signing.store.type").trim()

    val hasInjectedSigning = listOf(
      injectedStorePath,
      injectedStorePassword,
      injectedKeyAlias,
      injectedKeyPassword
    ).any { it.isNotBlank() }

    val hasAnyManualSigningEnv = listOf(keystorePath, storePassword, keyPassword, keyAlias)
      .any { it.isNotBlank() }

    fun resolveSingleKeyAlias(rawPath: String, password: String): String {
      if (rawPath.isBlank() || password.isBlank()) return ""
      val ksFile = resolveKeystoreFile(rawPath)
      if (!ksFile.isFile) return ""
      return runCatching {
        val ks = KeyStore.getInstance(ksFile, password.toCharArray())
        val keyAliases = ks.aliases().toList().filter { alias -> ks.isKeyEntry(alias) }
        if (keyAliases.size == 1) {
          logger.lifecycle("Auto-resolved sole key alias from configured release keystore.")
          keyAliases.first()
        } else {
          ""
        }
      }.getOrDefault("")
    }

    val effectiveManualKeyAlias = keyAlias.ifBlank {
      resolveSingleKeyAlias(keystorePath, storePassword)
    }

    val effectiveInjectedPath = injectedStorePath.ifBlank { keystorePath }
    val effectiveInjectedPwd = injectedStorePassword.ifBlank { storePassword }
    val effectiveInjectedAlias = injectedKeyAlias.ifBlank {
      resolveSingleKeyAlias(effectiveInjectedPath, effectiveInjectedPwd)
    }.ifBlank { effectiveManualKeyAlias }

    // 1. Patch relative keystore paths, missing injected fields, omitted PKCS12 keyPassword,
    // or a blank KEY_ALIAS when the provided keystore contains exactly one key entry.
    if (hasInjectedSigning) {
      patchSigningTasks(
        effectiveInjectedPath.takeIf { it.isNotBlank() },
        effectiveInjectedPwd,
        effectiveInjectedAlias.takeIf { it.isNotBlank() },
        injectedKeyPassword.takeIf { it.isNotBlank() } ?: keyPassword,
        injectedStoreType
      )
    } else if (hasAnyManualSigningEnv) {
      patchSigningTasks(
        keystorePath.takeIf { it.isNotBlank() },
        storePassword,
        effectiveManualKeyAlias,
        keyPassword,
        null
      )
    } else {
      patchSigningTasks(null, null, null, null, null)
    }

    // 2. If the task now has a complete signing configuration (env, -P/-D, or external init script),
    // let AGP's native validateSigningRelease and signReleaseBundle handle validation and signing.
    if (hasTaskCompleteSigning()) {
      return@whenReady
    }

    fun clearIncompleteBundleSigning(reason: String) {
      allTasks
        .filterIsInstance<com.android.build.gradle.internal.tasks.FinalizeBundleTask>()
        .filter { it.project == project && it.name == "signReleaseBundle" }
        .forEach { task ->
          runCatching {
            val currentData = task.signingConfigData?.signingConfigData?.orNull
            if (!isCompleteSigningData(currentData)) {
              logger.warn("$reason; outputting unsigned bundle in ${task.name} to avoid AGP NullPointerException.")
              val field = com.android.build.gradle.internal.tasks.FinalizeBundleTask::class.java
                .getDeclaredField("signingConfigData")
              field.isAccessible = true
              field.set(task, null)
            }
          }.onFailure { e ->
            logger.warn("Unable to clear incomplete signing config on ${task.name}: ${e.javaClass.simpleName}")
          }
        }
    }

    if (hasInjectedSigning) {
      val effectivePath = effectiveInjectedPath
      val effectivePwd = effectiveInjectedPwd
      val effectiveAlias = effectiveInjectedAlias
      val ksFile = if (effectivePath.isNotBlank()) resolveKeystoreFile(effectivePath) else file(".")
      val missing = mutableListOf<String>()
      when {
        effectivePath.isBlank() -> missing.add("android.injected.signing.store.file (not set or blank)")
        !ksFile.isFile -> missing.add("android.injected.signing.store.file (file not found: $effectivePath)")
      }
      if (effectivePwd.isBlank()) missing.add("android.injected.signing.store.password (not set or blank)")
      if (effectiveAlias.isBlank()) missing.add("android.injected.signing.key.alias (not set or blank)")
      if (missing.isNotEmpty()) {
        clearIncompleteBundleSigning("Incomplete injected signing configuration: ${missing.joinToString("; ")}")
        return@whenReady
      }
      logger.lifecycle("Proceeding with injected signing configuration ($effectivePath).")
      return@whenReady
    }

    if (!hasAnyManualSigningEnv) {
      // Avoid AGP 9.1.1 Intrinsics.checkNotNull crash in FinalizeBundleTask$BundleToolRunnable
      // when building an unsigned bundle without any signing credentials configured.
      clearIncompleteBundleSigning("No release keystore configured")
      return@whenReady
    }

    // 3. Partial manual signing env vars with no complete task signing config: warn and emit unsigned bundle
    // so publishing/bundling does not abort in 1s when credentials are provided externally or post-build.
    val ksFile = if (keystorePath.isNotEmpty()) resolveKeystoreFile(keystorePath) else file(".")
    val missing = mutableListOf<String>()
    when {
      keystorePath.isEmpty() -> missing.add("KEYSTORE_PATH (not set or blank)")
      !ksFile.isFile -> missing.add("KEYSTORE_PATH (file not found or not a regular file: $keystorePath)")
    }
    if (storePassword.isBlank()) missing.add("STORE_PASSWORD (not set or blank)")
    if (keyPassword.isBlank()) missing.add("KEY_PASSWORD (not set or blank)")
    if (effectiveManualKeyAlias.isBlank()) missing.add("KEY_ALIAS (not set or blank)")

    if (missing.isNotEmpty()) {
      clearIncompleteBundleSigning("Missing or incomplete signing configuration: ${missing.joinToString("; ")}")
    }
  }
}

