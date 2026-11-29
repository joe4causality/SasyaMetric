// Shared, Android-free code (package com.plantsplat.app.core): PLY reading/writing, crop, scale, segmentation,
// traits, viewer maths. Used by the phone apps (SasyaMetric, SasyaARmetric) and the Quest app (SasyaARmetric Quest).
// Nothing here may import android.*, so every class can be unit-tested on the PC (./gradlew :core:testDebugUnitTest).
plugins {
    alias(libs.plugins.android.library)
    // No org.jetbrains.kotlin.android: AGP 9 compiles Kotlin itself (built-in Kotlin).
}

android {
    namespace = "com.plantsplat.app.core"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        // lowest of the apps that use it: Quest (Horizon OS) apps allow 29+, the phone apps need 30+
        minSdk = 29
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation(libs.junit)
}
