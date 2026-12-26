// Couchside Karaoke, an app of its own beside Couchside, which it gets its bridge from.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Which of :core's classes Compose may take as unchanging: the file says which, and why.
composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("../../apps/androidtv/compose-stability.conf"))
}

// Gradle doesn't count that file as something the Kotlin compile reads (seen with Kotlin 2.5.0:
// adding it, or taking it away, left the compile up to date and the old code in place). Named as
// an input here, a change to it compiles the whole app again.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    inputs.file(layout.projectDirectory.file("../../apps/androidtv/compose-stability.conf")).withPropertyName("composeStability").withPathSensitivity(PathSensitivity.NONE)
}

android {
    namespace = "com.buddyhug.couchside.karaoke"
    compileSdk = 37
    // Compose 1.13 and Coil 3.7 are built against 37.1. The Android build
    // downloads this platform by itself the first time.
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.buddyhug.couchside.karaoke"
        // Android 8: java.time and adaptive icons. The Shield runs Android 11.
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        // Shrunk, with its profile, as Couchside's is (apps/androidtv/app/build.gradle.kts says why). It's signed with this machine's
        // debug key like Couchside's, and has to be: Couchside only answers an app signed the way it is.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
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
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui)

    // Only for YouTube's player: to tell its page which video this TV can play.
    implementation(libs.androidx.webkit)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
}
