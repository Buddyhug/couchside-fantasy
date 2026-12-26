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
// shared: how this app and Couchside Karaoke look and are moved through with a remote.
// app: the Android TV app.
// Couchside Karaoke has its own folder, ../../karaoke, and uses core and shared from here.
include(":core", ":shared", ":app")
