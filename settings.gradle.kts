pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "DRAK-AI-Android"
include(":app")
// Separate GPL-3.0 eSpeak-NG companion package (its own APK and process; never linked into :app).
include(":espeak-companion")
