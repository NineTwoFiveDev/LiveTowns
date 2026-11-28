rootProject.name = "LiveTowns"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        // Paper API (also ships the Folia regionised scheduler API).
        maven("https://repo.papermc.io/repository/maven-public/")
        // PacketEvents.
        maven("https://repo.codemc.io/repository/maven-releases/")
        // PlaceholderAPI.
        maven("https://repo.extendedclip.com/releases/")
        // VaultAPI.
        maven("https://jitpack.io") {
            content { includeGroup("com.github.MilkBowl") }
        }
    }
}
