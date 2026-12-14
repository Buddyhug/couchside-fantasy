import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The logic that needs no screen: sources, logins, provider APIs, guides and
// channel lists, ported from the Apple TV app's CouchsideKit, with tests that
// read the same fixture files; and the fantasy bridge's protocol and overlay
// (fantasy/), which CouchsideKit doesn't have yet.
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

// The snapshot the bridge sends for its made-up matchup, which the bridge's own
// tests write. Decoding it keeps both sides of the protocol in step (HANDOFF §5).
tasks.processTestResources {
    from("../../../bridge/test/fixtures/protocol") { into("protocol") }
}

tasks.test {
    useJUnitPlatform()
}
