import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    // No org.jetbrains.kotlin.android: AGP 9 compiles Kotlin itself (built-in Kotlin).
    alias(libs.plugins.kotlin.compose)
}

// Play upload key: android/keystore.properties (written by tools/build_release.sh, git-ignored). Without it,
// release builds are unsigned and only debug builds can be installed.
val uploadKey = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.plantsplat.app"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        // Package names: see productFlavors below.
        // Android 11+. On-device 3DGS training (Phase 2) needs a Vulkan 1.1+ GPU anyway.
        minSdk = 30
        targetSdk = 36
        // SasyaMetric's version (tools/build_release.sh reads the first versionCode/versionName in this file).
        // SasyaARmetric has its own, in productFlavors.
        versionCode = 17
        versionName = "0.6.1"
        // shown on the About tab: the Brush commit the training library was built from (third_party/BRUSH_COMMIT.txt)
        val brushCommit = rootProject.file("../third_party/BRUSH_COMMIT.txt").takeIf { it.isFile }
            ?.readText()?.trim()?.split(" ")?.let { p -> if (p.size >= 2) "${p[0].take(7)} (${p[1]})" else p[0].take(7) }
            ?: "unknown"
        buildConfigField("String", "BRUSH_COMMIT", "\"$brushCommit\"")
        ndk {
            // Phase 2 ships a Rust/wgpu (Brush) training library; flagship phones are arm64 only.
            abiFilters += listOf("arm64-v8a")
        }
    }

    // Two apps from one code base. Each flavor is a separate app with its own package name, so both can be installed
    // on the same phone. Labels: src/<flavor>/res (release), src/<flavor>Debug and src/<flavor>Share.
    flavorDimensions += "app"
    productFlavors {
        // SasyaMetric: the phone-only app (Google Play package name, permanent once published).
        create("metric") {
            dimension = "app"
            applicationId = "com.sasyametric.app"
            buildConfigField("String", "APP_NAME", "\"SasyaMetric\"")
            buildConfigField("String", "APP_TAGLINE", "\"Sasya (Sanskrit: crop) + metric: measuring crops. Formerly PlantSplat.\"")
        }
        // SasyaARmetric: the same phone app plus (from step 2) a link to the Meta Quest 3S app (android/quest), where
        // models are cropped, scaled, segmented and measured with the controllers.
        create("ar") {
            dimension = "app"
            applicationId = "com.sasyaarmetric.app"
            versionCode = 2
            versionName = "0.1.1"
            buildConfigField("String", "APP_NAME", "\"SasyaARmetric\"")
            buildConfigField(
                "String", "APP_TAGLINE",
                "\"Sasya (Sanskrit: crop) + AR + metric: the phone captures and trains, a Meta Quest 3S shows the plant in your room.\"",
            )
        }
    }

    signingConfigs {
        if (uploadKey.getProperty("storeFile") != null) {
            create("upload") {
                storeFile = file(uploadKey.getProperty("storeFile"))
                storePassword = uploadKey.getProperty("storePassword")
                keyAlias = uploadKey.getProperty("keyAlias")
                keyPassword = uploadKey.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("upload")?.let { signingConfig = it }
        }
        // Test APK to share with testers outside Google Play (tools/build_release.sh --apk). Same code as the Play
        // release, its own package name (com.sasyametric.app.test / com.sasyaarmetric.app.test) and label
        // "... (test)", so it never clashes with the Play version or the development build on the same phone.
        create("share") {
            initWith(getByName("release"))
            applicationIdSuffix = ".test"
            versionNameSuffix = "-test"
            signingConfigs.findByName("upload")?.let { signingConfig = it }
            // Library modules (:core) only have debug and release: build "share" against their release variant.
            matchingFallbacks += listOf("release")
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
}

androidComponents {
    // Development (debug) builds get their own package names, so they never clash with a signed release copy:
    //  - SasyaMetric (dev) keeps the original name com.plantsplat.app: it updates the copy already on the phone (its
    //    scans and models stay) and the PC scripts (tools/pull_*.sh use `adb run-as com.plantsplat.app`) keep working.
    //  - SasyaARmetric (dev) is com.sasyaarmetric.app.dev.
    onVariants(selector().withBuildType("debug")) { variant ->
        variant.applicationId.set(if (variant.flavorName == "ar") "com.sasyaarmetric.app.dev" else "com.plantsplat.app")
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.arcore)

    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
}
