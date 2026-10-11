plugins {
    id("agro.kotlin.android.tests")
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    // Camera-фича — Android-only (CameraX не кроссплатформенный, см. план Track B).
    android {
        androidResources {
            enable = true
        }
    }

    sourceSets {
        androidMain.dependencies {
            api(project(":ui-core"))
            implementation(project(":core"))
            api(project(":history:model"))
            implementation(project(":permissions:ui-flow"))
            implementation(libs.kotlinx.coroutines.core)

            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.androidx.activity.compose)
            implementation(libs.koin.compose)
            implementation(libs.koin.android)
            implementation(libs.koin.compose.viewmodel)

            api(libs.androidx.camera.core)
            implementation(libs.androidx.camera.camera2)
            implementation(libs.androidx.camera.lifecycle)
            implementation(libs.androidx.camera.view)
            implementation(libs.onnxruntime.android)
        }
        getByName("androidDeviceTest") {
            dependencies {
                implementation(project(":history:android-data"))
                implementation(libs.kotlin.test)
                implementation(libs.junit)
                implementation(libs.androidx.testExt.junit)
                implementation(libs.androidx.test.runner)
            }
        }
        getByName("androidHostTest") {
            dependencies {
                implementation(libs.kotlin.test)
                implementation(libs.junit)
            }
        }
    }
}
