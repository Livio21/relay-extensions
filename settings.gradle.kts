import org.gradle.api.initialization.resolve.RepositoriesMode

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

rootProject.name = "Relay Extensions"
include(":relay-source-api")
include(":fma-source:app")
include(":ccmixter-source:app")
include(":octave-poc-source:app")
include(":audius-source:app")
include(":soulseek-source:app")
include(":jamendo-source:app")
include(":tidal-source:app")
