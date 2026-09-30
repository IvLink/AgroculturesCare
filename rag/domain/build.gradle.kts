plugins {
    id("agro.kotlin.android.tests")
}

kotlin {
    android {
        androidResources {
            enable = true
        }
    }

    sourceSets {
        androidMain.dependencies {
            api(project(":core"))
            api(project(":rag:model"))
            implementation(project(":vectorstore"))
            implementation(libs.koin.core)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.onnxruntime.android)
            implementation(libs.litertlm.android)
        }
        getByName("androidHostTest") {
            dependencies {
                implementation(libs.kotlin.test)
                implementation(libs.junit)
                // Android's host android.jar contains only org.json stubs.
                implementation(libs.json)
            }
        }
        getByName("androidDeviceTest") {
            dependencies {
                implementation(libs.kotlin.test)
                implementation(libs.junit)
                implementation(libs.androidx.testExt.junit)
                implementation(libs.androidx.test.runner)
            }
        }
    }
}
