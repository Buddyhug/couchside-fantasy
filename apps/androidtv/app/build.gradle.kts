// Couchside for Android TV. Built and tested on the NVIDIA Shield (Android 11).
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    // The watchlist and Continue watching are saved as JSON. Without this, saving them throws.
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.buddyhug.couchside"
    compileSdk = 37
    // Compose 1.13 and Coil 3.7 are built against 37.1. The Android build
    // downloads this platform by itself the first time.
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.buddyhug.couchside"
        // Android 8: java.time and adaptive icons. The Shield runs Android 11.
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        // The build to install on the Shield. A debug build runs Compose much slower:
        // it's debuggable, so Android interprets more of it and skips the libraries' baseline
        // profiles, and nothing is shrunk. This one is shrunk and optimized by R8, and Android
        // compiles the startup and scrolling paths ahead of time from the profiles that Compose,
        // TV Material and Media3 ship (androidx.profileinstaller, which Compose brings along,
        // installs them on a sideload, where there's no Play Store to do it).
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // There's no release key yet. Signed with this machine's debug key, so it installs
            // over a debug build made on the same PC (adb install -r) and keeps the saved sources.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // For the version shown on the welcome screen and in the User-Agent.
        buildConfig = true
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.tv.material)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui)
    // FFmpeg software decoders (AC-3, E-AC-3, DTS, MP2, etc.) as fallback behind Shield hardware codecs.
    implementation(libs.nextlib.media3ext)

    implementation(libs.okhttp)
    // Only to draw the pairing code's QR code.
    implementation(libs.zxing.core)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.kotlinx.coroutines.android)
}
