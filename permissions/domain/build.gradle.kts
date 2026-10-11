plugins { id("agro.kotlin.model") }

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":permissions:model"))
            implementation(libs.koin.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
