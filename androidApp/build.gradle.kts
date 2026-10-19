import java.util.Properties

plugins {
    id("agro.android.application")
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.googleServices) apply false
}

val firebaseConfigured = file("google-services.json").isFile
if (firebaseConfigured) apply(plugin = "com.google.gms.google-services")

dependencies {
    implementation(project(":agent:domain"))
    implementation(project(":agent:ui-flow"))
    implementation(project(":core"))
    implementation(project(":core:android"))
    implementation(project(":diagnosis:domain"))
    implementation(project(":diagnosis:ui-flow"))
    implementation(project(":dose:domain"))
    implementation(project(":greenhouse:domain"))
    implementation(project(":greenhouse:android-data"))
    implementation(project(":greenhouse:ui-flow"))
    implementation(project(":history:domain"))
    implementation(project(":history:android-data"))
    implementation(project(":history:ui-flow"))
    implementation(project(":permissions:domain"))
    implementation(project(":permissions:ui-flow"))
    implementation(project(":rag:domain"))
    implementation(project(":scan"))
    implementation(project(":shared"))
    implementation(project(":ui-core"))
    implementation(project(":web:domain"))
    implementation(project(":web:model"))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    // AgroViewModel живёт в :shared, но её базовый тип нужен и здесь — на by viewModel<AgroViewModel>().
    implementation(libs.androidx.lifecycle.viewmodelCompose)
    implementation(libs.koin.android)
    implementation(libs.ktor.client.cio)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.installations)
    implementation(libs.kotlinx.coroutines.playServices)
    implementation(libs.androidx.work.runtime)

    implementation(libs.compose.uiToolingPreview)
    debugImplementation(libs.compose.uiTooling)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
}

/*
 * SERPER_API_KEY читается из local.properties (не в git, см. .gitignore) — секрет для webSearch
 * (Serper.dev), передаётся в приложение через BuildConfig, а не хардкодится в исходниках.
 * Отсутствие ключа — не ошибка сборки: пустая строка приводит к понятному сбою на первом реальном
 * вызове webSearch (см. WebSearchRepository), а не роняет компиляцию для тех, кто его не настроил.
 */
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.reader(Charsets.UTF_8).use { load(it) }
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
val openWeatherKey: String = localProperties.getProperty("OPENWEATHER_API_KEY")?.trim().orEmpty()
val siteApiBaseUrl: String = providers.gradleProperty("siteApiBaseUrl").orNull
    ?: localProperties.getProperty("GREENHOUSE_API_BASE_URL")?.trim() ?: "http://127.0.0.1:8000"
val siteZoneId: String = localProperties.getProperty("GREENHOUSE_ZONE_ID")?.trim() ?: "zone-1"
val siteSource = providers.gradleProperty("siteSource").orNull ?: localProperties.getProperty("GREENHOUSE_SOURCE") ?: "simulator"
require(siteSource in setOf("simulator", "device", "fixture")) { "siteSource must be simulator, device or fixture" }
val siteBoardId = providers.gradleProperty("siteBoardId").orNull ?: localProperties.getProperty("GREENHOUSE_BOARD_ID") ?: ""

fun String.buildConfigLiteral() = "\"${replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")}\""

android {
    namespace = "link.agroculturescare"

    defaultConfig {
        applicationId = "link.agroculturescare"
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "SERPER_API_KEY", "\"$serperApiKey\"")
        buildConfigField("String", "RERANK_MODE", "\"$rerankMode\"")
        buildConfigField("String", "LLM_BACKEND", "\"$llmBackend\"")
        buildConfigField("String", "OPENWEATHER_API_KEY", "\"\"")
        buildConfigField("String", "GREENHOUSE_API_BASE_URL", "\"\"")
        buildConfigField("String", "GREENHOUSE_ZONE_ID", siteZoneId.buildConfigLiteral())
        buildConfigField("String", "GREENHOUSE_SOURCE", siteSource.buildConfigLiteral())
        buildConfigField("String", "GREENHOUSE_BOARD_ID", siteBoardId.buildConfigLiteral())
        buildConfigField("Boolean", "FIREBASE_CONFIGURED", firebaseConfigured.toString())
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        debug {
            buildConfigField("String", "OPENWEATHER_API_KEY", openWeatherKey.buildConfigLiteral())
            buildConfigField("String", "GREENHOUSE_API_BASE_URL", siteApiBaseUrl.buildConfigLiteral())
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}
