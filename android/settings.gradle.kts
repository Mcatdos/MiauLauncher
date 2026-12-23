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
        // El SDK de Google Home APIs no está en Maven público: se descarga desde
        // developers.home.google.com y se instala en ~/.m2 (ver README).
        mavenLocal()
    }
}

rootProject.name = "MiauLauncher"
include(":app")
