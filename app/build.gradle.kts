plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.drak.ai"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.drak.ai"
        minSdk = 27            // Android 8.1
        targetSdk = 34
        versionCode = 10
        versionName = "0.4.3"
        buildConfigField("String", "GIT_SHA", "\"${System.getenv("GITHUB_SHA")?.take(7) ?: "local"}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release signing comes ONLY from environment variables set by the release workflow from the owner's GitHub Secrets.
    // Nothing is committed; without them the release build is unsigned (and the workflow reports BLOCKED).
    val ksPath = System.getenv("DRAKAI_KEYSTORE_PATH")
    signingConfigs {
        if (ksPath != null) create("release") {
            storeFile = file(ksPath)
            storePassword = System.getenv("DRAKAI_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("DRAKAI_KEY_ALIAS")
            keyPassword = System.getenv("DRAKAI_KEY_PASSWORD")
        }
    }
    // Debug/test APKs that are DELIVERED must be signed with the owner's persistent test key (GitHub Secrets -> env). Without these variables Gradle
    // falls back to the machine's throw-away debug key, which is fine locally; the CI "apk" job refuses to deliver in that case.
    val testKs = System.getenv("DRAKAI_TEST_KEYSTORE_PATH")
    if (testKs != null) signingConfigs.create("persistentTest") {
        storeFile = file(testKs)
        storePassword = System.getenv("DRAKAI_TEST_KEYSTORE_PASSWORD")
        keyAlias = System.getenv("DRAKAI_TEST_KEY_ALIAS")
        keyPassword = System.getenv("DRAKAI_TEST_KEY_PASSWORD")
    }
    buildTypes {
        getByName("debug") {
            if (testKs != null) signingConfig = signingConfigs.getByName("persistentTest")
            // Optional separate package for a side-by-side test install that cannot touch the installed app: -PdrakAppIdSuffix=.test
            (project.findProperty("drakAppIdSuffix") as String?)?.let { applicationIdSuffix = it }
        }
        release {
            isMinifyEnabled = false
            // Owner-designated key: the persistent key configured by the owner signs the delivered Release APK; never a random key.
            if (ksPath != null) signingConfig = signingConfigs.getByName("release")
            else if (testKs != null) signingConfig = signingConfigs.getByName("persistentTest")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true; aidl = true }
    testOptions { unitTests.isReturnDefaultValues = true }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

// Production Release APK ships ARM64 native libraries only (OPPO A3s = Snapdragon 450, arm64-v8a).
// onnxruntime-android bundles every ABI, which is what grew the APK; debug and test variants keep
// x86_64 so the API 27 emulator tests still run. The ONNX model itself is never inside the APK.
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.packaging.jniLibs.excludes.add("lib/armeabi-v7a/**")
        variant.packaging.jniLibs.excludes.add("lib/x86/**")
        variant.packaging.jniLibs.excludes.add("lib/x86_64/**")
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // CPU-only ONNX Runtime; lazily opened model files remain outside the APK.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")

    androidTestImplementation(platform("androidx.compose:compose-bom:2024.09.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
