import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// ---------------------------------------------------------------------------------------------
// Configuration: see ../bridge.example.properties. Nothing personal or secret lives in this file.
// Precedence: -Pbridge.x  >  bridge.local.properties (gitignored)  >  env BRIDGE_X  >  default.
// BRIDGE_CONFIG=/path/to/file.properties loads an extra config file kept outside the repo.
// ---------------------------------------------------------------------------------------------
val bridgeFile = Properties().apply {
    listOfNotNull(rootProject.file("bridge.local.properties"), System.getenv("BRIDGE_CONFIG")?.let { File(it) })
        .filter { it.isFile }
        .forEach { f -> f.inputStream().use { load(it) } }
}
fun cfg(name: String, default: String = ""): String =
    ((findProperty(name) as String?) ?: bridgeFile.getProperty(name)
        ?: System.getenv(name.uppercase().replace('.', '_'))) ?.trim()?.takeIf { it.isNotEmpty() } ?: default
fun str(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

val appId = cfg("bridge.applicationId", "io.github.h4ndbask3t.healthconnectbridge")
val recordPrefix = cfg("bridge.recordIdPrefix", "hcb")
require(Regex("[a-z0-9]{1,16}").matches(recordPrefix)) { "bridge.recordIdPrefix must match [a-z0-9]{1,16}" }
val linkScheme = cfg("bridge.linkScheme", "hcbridge")
val legacyScheme = cfg("bridge.legacyLinkScheme", linkScheme)          // same as main = no extra scheme
val msalHash = cfg("bridge.msal.signatureHash")
val storeFilePath = cfg("bridge.signing.storeFile")
val signingPassword = cfg("bridge.signing.password")
val hasKeystore = storeFilePath.isNotEmpty() && file(storeFilePath).isFile && signingPassword.isNotEmpty()

android {
    namespace = "io.github.h4ndbask3t.healthconnectbridge"
    compileSdk = 36

    defaultConfig {
        applicationId = appId
        minSdk = 28
        targetSdk = 35
        // Bump on EVERY release so an installed build is identifiable.
        versionCode = 7
        versionName = "7.0" + cfg("bridge.versionSuffix")

        resValue("string", "app_name", cfg("bridge.appLabel", "Health Connect Bridge"))
        manifestPlaceholders += mapOf(
            // MSAL redirect path = "/" + signature hash (raw, not URL-encoded). Unset = OneDrive sign-in disabled.
            "msalPath" to "/" + msalHash.ifEmpty { "not-configured" },
            "linkScheme" to linkScheme,
            "legacyLinkScheme" to legacyScheme,
        )
        buildConfigField("String", "MSAL_CLIENT_ID", str(cfg("bridge.msal.clientId")))
        buildConfigField("String", "MSAL_SIGNATURE_HASH", str(msalHash))
        buildConfigField("String", "DROPBOX_APP_KEY", str(cfg("bridge.dropbox.appKey")))
        buildConfigField("String", "RECORD_ID_PREFIX", str(recordPrefix))
        buildConfigField("String", "LINK_SCHEME", str(linkScheme))
        buildConfigField("String", "LEGACY_PREFS_NAME", str(cfg("bridge.legacy.prefsName")))
        buildConfigField("String", "LEGACY_WORK_NAME", str(cfg("bridge.legacy.workName")))
        buildConfigField("String", "DEFAULT_ONEDRIVE_PATH", str(cfg("bridge.default.oneDrivePath", "Apps/HealthBridge/inbox")))
        buildConfigField("String", "DEFAULT_GDRIVE_FOLDER", str(cfg("bridge.default.driveFolder", "HealthBridge/inbox")))
        buildConfigField("String", "DEFAULT_DROPBOX_PATH", str(cfg("bridge.default.dropboxPath", "/HealthBridge/inbox")))
    }

    signingConfigs {
        if (hasKeystore) create("release") {
            storeFile = file(storeFilePath)
            storePassword = signingPassword
            keyAlias = cfg("bridge.signing.keyAlias")
            keyPassword = cfg("bridge.signing.keyPassword", signingPassword)
        }
    }

    buildTypes {
        // With your own keystore, debug builds use it too, so the MSAL/Google SHA-1 stays the same.
        getByName("debug") { if (hasKeystore) signingConfig = signingConfigs.getByName("release") }
        getByName("release") {
            isMinifyEnabled = false
            if (hasKeystore) signingConfig = signingConfigs.getByName("release")
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        resources { excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES", "META-INF/INDEX.LIST") }
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // OneDrive source: MSAL Android (personal Microsoft accounts).
    implementation("com.microsoft.identity.client:msal:8.7.0")
    // Google Drive source: Play services AuthorizationClient (drive.readonly). Drive REST is called directly.
    implementation("com.google.android.gms:play-services-auth:21.6.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
    // Dropbox and web-URL sources use plain HTTPS (Http.kt); no extra SDKs.

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
