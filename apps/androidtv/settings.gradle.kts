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
// shared: how every app here looks and is moved through with a remote.
// app: the Android TV app.
// karaoke: Couchside Karaoke, a second app.
include(":core", ":shared", ":app", ":karaoke")
