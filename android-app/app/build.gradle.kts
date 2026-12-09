import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Local non-committed config in android-app/local.properties (or CI env vars / -P flags):
//   DEFAULT_WORKER_URL=https://your-worker.workers.dev
//   ANDROID_KEYSTORE_PATH=path/to/release.keystore
//   ANDROID_KEYSTORE_PASSWORD=...
//   ANDROID_KEY_ALIAS=...
//   ANDROID_KEY_PASSWORD=... (optional; defaults to ANDROID_KEYSTORE_PASSWORD)
val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun resolveConfig(name: String): String? =
    findProperty(name)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv(name)?.trim()?.takeIf { it.isNotEmpty() }
        ?: localProps.getProperty(name)?.trim()?.takeIf { it.isNotEmpty() }

val rootVersionFile = rootProject.file("../VERSION")
val rawVersionName = resolveConfig("versionName")
    ?: System.getenv("APP_VERSION")?.trim()?.takeIf { it.isNotEmpty() }
    ?: rootVersionFile.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
    ?: "0.3.0"
val appVersionName = rawVersionName.removePrefix("v")

val semverMatch = Regex("""^(\d+)\.(\d+)\.(\d+)(?:-[0-9A-Za-z.-]+)?$""").matchEntire(appVersionName)
    ?: throw GradleException(
        "Invalid versionName '$appVersionName'. Expected SemVer X.Y.Z (optional -prerelease suffix)."
    )
val (majorVer, minorVer, patchVer) = semverMatch.destructured.let { (maj, min, pat) ->
    Triple(maj.toInt(), min.toInt(), pat.toInt())
}
if (minorVer !in 0..99 || patchVer !in 0..99) {
    throw GradleException(
        "Minor ($minorVer) and patch ($patchVer) must be 0..99 to derive a monotonic Android versionCode."
    )
}
val appVersionCode = resolveConfig("versionCode")?.toIntOrNull()
    ?: (majorVer * 10_000 + minorVer * 100 + patchVer)

val defaultWorkerUrl = (resolveConfig("DEFAULT_WORKER_URL") ?: "")
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")

val keystorePath = resolveConfig("ANDROID_KEYSTORE_PATH")
val keystorePassword = resolveConfig("ANDROID_KEYSTORE_PASSWORD")
val keyAliasValue = resolveConfig("ANDROID_KEY_ALIAS")
val keyPasswordValue = resolveConfig("ANDROID_KEY_PASSWORD") ?: keystorePassword
val hasReleaseSigning = keystorePath != null &&
    keystorePassword != null &&
    keyAliasValue != null

android {
    namespace = "com.koboanki.sync"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.koboanki.sync"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName

        buildConfigField("String", "DEFAULT_WORKER_URL", "\"$defaultWorkerUrl\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(keystorePath!!)
                storePassword = keystorePassword
                keyAlias = keyAliasValue
                keyPassword = keyPasswordValue
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        // Anki-Android:api-v1.1.0 accidentally bundles AnkiDroid's internal lint.jar rules
        // (e.g. requiring AnkiDroid Collection.getTime() instead of System.currentTimeMillis()).
        disable += setOf(
            "DirectCalendarInstanceUsage",
            "DirectDateInstantiation",
            "DirectGregorianInstantiation",
            "DirectSystemCurrentTimeMillisUsage",
            "DirectSystemTimeInstantiation",
            "DuplicateCrowdInStrings",
            "DuplicateTextInPreferencesXml",
            "InconsistentAnnotationUsage",
        )
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/INDEX.LIST",
                "META-INF/io.netty.versions.properties"
            )
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)

    implementation(libs.ankidroid.api)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
