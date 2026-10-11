import java.util.Properties

/*
 * Тот же ключ, что и у приложения (см. androidApp/build.gradle.kts), но приложение получает его
 * через BuildConfig, а инструментированным тестам этот BuildConfig недоступен — тестовый APK
 * собирается из :shared. Поэтому ключ уезжает в тесты аргументом инструментации: иначе его
 * приходится каждый раз передавать руками через `-e serperApiKey ...`, и любой прогон без этого
 * молча остаётся без webSearch.
 */
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val serperApiKey: String = localProperties.getProperty("SERPER_API_KEY") ?: ""

/** Переключатель cross-encoder'а — тот же, что читает androidApp (см. его build.gradle.kts). */
val rerankMode: String = localProperties.getProperty("RERANK_MODE") ?: "OFF"

/** Бэкенд Gemma (CPU/GPU) — тот же, что читает androidApp. */
val llmBackend: String = localProperties.getProperty("LLM_BACKEND") ?: "AUTO"

/*
 * Кладёт SERPER_API_KEY в исходники инструментированных тестов.
 *
 * Без этого ключ приходилось передавать руками (`-e serperApiKey ...`), и прогон без него молча
 * проходил с двумя инструментами вместо трёх — то есть выглядел успешным, проверяя не то
 * (поймано вживую). Ключ и так уже попадает в отладочный APK приложения через BuildConfig
 * (androidApp), так что это не новый уровень доступа к секрету, а тот же — для тестового APK.
 */
val generateTestSecrets by tasks.registering {
    val key = serperApiKey
    val rerank = rerankMode
    val backend = llmBackend
    /*
     * Значения — входы задачи, иначе Gradle считает её актуальной по одному наличию выходного
     * файла: правка local.properties не перегенерировала бы TestSecrets, и прогон молча шёл бы со
     * старым бэкендом (поймано вживую при переключении GPU -> CPU).
     */
    inputs.property("serperApiKey", key)
    inputs.property("rerankMode", rerank)
    inputs.property("llmBackend", backend)
    val outputDir = layout.buildDirectory.dir("generated/testSecrets")
    outputs.dir(outputDir)
    doLast {
        val file = outputDir.get().asFile.resolve("link/agroculturescare/TestSecrets.kt")
        file.parentFile.mkdirs()
        file.writeText(
            """
            package link.agroculturescare

            /** Сгенерировано из local.properties (см. generateTestSecrets в shared/build.gradle.kts). */
            internal const val SERPER_API_KEY: String = "$key"

            /**
             * Тот же RERANK_MODE, что получает приложение. Без него инструментированные тесты
             * собирали бы граф с RerankMode.AUTO и на просторном эмуляторе гоняли конфигурацию,
             * которой в приложении нет.
             */
            internal const val RERANK_MODE: String = "$rerank"

            /**
             * Бэкенд Gemma из local.properties (LLM_BACKEND). Тестам он нужен по той же причине,
             * что и RERANK_MODE: иначе переключение на GPU меняло бы приложение, но не прогон, и
             * «зелёные тесты на GPU» на деле остались бы прогоном на CPU.
             */
            internal const val LLM_BACKEND: String = "$backend"
            """.trimIndent() + "\n"
        )
    }
}

/*
 * Чтобы IDE не подчёркивала импорт SERPER_API_KEY красным: без этого файл появляется только при
 * сборке, а на синхронизации Gradle его ещё нет, и Android Studio не может разрешить ссылку
 * (сама сборка при этом проходит).
 */
tasks.matching { it.name == "prepareKotlinIdeaImport" }.configureEach {
    dependsOn(generateTestSecrets)
}

plugins {
    id("agro.kotlin.kmp.library")
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

compose.resources {
    packageOfResClass = "link.agroculturescare.navigation.resources"
    generateResClass = always
}

kotlin {
    listOf(
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }
    
    android {
       androidResources {
           enable = true
       }
       withHostTest {
           isIncludeAndroidResources = true
       }
       withDeviceTestBuilder {
           sourceSetTreeName = "test"
       }.configure {
           instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
           /*
            * Работает только когда тесты запускает сам Gradle (connectedAndroidDeviceTest).
            * При ручном `adb shell am instrument` этот аргумент НЕ передаётся — проверено, тест
            * тогда молча остаётся без webSearch. Поэтому основной механизм — сгенерированная
            * константа (см. generateTestSecrets ниже), а это просто удобство для Gradle-пути.
            */
           instrumentationRunnerArguments.put("serperApiKey", serperApiKey)
       }
    }
    
    sourceSets {
        androidMain.dependencies {
            implementation(project(":core:android"))
            implementation(project(":permissions:ui-flow"))
            implementation(project(":scan"))
            implementation(libs.koin.compose)
            implementation(libs.koin.android)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.cio)
            implementation(libs.compose.uiToolingPreview)
            implementation(libs.compose.uiTooling)
        }
        commonMain.dependencies {
            implementation(libs.androidx.navigation.compose)
            api(project(":agent:ui-flow"))
            api(project(":diagnosis:ui-flow"))
            api(project(":greenhouse:ui-flow"))
            api(project(":history:ui-flow"))
            implementation(project(":ui-core"))
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.uiToolingPreview)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.junit)
            implementation(libs.robolectric)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
        getByName("androidDeviceTest") {
            kotlin.srcDir(generateTestSecrets)
            dependencies {
                implementation(project(":agent:domain"))
                implementation(project(":diagnosis:domain"))
                implementation(project(":dose:domain"))
                implementation(project(":dose:formatting"))
                implementation(project(":permissions:domain"))
                implementation(project(":rag:domain"))
                implementation(project(":vectorstore"))
                implementation(project(":web:domain"))
                implementation(libs.koog.agents)
                implementation(libs.koin.core)
                implementation(libs.koin.compose.viewmodel)
                implementation(libs.kotlin.test)
                implementation(libs.junit)
                implementation(libs.androidx.testExt.junit)
                implementation(libs.androidx.test.runner)
                implementation(libs.androidx.lifecycle.viewmodelSavedstate)
                implementation(libs.compose.uiTestJunit4)
                implementation(libs.androidx.activity.compose)
                // Остались только прямые вызовы ONNX/LiteRT-LM в instrumented probes.
                implementation(libs.onnxruntime.android)
                implementation(libs.litertlm.android)
                // AgentEvalTest собирает собственный HTTP-клиент только внутри instrumented tests.
                implementation(libs.ktor.client.core)
                implementation(libs.ktor.client.cio)
                implementation(libs.ktor.client.contentNegotiation)
                implementation(libs.ktor.serialization.kotlinxJson)
            }
        }
    }
}

dependencies {
    androidRuntimeClasspath(libs.compose.uiTooling)
}
