import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}
dependencies {
    implementation(project(":core"))
    implementation(project(":scan"))
    implementation(project(":shared"))
    implementation(project(":web:domain"))
    implementation(project(":web:model"))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    // AgroViewModel живёт в :shared, но её базовый тип нужен и здесь — на by viewModel<AgroViewModel>().
    implementation(libs.androidx.lifecycle.viewmodelCompose)
    implementation(libs.koin.android)

    implementation(libs.compose.uiToolingPreview)
    debugImplementation(libs.compose.uiTooling)
}

/*
 * SERPER_API_KEY читается из local.properties (не в git, см. .gitignore) — секрет для webSearch
 * (Serper.dev), передаётся в приложение через BuildConfig, а не хардкодится в исходниках.
 * Отсутствие ключа — не ошибка сборки: пустая строка приводит к понятному сбою на первом реальном
 * вызове webSearch (см. WebSearchRepository), а не роняет компиляцию для тех, кто его не настроил.
 */
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val serperApiKey: String = localProperties.getProperty("SERPER_API_KEY") ?: ""

/*
 * RERANK_MODE — переключатель cross-encoder'а, оттуда же. Значения: AUTO (по объёму памяти
 * устройства), ON, OFF. По умолчанию OFF.
 *
 * Здесь, а не в настройках приложения, потому что менять его приходится не пользователю, а нам —
 * при замерах. Экрана настроек в приложении нет, и заводить его ради одного отладочного флага
 * значило бы делать UI ради флага.
 */
val rerankMode: String = localProperties.getProperty("RERANK_MODE") ?: "OFF"

/*
 * LLM_BACKEND — на чём исполнять Gemma: AUTO, CPU или GPU. По умолчанию AUTO: GPU там, где есть
 * пригодный OpenCL, иначе CPU.
 *
 * Тоже из local.properties, и по той же причине, что RERANK_MODE: доступность GPU зависит от
 * устройства (ml_drift нужен OpenCL или Vulkan, в эмуляторе их в гостевой системе нет), поэтому
 * бэкенд — вход сборки, а не константа в коде.
 */
val llmBackend: String = localProperties.getProperty("LLM_BACKEND") ?: "AUTO"

android {
    namespace = "link.agroculturescare"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "link.agroculturescare"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "SERPER_API_KEY", "\"$serperApiKey\"")
        buildConfigField("String", "RERANK_MODE", "\"$rerankMode\"")
        buildConfigField("String", "LLM_BACKEND", "\"$llmBackend\"")
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}
