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
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
// provided, resolve root-relative keystore paths safely, and preserve any externally injected signing
// config (init script or -P/-D android.injected.signing.*). Leaves signingConfigs and buildTypes untouched.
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
        !data.storePassword.isNullOrEmpty() &&
        !data.keyAlias.isNullOrEmpty() &&
        !data.keyPassword.isNullOrEmpty()
    }

    fun hasTaskCompleteSigning(): Boolean {
      val fromBundle = allTasks
        .filterIsInstance<com.android.build.gradle.internal.tasks.FinalizeBundleTask>()
        .filter { it.project == project && it.name == "signReleaseBundle" }
        .any { isCompleteSigningData(it.signingConfigData?.signingConfigData?.orNull) }
      if (fromBundle) return true
      return allTasks
        .filterIsInstance<com.android.build.gradle.internal.tasks.ValidateSigningTask>()
        .filter { it.project == project && it.name == "validateSigningRelease" }
        .any { isCompleteSigningData(it.signingConfigData.orNull) }
    }

    fun patchRelativeBundleKeystore(rawPath: String) {
      val resolved = resolveKeystoreFile(rawPath)
      if (!resolved.isFile) return
      allTasks
        .filterIsInstance<com.android.build.gradle.internal.tasks.ValidateSigningTask>()
        .filter { it.project == project && it.name == "validateSigningRelease" }
        .forEach { task ->
          runCatching {
            val currentData = task.signingConfigData.orNull ?: return@runCatching
            val currentFile = currentData.storeFile ?: return@runCatching
            if (!currentFile.isAbsolute || !currentFile.isFile) {
              val fixedData = currentData.copy(
                currentData.name,
                currentData.storeType,
                resolved,
                currentData.storePassword,
                currentData.keyAlias,
                currentData.keyPassword
              )
              task.signingConfigData.set(fixedData)
              logger.lifecycle(
                "Resolved relative keystore path '$rawPath' to '${resolved.absolutePath}' for ${task.name}."
              )
            }
          }.onFailure { e ->
            logger.warn("Unable to patch relative keystore path on ${task.name}: ${e.javaClass.simpleName}")
          }
        }
      allTasks
        .filterIsInstance<com.android.build.gradle.internal.tasks.FinalizeBundleTask>()
        .filter { it.project == project && it.name == "signReleaseBundle" }
        .forEach { task ->
          runCatching {
            val provider = task.signingConfigData ?: return@runCatching
            val currentData = provider.signingConfigData.orNull ?: return@runCatching
            val currentFile = currentData.storeFile ?: return@runCatching
            if (!currentFile.isAbsolute || !currentFile.isFile) {
              val fixedData = currentData.copy(
                currentData.name,
                currentData.storeType,
                resolved,
                currentData.storePassword,
                currentData.keyAlias,
                currentData.keyPassword
              )
              val fixedProvider = com.android.build.gradle.internal.signing.SigningConfigDataProvider(
                providers.provider { fixedData },
                files(resolved),
                provider.signingConfigValidationResultDir
              )
              val field = com.android.build.gradle.internal.tasks.FinalizeBundleTask::class.java
                .getDeclaredField("signingConfigData")
              field.isAccessible = true
              field.set(task, fixedProvider)
              logger.lifecycle(
                "Resolved relative keystore path '$rawPath' to '${resolved.absolutePath}' for ${task.name}."
              )
            }
          }.onFailure { e ->
            logger.warn("Unable to patch relative keystore path on ${task.name}: ${e.javaClass.simpleName}")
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
              ?: return@runCatching
            val currentData = provider.signingConfigData.orNull ?: return@runCatching
            val currentFile = currentData.storeFile ?: return@runCatching
            if (!currentFile.isAbsolute || !currentFile.isFile) {
              val fixedData = currentData.copy(
                currentData.name,
                currentData.storeType,
                resolved,
                currentData.storePassword,
                currentData.keyAlias,
                currentData.keyPassword
              )
              val fixedProvider = com.android.build.gradle.internal.signing.SigningConfigDataProvider(
                providers.provider { fixedData },
                files(resolved),
                provider.signingConfigValidationResultDir
              )
              field.set(task, fixedProvider)
              logger.lifecycle(
                "Resolved relative keystore path '$rawPath' to '${resolved.absolutePath}' for ${task.name}."
              )
            }
          }.onFailure { e ->
            logger.warn("Unable to patch relative keystore path on ${task.name}: ${e.javaClass.simpleName}")
          }
        }
    }

    val keystorePath = System.getenv("KEYSTORE_PATH")?.trim().orEmpty()
    val storePassword = System.getenv("STORE_PASSWORD").orEmpty()
    val keyPassword = System.getenv("KEY_PASSWORD").orEmpty()
    val keyAlias = System.getenv("KEY_ALIAS")?.trim().orEmpty()

    val injectedStorePath = (
      providers.gradleProperty("android.injected.signing.store.file").orNull
        ?: System.getProperty("android.injected.signing.store.file")
      )?.trim().orEmpty()

    // 1. If a keystore path was supplied (via injected Gradle property or env var), resolve relative paths.
    if (injectedStorePath.isNotEmpty()) {
      patchRelativeBundleKeystore(injectedStorePath)
    } else if (keystorePath.isNotEmpty()) {
      patchRelativeBundleKeystore(keystorePath)
    }

    // 2. If the task already has a complete signing configuration (env, -P/-D, or external init script),
    // let AGP's native validateSigningRelease and signReleaseBundle handle validation and signing.
    if (hasTaskCompleteSigning()) {
      return@whenReady
    }

    val hasInjectedSigning = injectedStorePath.isNotEmpty()
    val hasAnyManualSigningEnv = listOf(keystorePath, storePassword, keyPassword, keyAlias)
      .any { it.isNotEmpty() }

    if (hasInjectedSigning) {
      logger.lifecycle(
        "Proceeding with injected signing configuration ($injectedStorePath)."
      )
      return@whenReady
    }

    if (!hasAnyManualSigningEnv) {
      // Avoid AGP 9.1.1 Intrinsics.checkNotNull crash in FinalizeBundleTask$BundleToolRunnable
      // when building an unsigned bundle without any signing credentials configured.
      allTasks
        .filterIsInstance<com.android.build.gradle.internal.tasks.FinalizeBundleTask>()
        .filter { it.project == project && it.name == "signReleaseBundle" }
        .forEach { task ->
          runCatching {
            val currentData = task.signingConfigData?.signingConfigData?.orNull
            if (!isCompleteSigningData(currentData)) {
              logger.lifecycle(
                "No release keystore configured; outputting unsigned bundle in ${task.name} to avoid AGP NullPointerException."
              )
              val field = com.android.build.gradle.internal.tasks.FinalizeBundleTask::class.java
                .getDeclaredField("signingConfigData")
              field.isAccessible = true
              field.set(task, null)
            }
          }.onFailure { e ->
            logger.warn("Unable to clear incomplete signing config on ${task.name}: ${e.javaClass.simpleName}")
          }
        }
      return@whenReady
    }

    // 3. Partial manual signing env vars with no complete task signing config: fail loudly with exact cause.
    val ksFile = if (keystorePath.isNotEmpty()) resolveKeystoreFile(keystorePath) else file(".")
    val missing = mutableListOf<String>()
    when {
      keystorePath.isEmpty() -> missing.add("KEYSTORE_PATH (not set or blank)")
      !ksFile.isFile -> missing.add("KEYSTORE_PATH (file not found or not a regular file: $keystorePath)")
    }
    if (storePassword.isEmpty()) missing.add("STORE_PASSWORD (not set or blank)")
    if (keyPassword.isEmpty()) missing.add("KEY_PASSWORD (not set or blank)")
    if (keyAlias.isEmpty()) missing.add("KEY_ALIAS (not set or blank)")

    if (missing.isNotEmpty()) {
      throw GradleException(
        "Release build aborted: missing or incomplete signing configuration: ${missing.joinToString("; ")}. " +
          "Set KEYSTORE_PATH, STORE_PASSWORD, KEY_PASSWORD, and KEY_ALIAS before building a release artifact."
      )
    }
  }
}

