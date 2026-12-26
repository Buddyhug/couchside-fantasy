// Couchside Karaoke for Android TV (the NVIDIA Shield). See README.md.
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
    // The same versions as Couchside, from its one list.
    versionCatalogs {
        create("libs") { from(files("../apps/androidtv/gradle/libs.versions.toml")) }
    }
}

rootProject.name = "couchside-karaoke"

// karaoke: the app, in app/. Its module keeps this name, so its APK does too.
// core and shared are Couchside's own, used from where they are: the logic with no screen, and the look.
include(":karaoke", ":core", ":shared")
project(":karaoke").projectDir = file("app")
project(":core").projectDir = file("../apps/androidtv/core")
project(":shared").projectDir = file("../apps/androidtv/shared")
