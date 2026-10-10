plugins {
    id("agro.kotlin.model")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
        }
    }
}
