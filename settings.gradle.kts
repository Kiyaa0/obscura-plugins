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
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "obscura-plugins"
include(":core-contract")
include(":plugin-ui-kit")
include(":plugin-pdftools")
include(":plugin-security")
include(":plugin-ocr")
include(":plugin-convert")
include(":plugin-annotate")
include(":plugin-media")
include(":plugin-barcode")
include(":plugin-archive")
include(":plugin-ai")
include(":plugin-whiteboard")
include(":plugin-inspector")
