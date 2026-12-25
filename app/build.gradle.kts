import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

// -PwebviewDebug=true: a test build (WebView inspection, sync test codes, a post box on the PC).
val webviewDebug = (project.findProperty("webviewDebug") as String?) == "true"

/**
 * The commit this build was made from (Settings → App, Diagnostics, crash reports): GitHub's
 * GITHUB_SHA on CI, else `git rev-parse` on the PC; AI Studio has no git, so "unknown" there.
 * 12 hex characters; anything else (no git, not a repository) also gives "unknown".
 */
val gitCommit: String = run {
  val hex = Regex("[0-9a-f]{7,40}")
  val fromCi = providers.environmentVariable("GITHUB_SHA").orNull?.trim()?.lowercase()
  val fromGit = if (fromCi != null && hex.matches(fromCi)) null else runCatching {
    providers.exec {
      commandLine("git", "rev-parse", "--short=12", "HEAD")
      workingDir = rootDir
      isIgnoreExitValue = true
    }.standardOutput.asText.get().trim().lowercase()
  }.getOrNull()
  listOfNotNull(fromCi, fromGit).firstOrNull { hex.matches(it) }?.take(12) ?: "unknown"
}

/** The network security config: Android's defaults, or plain http to the PC as well (test builds). */
fun syncNetworkConfig(localPostBox: Boolean) =
  if (localPostBox) "@xml/network_security_config_local" else "@xml/network_security_config"

/**
 * -PupdateBaseUrl=http://10.0.2.2:8766: a stand-in for GitHub's releases while testing the in-app
 * update (update/UpdateRule.kt reads <base>/stable/version.json, <base>/nightly/StreamShield.apk
 * ...). Only test builds get it (debug, or made with -PwebviewDebug=true; the app checks the same
 * again); every other build gets "" and reads GitHub.
 */
fun updateBaseUrlField(testBuild: Boolean): String {
  val url = if (testBuild) ((project.findProperty("updateBaseUrl") as String?) ?: "").trim() else ""
  return "\"" + url.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}

/**
 * -PlistenBrainzBaseUrl=http://10.0.2.2:8767: a stand-in for api.listenbrainz.org while testing
 * scrobbling (scrobble/ListenBrainzClient.kt reads <base>/1/validate-token and
 * <base>/1/submit-listens). As updateBaseUrl: test builds only (debug, or made with
 * -PwebviewDebug=true; the app checks the same again); every other build gets "" and talks to
 * ListenBrainz itself.
 */
fun listenBrainzBaseUrlField(testBuild: Boolean): String {
  val url = if (testBuild) ((project.findProperty("listenBrainzBaseUrl") as String?) ?: "").trim() else ""
  return "\"" + url.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.streamshield.vytkzp"
    minSdk = 24
    targetSdk = 36
    // CI passes -PversionCode (the run number, so each build installs over the last) and
    // -PversionName (the release tag); local builds keep 1 / "1.0".
    versionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 1
    versionName = (project.findProperty("versionName") as String?) ?: "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    // chrome://inspect on the YouTube pages in builds that are not debuggable (the fast build):
    // off unless the build is run with -PwebviewDebug=true (measuring on the emulator).
    buildConfigField("boolean", "WEBVIEW_DEBUG", webviewDebug.toString())
    // The commit (see gitCommit above), shown next to the version and in reports.
    buildConfigField("String", "GIT_COMMIT", "\"$gitCommit\"")
    // Library sync's post box (sync/server/), e.g. -PsyncUrl=https://sync.example.workers.dev.
    // Empty: the address is typed in Settings → Sync → Post box (every sync QR code carries it too).
    buildConfigField(
      "String",
      "SYNC_URL",
      "\"" + ((project.findProperty("syncUrl") as String?) ?: "").trim()
        .replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    )
    // Plain http to a post box on the PC (10.0.2.2, localhost) only in test builds: debug, or
    // any build made with -PwebviewDebug=true. SyncCodec.LOCAL_HTTP_ALLOWED matches it.
    manifestPlaceholders["networkSecurityConfig"] = syncNetworkConfig(webviewDebug)
    // The in-app update's stand-in for GitHub (see updateBaseUrlField); "" unless a test build.
    buildConfigField("String", "UPDATE_BASE_URL", updateBaseUrlField(webviewDebug))
    // ListenBrainz's stand-in (see listenBrainzBaseUrlField); "" unless a test build.
    buildConfigField("String", "LISTENBRAINZ_BASE_URL", listenBrainzBaseUrlField(webviewDebug))
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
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
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
      manifestPlaceholders["networkSecurityConfig"] = syncNetworkConfig(true)
      buildConfigField("String", "UPDATE_BASE_URL", updateBaseUrlField(true))
      buildConfigField("String", "LISTENBRAINZ_BASE_URL", listenBrainzBaseUrlField(true))
    }
    // The build for daily use: like debug (same application id and debug key, so it installs over
    // debug and GitHub builds), but not debuggable and optimized by R8, which makes the app's own
    // screens faster (Compose is slow in debuggable builds). Keep rules: proguard-rules.pro.
    // Build with ./gradlew assembleFast; the APK is in app/build/outputs/apk/fast/.
    create("fast") {
      initWith(getByName("debug"))
      isDebuggable = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("debugConfig")
      // Not debug's (initWith copied it): the phone's build keeps Android's network defaults.
      manifestPlaceholders["networkSecurityConfig"] = syncNetworkConfig(webviewDebug)
      // Nor debug's stand-in for GitHub: the phone's build reads GitHub's releases.
      buildConfigField("String", "UPDATE_BASE_URL", updateBaseUrlField(webviewDebug))
      // Nor its stand-in for ListenBrainz.
      buildConfigField("String", "LISTENBRAINZ_BASE_URL", listenBrainzBaseUrlField(webviewDebug))
    }
  }
  compileOptions {
    // Java 17, as NewPipe uses: NewPipe Extractor contains Java records, which D8 has to
    // desugar for older Android versions.
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    // NewPipe Extractor uses java.time / java.nio APIs that need desugaring below Android 13.
    isCoreLibraryDesugaringEnabled = true
  }
  packaging {
    resources {
      // Duplicate files from jsoup / other libraries.
      excludes += setOf("META-INF/README.md", "META-INF/CHANGES", "META-INF/COPYRIGHT")
    }
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  // implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  // implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.media)
  // implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.webkit)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.androidx.media3.exoplayer)
  implementation(libs.androidx.media3.ui)
  implementation(libs.newpipe.extractor)
  coreLibraryDesugaring(libs.desugar.jdk.libs.nio)
  implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // Uncomment to use Firestore:
  // implementation(libs.firebase.firestore)

  // Uncomment ALL FOUR of the following dependencies together to use Firebase Auth and Google
  // Sign-In via Credential Manager:
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // Library sync (sync/): QR codes are drawn with zxing and scanned with zxing-android-embedded's
  // camera screen (open source, Apache 2.0; SyncScanActivity). The camera permission is asked only
  // when a scan starts.
  implementation(libs.zxing.core)
  implementation(libs.zxing.android.embedded)
  // Google's code scanner, replaced in December 2026 (the owner's choice: open source). It was closed
  // source, brought Google's datatransport telemetry and ML Kit, and failed in the fast build until
  // R8 was told to keep ML Kit's parts.
  // implementation(libs.play.services.code.scanner)
  // constraints {
  //   // Play services bring androidx.fragment 1.0.0, which lint refuses next to the activity
  //   // result APIs (InvalidFragmentVersionForActivityResult, fatal in the fast build).
  //   implementation(libs.androidx.fragment) { because("play-services-base depends on fragment 1.0.0") }
  // }
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  // Compose UI tests under Robolectric (unit tests run for debug only; the activity they draw in
  // comes from the debug-only ui-test-manifest below).
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  // testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  // The sync worker's schedule (WorkManagerTestInitHelper, TestListenableWorkerBuilder).
  testImplementation(libs.androidx.work.testing)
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
