import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The logic that needs no screen: sources, logins, provider APIs, guides and
// channel lists. It's the Kotlin port of the Apple TV app's CouchsideKit, and
// its tests read the same fixture files.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    // Only for HttpUrl, which parses and resolves addresses the way browsers do.
    api(libs.okhttp)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// CouchsideKit's fixtures, shared so both apps are checked against the same
// made-up responses.
sourceSets {
    test {
        resources.srcDir("../../tvos/CouchsideKit/Tests/CouchsideKitTests/Fixtures")
    }
}

tasks.test {
    useJUnitPlatform()
}
