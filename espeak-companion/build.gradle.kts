// Separate APK that hosts the GPL-3.0 eSpeak-NG arz phonemizer in its own process.
// The main app (:app) talks to it only through the AIDL service below; no GPL code is linked into :app.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.drak.ai.espeak"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.drak.ai.espeak"
        minSdk = 27            // Android 8.1, same floor as the app
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures { aidl = true }

    sourceSets["main"].assets.srcDirs("src/main/assets")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    // Same release signing as :app: comes only from environment variables set by the workflow.
    val ksPath = System.getenv("DRAKAI_KEYSTORE_PATH")
    val testKs = System.getenv("DRAKAI_TEST_KEYSTORE_PATH")
    signingConfigs {
        if (ksPath != null) create("release") {
            storeFile = file(ksPath)
            storePassword = System.getenv("DRAKAI_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("DRAKAI_KEY_ALIAS")
            keyPassword = System.getenv("DRAKAI_KEY_PASSWORD")
        }
        if (testKs != null) create("persistentTest") {
            storeFile = file(testKs)
            storePassword = System.getenv("DRAKAI_TEST_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("DRAKAI_TEST_KEY_ALIAS")
            keyPassword = System.getenv("DRAKAI_TEST_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (ksPath != null) signingConfig = signingConfigs.getByName("release")
            else if (testKs != null) signingConfig = signingConfigs.getByName("persistentTest")
        }
        debug {
            if (testKs != null) signingConfig = signingConfigs.getByName("persistentTest")
        }
    }
}

// Release ships arm64-v8a only (same target as the app); x86_64 exists for emulator tests only.
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.packaging.jniLibs.excludes.add("lib/x86_64/**")
    }
}

dependencies {
    implementation("androidx.annotation:annotation:1.8.2")
}
