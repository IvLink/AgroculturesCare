import com.android.build.gradle.LibraryExtension
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

plugins {
    id("com.android.library")
}

val versions = extensions.getByType<VersionCatalogsExtension>().named("libs")

extensions.configure<LibraryExtension>("android") {
    compileSdkVersion(versions.findVersion("android-compileSdk").get().requiredVersion.toInt())
    defaultConfig {
        minSdk = versions.findVersion("android-minSdk").get().requiredVersion.toInt()
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

plugins.withId("org.jetbrains.kotlin.android") {
    extensions.configure<KotlinAndroidProjectExtension> {
        compilerOptions {
            jvmTarget = JvmTarget.JVM_17
        }
    }
}
