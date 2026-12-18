# Building

JDK 17, Gradle wrapper 8.9, AGP 8.5.2, Kotlin 2.0.20, compileSdk/targetSdk 34, minSdk 27.

    cd DRAKAI
    ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug

CI (`.github/workflows/drakai-build.yml`) uploads `drakai-debug-apk` (APK + `SHA256SUMS`). Verify: `sha256sum -c SHA256SUMS`.

Release signing is **not configured**: it needs your keystore provided as GitHub secrets; never commit it. Until then only a debug-signed APK exists.

Test counts: `python3 ci/test-counts.py <label> <dir-with-junit-xml>` sums real JUnit XML (CI runs it for unit and instrumented tests).
