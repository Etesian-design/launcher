plugins {
    alias(libs.plugins.android.application)
}

android {
    // The system-internal calls of the shared code, looked up by name; the ROM build (Android.bp) has app/src/platform
    // in their place, which only compiles inside an Android tree.
    sourceSets["main"].kotlin.directories.add("src/standalone/java")
    // What the standalone app's manifest leaves out of the shared one (the ROM build reads only app/src/main's).
    listOf("debug", "release").forEach { sourceSets[it].manifest.srcFile("src/standalone/AndroidManifest.xml") }
    namespace = "com.bompotis.etesian.launcher"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.bompotis.etesian.launcher"
        minSdk = 31
        targetSdk = 37
        // Releases pass the version (-PlauncherVersion=1.2.3): versionCode 10203, so every release upgrades.
        // Without one a build is 0.0.1 (versionCode 1), below every release and below the copy built into the ROM.
        val v = (project.findProperty("launcherVersion") as String?) ?: "0.0.1"
        versionName = v
        versionCode = v.split(".").map { it.toInt() }.let { (a, b, c) -> a * 10000 + b * 100 + c }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The ROM uses AOSP test keys; signing debug builds with its platform key lets
    // `adb install -r` update the copy built into the ROM. Debug only: a release build is left unsigned
    // and never reads this key.
    val platformKey = file(System.getProperty("user.home") + "/android/etesian/keys/platform.p12")
    signingConfigs {
        if (platformKey.exists()) create("platform") {
            storeFile = platformKey
            storePassword = "android"
            keyAlias = "platform"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            if (platformKey.exists()) signingConfig = signingConfigs.getByName("platform")
        }
        release {
            optimization {
                // R8 merged Kotlin classes across packages in a way ART rejects at runtime
                // (IllegalAccessError in ProcessLifecycleInitializer), so ship unoptimized.
                enable = false
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(libs.androidx.recyclerview)
    implementation(libs.zxing.core)
    implementation(libs.androidx.preference.ktx)
    // The N9 toolbar library, as the ROM build links it (etesian-toolbar).
    implementation(libs.etesian.ui.toolbar)
    implementation(libs.etesian.ui.controls)
    testImplementation(libs.junit)
    // The real org.json for unit tests: android.jar's is only stubs there.
    testImplementation(libs.json)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}