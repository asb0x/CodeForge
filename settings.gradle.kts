pluginManagement {
    includeBuild("build-logic")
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

rootProject.name = "CodeForge"

include(":app")
include(":core:common")
include(":core:designsystem")
include(":core:storage")
include(":core:editor")
include(":core:runtime")
include(":core:git")
include(":core:ai")
include(":core:context")
include(":core:ai-actions")
include(":feature:explorer")
include(":feature:terminal")
include(":feature:palette")
include(":feature:settings")
include(":feature:ai-chat")
include(":feature:ai-review")
include(":feature:ai-settings")
include(":dynamic:runtime_python")
include(":dynamic:runtime_js")
include(":dynamic:runtime_c")
include(":dynamic:runtime_lua")
include(":benchmark")
include(":baselineprofile")
