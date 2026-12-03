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
        // NewPipeExtractor is published on JitPack.
        maven("https://jitpack.io")
    }
}

rootProject.name = "Nocturne"
include(":app")
// Windows version (Compose for Desktop): shares the app's data layer and screens.
include(":desktop")
