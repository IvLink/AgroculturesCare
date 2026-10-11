plugins { id("agro.kotlin.android.tests") }

kotlin {
    sourceSets {
        androidMain.dependencies {
            api(project(":history:domain"))
            implementation(project(":core:android"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.koin.android)
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.junit)
            implementation(libs.robolectric)
            implementation(libs.kotlinx.coroutines.test)
        }
        getByName("androidDeviceTest").dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.junit)
            implementation(libs.androidx.testExt.junit)
            implementation(libs.androidx.test.runner)
        }
    }
}
