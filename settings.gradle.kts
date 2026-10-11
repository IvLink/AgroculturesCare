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
include(":core:android")
include(":diagnosis:model")
include(":diagnosis:domain")
include(":diagnosis:ui-flow")
include(":dose:model")
include(":dose:domain")
include(":dose:formatting")
include(":greenhouse:model")
include(":greenhouse:domain")
include(":greenhouse:ui-flow")
include(":greenhouse:android-data")
include(":history:model")
include(":history:domain")
include(":history:android-data")
include(":history:ui-flow")
include(":monitor:model")
include(":monitor:domain")
include(":monitor:ui-flow")
include(":permissions:model")
include(":permissions:domain")
include(":permissions:ui-flow")
include(":rag:model")
include(":rag:domain")
include(":vectorstore")
include(":ui-core")
include(":web:model")
include(":web:domain")
