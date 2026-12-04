pluginManagement {
    resolutionStrategy {
        eachPlugin {
            when (requested.id.id) {
                "com.android.application", "com.android.library" ->
                    useModule("com.android.tools.build:gradle:${requested.version}")
                "org.jetbrains.kotlin.android", "org.jetbrains.kotlin.jvm", "org.jetbrains.kotlin.kapt" ->
                    useModule("org.jetbrains.kotlin:kotlin-gradle-plugin:${requested.version}")
            }
        }
    }
    repositories {
        val offlineRepo = System.getenv("GAURISHANKAR_OFFLINE_MAVEN")
        if (!offlineRepo.isNullOrBlank()) {
            maven { url = uri(offlineRepo) }
        } else {
            google()
            mavenCentral()
            gradlePluginPortal()
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        val offlineRepo = System.getenv("GAURISHANKAR_OFFLINE_MAVEN")
        if (!offlineRepo.isNullOrBlank()) {
            maven { url = uri(offlineRepo) }
        } else {
            google()
            mavenCentral()
        }
    }
}

rootProject.name = "GaurishankarPantheon"
include(":app")
include(
    ":core-model", ":browser-kernel", ":engine-gecko",
    ":feature-hud", ":feature-modes", ":feature-notes", ":feature-offline",
    ":feature-privacy", ":feature-identity", ":feature-downloads", ":feature-permissions",
    ":feature-bookmarks", ":feature-pdf", ":feature-screenshot", ":feature-ocr",
    ":feature-spaces", ":feature-accessibility", ":feature-utility", ":feature-ai-readonly",
    ":data-local", ":security", ":webext-core", ":test-site-suite"
)
