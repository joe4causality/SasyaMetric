// SasyaARmetric for Meta Quest 3 / 3S (Horizon OS), built with Meta Spatial SDK.
// Build + install on the USB-connected headset: bash tools/build_quest.sh --install   (guide: docs/quest/QUEST_SETUP.md)
//
// Only Spatial SDK's libraries are used, not Meta's Gradle plugin (com.meta.spatial.plugin): the plugin exports Meta
// Spatial Editor scenes and generates custom components, neither of which this app has, and it targets AGP 8.
plugins {
    alias(libs.plugins.android.application)
    // No org.jetbrains.kotlin.android: AGP 9 compiles Kotlin itself (built-in Kotlin).
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.sasyaarmetric.quest"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.sasyaarmetric.quest"
        // Horizon OS is Android 14 based (API 34); Meta's Spatial SDK samples use minSdk 29 / targetSdk 34.
        minSdk = 32
        //noinspection ExpiredTargetSdkVersion,OldTargetApi - Quest apps target the Horizon OS Android level, not Play's
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
        ndk {
            abiFilters += listOf("arm64-v8a") // every Quest is arm64
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed builds for testers come in step 6; until then the debug build is installed with adb.
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // splat files stay uncompressed in the APK, so they can be read straight from it
        noCompress += listOf("ply", "spz")
    }

    packaging {
        resources.excludes.add("META-INF/LICENSE")
    }

    lint {
        // Play's target-SDK rules don't apply to Quest apps
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.meta.spatial.sdk.base)
    implementation(libs.meta.spatial.sdk.toolkit)
    implementation(libs.meta.spatial.sdk.vr)
    implementation(libs.meta.spatial.sdk.compose)
    implementation(libs.meta.spatial.sdk.splat)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}
