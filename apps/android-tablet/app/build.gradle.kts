import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.smartnotes.tablet"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.smartnotes.tablet"
        minSdk = 29 // Android 10+ (Xiaomi Pad 8 Pro runs HyperOS on Android 15+)
        targetSdk = 35
        versionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 605
        versionName = (project.findProperty("versionName") as String?) ?: "0.6.5"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GITHUB_REPO", "\"DMan1906/SmartNotes\"")
        ndk {
            // Guaranteed arm64-v8a (Xiaomi Pad 8 Pro + modern phones) plus universal fallback ABIs
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    val localKeystoreProps = Properties().apply {
        val f = rootProject.file("keystore.properties")
        if (f.isFile) f.inputStream().use { load(it) }
    }
    val releaseKeystorePath = System.getenv("SMARTNOTES_KEYSTORE_PATH")
        ?.takeIf { it.isNotBlank() }
        ?: (project.findProperty("SMARTNOTES_KEYSTORE_PATH") as String?)?.takeIf { it.isNotBlank() }
        ?: localKeystoreProps.getProperty("storeFile")?.takeIf { it.isNotBlank() }
    val releaseKeystoreFile = releaseKeystorePath?.let { file(it) }?.takeIf { it.isFile }

    signingConfigs {
        if (releaseKeystoreFile != null) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = System.getenv("SMARTNOTES_KEYSTORE_PASSWORD")
                    ?: (project.findProperty("SMARTNOTES_KEYSTORE_PASSWORD") as String?)
                    ?: localKeystoreProps.getProperty("storePassword") ?: ""
                keyAlias = System.getenv("SMARTNOTES_KEY_ALIAS")
                    ?: (project.findProperty("SMARTNOTES_KEY_ALIAS") as String?)
                    ?: localKeystoreProps.getProperty("keyAlias") ?: ""
                keyPassword = System.getenv("SMARTNOTES_KEY_PASSWORD")
                    ?: (project.findProperty("SMARTNOTES_KEY_PASSWORD") as String?)
                    ?: localKeystoreProps.getProperty("keyPassword") ?: ""
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (releaseKeystoreFile != null) {
                signingConfigs.getByName("release")
            } else {
                // Keep GitHub release APKs validly signed & installable even before custom keystore secrets are configured
                signingConfigs.getByName("debug")
            }
        }
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("github") {
            dimension = "distribution"
            buildConfigField("boolean", "ENABLE_GITHUB_UPDATER", "true")
        }
        create("play") {
            dimension = "distribution"
            buildConfigField("boolean", "ENABLE_GITHUB_UPDATER", "false")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core-engine"))

    val composeBom = platform("androidx.compose:compose-bom:2025.02.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Android Jetpack Ink API (120Hz wet-ink front-buffer + dry-ink vector rendering)
    implementation("androidx.ink:ink-authoring:1.0.0-alpha03")
    implementation("androidx.ink:ink-brush:1.0.0-alpha03")
    implementation("androidx.ink:ink-geometry:1.0.0-alpha03")
    implementation("androidx.ink:ink-rendering:1.0.0-alpha03")
    implementation("androidx.ink:ink-strokes:1.0.0-alpha03")
    implementation("androidx.input:input-motionprediction:1.0.0-beta05")

    // Offline-first local SQLite persistence (Room)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Coroutines, Serialization & Networking (Phase 3 CRDT WebSocket + REST)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // On-device offline Handwriting / Math OCR (Google ML Kit Digital Ink Recognition)
    implementation("com.google.mlkit:digital-ink-recognition:18.1.0")

    testImplementation("junit:junit:4.13.2")
}
