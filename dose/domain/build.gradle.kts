plugins {
    id("agro.kotlin.kmp.library")
    id("agro.kotlin.android.tests")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            api(project(":dose:model"))
            implementation(libs.koin.core)
            implementation(libs.kotlinx.coroutines.core)
        }
        getByName("androidHostTest") {
            dependencies {
                implementation(libs.kotlin.test)
                implementation(libs.junit)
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
