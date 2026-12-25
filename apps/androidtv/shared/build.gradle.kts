// What Couchside and Couchside Karaoke both draw with: the colors, the typeface, the rows and
// buttons a remote moves through, menus, typing, and the view a player shows in.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

composeCompiler {
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose-stability.conf"))
}

// As in :app: Gradle doesn't see that file as something the compile reads.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    inputs.file(rootProject.layout.projectDirectory.file("compose-stability.conf")).withPropertyName("composeStability").withPathSensitivity(PathSensitivity.NONE)
}

android {
    namespace = "com.buddyhug.couchside.shared"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        minSdk = 26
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

    implementation(libs.androidx.core.ktx)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.tv.material)
    implementation(libs.media3.ui)
    // Only to draw QR codes: a pairing link, a karaoke room.
    implementation(libs.zxing.core)
}
