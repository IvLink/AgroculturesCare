plugins { id("agro.kotlin.model") }

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":history:model"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.datetime)
            implementation(libs.koin.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
