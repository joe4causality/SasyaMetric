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
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "PlantSplat"
// :app   phone apps: SasyaMetric (flavor "metric") and SasyaARmetric (flavor "ar")
// :core  shared code without Android dependencies (PLY, crop, scale, segments, traits)
// :quest SasyaARmetric for Meta Quest 3 / 3S (Meta Spatial SDK)
include(":app", ":core", ":quest")
