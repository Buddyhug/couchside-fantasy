plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// What this builds of Couchside's modules stays in this folder, apart from what Couchside's own build makes.
subprojects {
    if (name != "karaoke") layout.buildDirectory.set(rootProject.layout.buildDirectory.dir(name))
}
