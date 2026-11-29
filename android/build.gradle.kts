// Top-level build file.
buildscript {
    dependencies {
        // AGP 9 ships built-in Kotlin with its own (older) Kotlin Gradle Plugin. Pinning KGP here to the same
        // version as the Compose compiler plugin (libs.versions.toml -> kotlin) keeps the two in lock-step.
        // If Gradle sync ever reports a Kotlin / Compose-compiler version mismatch, set both to the version it names.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.10")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
