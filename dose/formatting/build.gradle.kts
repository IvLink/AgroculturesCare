plugins {
    id("agro.kotlin.android.tests")
}

kotlin {
    sourceSets {
        androidMain.dependencies {
            api(project(":dose:model"))
        }
        getByName("androidHostTest") {
            dependencies {
                implementation(libs.kotlin.test)
                implementation(libs.junit)
            }
        }
    }
}
