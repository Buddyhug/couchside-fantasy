// Couchside for Android TV. Built and tested on the NVIDIA Shield (Android 11).
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    // The watchlist and Continue watching are saved as JSON. Without this, saving them throws.
    alias(libs.plugins.kotlin.serialization)
}

// Which of :core's classes Compose may take as unchanging: the file says which, and why.
composeCompiler {
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose-stability.conf"))
}

// Gradle doesn't count that file as something the Kotlin compile reads (seen with Kotlin 2.5.0:
// adding it, or taking it away, left the compile up to date and the old code in place). Named as
// an input here, a change to it compiles the whole app again.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    inputs.file(rootProject.layout.projectDirectory.file("compose-stability.conf")).withPropertyName("composeStability").withPathSensitivity(PathSensitivity.NONE)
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
        buildConfigField("boolean", "IPTV_ONLY", "false")
    }

    buildTypes {
        // The build to install on the Shield. A debug build runs Compose much slower:
        // it's debuggable, so Android interprets more of it and skips the baseline
        // profiles, and nothing is shrunk. This one is shrunk and optimized by R8, and
        // src/main/baseline-prof.txt has Android compile all of it at install, as long as it's
        // installed together with its profile (README, Installing on the Shield): without the
        // Play Store, a plain adb install compiles next to nothing.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // There's no release key yet. Signed with this machine's debug key, so it installs
            // over a debug build made on the same PC (adb install -r) and keeps the saved sources.
            signingConfig = signingConfigs.getByName("debug")
            // Android TV boxes are ARM. The FFmpeg decoders for PCs were 32 MB of the APK, and
            // only an emulator needs them: the debug build keeps them.
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        }
        // Same optimized player and install profile, with a separate Android sandbox and TV tile.
        create("benchmark") {
            initWith(getByName("release"))
            // No bridge, sports feeds or overlays in the standalone Shield benchmarks.
            buildConfigField("boolean", "IPTV_ONLY", "true")
            applicationIdSuffix = ".benchmark"
            matchingFallbacks += "release"
        }
        // USB-driven lab only. Separately signed trials never replace a user's player or Labs data.
        create("suite") {
            initWith(getByName("benchmark"))
            applicationIdSuffix = ".suite21"
            matchingFallbacks.clear()
            matchingFallbacks += "release"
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
    implementation(project(":shared"))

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

    // Only for YouTube's player: to tell its page which video this TV can play.
    implementation(libs.androidx.webkit)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.kotlinx.coroutines.android)
}
