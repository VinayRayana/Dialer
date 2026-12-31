rootProject.name = "BiscPhone"
pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven {
            setUrl("https://www.jitpack.io")
            content {
                includeGroupByRegex("com\\.github\\.aritraroy(\\..*)?")
                includeGroupByRegex("com\\.github\\.tibbi(\\..*)?")
                includeGroupByRegex("com\\.github\\.naveensingh(\\..*)?")
            }
        }
    }
}
include(":app", ":commons", ":fastscroll")
