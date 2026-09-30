plugins {
    id("agro.kotlin.android.tests")
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    sourceSets {
        androidMain.dependencies {
            api(project(":agent:model"))
            api(project(":dose:model"))
            api(project(":rag:model"))
            api(project(":web:model"))
            implementation(project(":dose:domain"))
            implementation(project(":dose:formatting"))
            implementation(project(":rag:domain"))
            implementation(project(":web:domain"))
            implementation(libs.koin.core)
            implementation(libs.koog.agents)
            implementation(libs.kotlinx.serialization.json)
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
