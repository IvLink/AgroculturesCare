plugins {
    id("agro.kotlin.android.tests")
}

kotlin {
    sourceSets {
        androidMain.dependencies {
            api(project(":greenhouse:domain"))
            implementation(project(":core:android"))
            implementation(libs.androidx.core.ktx)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.koin.android)
        }
        getByName("androidDeviceTest").dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.junit)
            implementation(libs.androidx.testExt.junit)
            implementation(libs.androidx.test.runner)
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.junit)
            implementation(libs.robolectric)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
