rootProject.name = "AgroculturesCare"

pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
    }
}

include(":androidApp")
include(":agent:model")
include(":agent:domain")
include(":agent:ui-flow")
include(":shared")
include(":scan")
include(":core")
include(":diagnosis:model")
include(":diagnosis:domain")
include(":diagnosis:ui-flow")
include(":dose:model")
include(":dose:domain")
include(":dose:formatting")
include(":monitor:model")
include(":monitor:domain")
include(":monitor:ui-flow")
include(":rag:model")
include(":rag:domain")
include(":vectorstore")
include(":ui-core")
include(":web:model")
include(":web:domain")
