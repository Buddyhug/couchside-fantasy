// Couchside for Android TV (the NVIDIA Shield). See README.md.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "couchside-androidtv"

// core: the logic with no screen, the Kotlin port of CouchsideKit.
// app: the Android TV app.
include(":core", ":app")
