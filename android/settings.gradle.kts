pluginManagement {
    repositories {
        google()
        mavenCentral()
        // 2026-12-25 (run 51744413788): the build failed three times in a row because the Hilt
        // plugin marker could not be fetched. Google hosts a mirror of Maven Central, so the same
        // artifacts have a second home and one CDN having a bad minute cannot fail the build.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        gradlePluginPortal()
    }
    resolutionStrategy {
        eachPlugin {
            // Hilt's plugin MARKER (com.google.dagger.hilt.android.gradle.plugin) exists only on
            // the Gradle Plugin Portal, while the plugin MODULE it wraps is on Maven Central
            // (verified 2026-12-25: dl.google.com 404, repo1.maven.org 200). Resolving the module
            // directly removes the marker hop, so a Portal outage cannot block the build.
            if (requested.id.id == "com.google.dagger.hilt.android") {
                useModule("com.google.dagger:hilt-android-gradle-plugin:${requested.version}")
            }
        }
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") } // tm4e / extra grammars
        // Same mirror for dependencies, for the same reason as pluginManagement above.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
    }
}

rootProject.name = "CodeSpace IDE Mobile"
include(":app")
include(":spike")
include(":engine")
