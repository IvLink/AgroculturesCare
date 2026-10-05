plugins {
    id("agro.kotlin.android.tests")
}

kotlin {
    sourceSets {
        androidMain.dependencies {
            api(project(":monitor:model"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.contentNegotiation)
            implementation(libs.ktor.serialization.kotlinxJson)
            implementation(libs.koin.core)
        }
        getByName("androidHostTest") {
            dependencies {
                implementation(libs.kotlin.test)
                implementation(libs.junit)
                implementation(libs.ktor.client.mock)
            }
        }
    }
}
