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

rootProject.name = "MUSE"

// 按开发进度逐步加入模块，不预建空模块（规范第四章）
include(":app")
include(":core:design")
include(":core:model")
include(":core:database")
include(":core:provider")
include(":core:player")
include(":core:lyrics")
include(":core:noderuntime")
include(":core:plugin")
