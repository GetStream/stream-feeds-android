pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
        mavenLocal()
        maven("https://stream-io-repo.com") {
            content {
                includeGroupAndSubgroups("io.getstream")
            }
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenLocal()
        google()
        mavenCentral()
        maven("https://stream-io-repo.com") {
            content {
                includeGroup("io.getstream")
            }
        }
    }
}

rootProject.name = "stream-feeds-android"

include(":stream-feeds-android-sample")
include(":stream-feeds-android-client")
include(":stream-feeds-android-network")
include(":metrics:stream-feeds-android-metrics")

buildCache {
    local {
        isEnabled = !System.getenv().containsKey("CI") ||
            System.getenv("GRADLE_LOCAL_BUILD_CACHE") == "true"
    }
}
