plugins {
    id("agro.kotlin.model")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            api(project(":dose:model"))
            api(project(":rag:model"))
            api(project(":web:model"))
        }
    }
}
