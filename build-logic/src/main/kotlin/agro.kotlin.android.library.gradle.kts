import org.gradle.api.artifacts.VersionCatalogsExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
}

val versions = extensions.getByType<VersionCatalogsExtension>().named("libs")

kotlin {
    android {
        namespace = "link.agroculturescare.${project.path.removePrefix(":").replace(':', '.').replace('-', '_')}"
        compileSdk = versions.findVersion("android-compileSdk").get().requiredVersion.toInt()
        minSdk = versions.findVersion("android-minSdk").get().requiredVersion.toInt()
        compilerOptions {
            jvmTarget = JvmTarget.JVM_17
        }
    }
}
