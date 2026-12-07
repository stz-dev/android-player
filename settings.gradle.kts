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
        // Only the USB driver comes from JitPack.
        maven("https://jitpack.io") {
            content { includeGroup("com.github.ostrichbat2k") }
        }
    }
}

rootProject.name = "android-player"
include(":app")
