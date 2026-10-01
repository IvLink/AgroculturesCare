plugins {
    id("agro.kotlin.android.tests")
}

kotlin {
    sourceSets {
        androidMain.dependencies {
            api(project(":diagnosis:model"))
            implementation(project(":dose:domain"))
            implementation(project(":rag:domain"))
            implementation(project(":web:domain"))
            implementation(libs.koin.core)
            implementation(libs.kotlinx.coroutines.core)
        }
        getByName("androidHostTest") {
            dependencies {
                implementation(libs.kotlin.test)
                implementation(libs.junit)
            }
        }
    }
}
