# План рефакторинга: фичи, flow и DI

**Статус:** этап 1 и перенос `web`/`dose`/RAG/Agent/Diagnosis в Gradle-модули выполнены; навигация и flow-scoped владельцы ViewModel ещё впереди.
**Ветка:** `refactor/feature-flow-modules` от `ba49254`.
**Граница задачи:** архитектурное разбиение без смены алгоритмов RAG/CV, UI-сценария и контрактов моделей. Доставку моделей из R2 делаем после этого рефакторинга, перед Raspberry Pi; обучаемый `warning` — после накопления размеченных полевых фото.

**Чекпоинт этапа 1 (29.09.2026):** контракт `diagnosis/model/DiagnosisUseCases.kt`, ленивый KoinComponent `diagnosis/domain/DiagnosisUseCasesImpl.kt` и `diagnosis/di/DiagnosisModule.kt` пока находятся в Android source set `:shared`. В `UiModule` четыре лямбды заменены одним `get<DiagnosisUseCases>()`; `AgroApplication.appComponent` регистрирует модуль в алфавитном порядке. ViewModel по-прежнему читает свойство на `Dispatchers.Default`, а не на Main; её `SavedStateHandle`, шаги RAG/товаров/дозы и обработка ошибок не менялись. Host-тест с настоящим UseCase дозы проверяет, что создание агрегата/расчёт не запрашивают тяжёлые E5/Gemma/web. `:shared:testAndroidHostTest`, `:shared:assembleAndroidDeviceTest`, `:androidApp:assembleDebug`, `:androidApp:lintDebug` прошли. Обновлённый `AppWiringTest` компилируется, но полный runtime-прогон с Gemma на эмуляторе не проводился: там не установлены тяжёлые модели. Дальше после выноса web/dose — перенос RAG.

**Дополнение к этапу 1:** `AgentUseCases` (`prepare`, `ask`) добавлен рядом с моделью агента, `AgentUseCasesImpl : KoinComponent` с `by inject` зарегистрирован в существующем `agentModule`. `AgentViewModel` получает один агрегат и отдельный `AgentProgressReader`; лямбд-провайдеров в `UiModule` для двух этих flow больше нет. Koin host-тест проверил, что `ask` и `prepare` разрешаются независимо и только при обращении. Сборка APK/host-тесты/lint прошли. Пользователь создал AVD `Pixel_10a` (API 37.1, x86_64): на **эмуляторе** запущены `AgentViewModelDeviceTest` и `DiagnosisViewModelDeviceTest` (по 1/1). Fakes вместо Gemma/E5/HTTP проверили запрет разрешения use case на Main, точные аргументы и видимые состояния шага; это не live-интеграция с установленными моделями. Обязательные для рефакторинга проверки проводить на эмуляторе, не POCO F3.

**Чекпоинт переноса web (29.09.2026):** пользователь выбрал web первым. В `:web:model` (KMP `commonMain`) перенесены `SearchWebParams`, `WebSearchResult`, `SerperConfig`; в Android-only `:web:domain` — Ktor CIO/Serper Shopping, remote-модели с сериализацией, repository, use case и прежний `webSearchModule` (без изменения пакетов или контракта HTTP). `:shared` временно зависит от обеих web-частей, поскольку agent/diagnosis ещё живут там; сам web зависит только от `:web:model` и `:core`. `androidApp/ConfigModule` по-прежнему поставляет API key, а app явно зависит от web-модулей для конфигурации/DI. Ktor-зависимости удалены из `shared.androidMain`, но оставлены в `shared.androidDeviceTest`, где их напрямую использует `AgentEvalTest`. Все 8 offline host-тестов перенесены в `:web:domain:testAndroidHostTest` и прошли; web device suite на эмуляторе — offline MockEngine 1 pass, live Serper 1 skip без явного ключа. `:shared:testAndroidHostTest`, сборка test APK, `:androidApp:assembleDebug` и lint прошли; два адресных ViewModel device-теста на эмуляторе остались зелёными. iOS сборка недоступна на Windows; web:model имеет iOS targets и не содержит Android/Ktor кода. Коммит `f40c532`.

**Чекпоинт переноса dose (29.09.2026):** `CalculateDoseParams`/`DoseCalculation` переехали в KMP `:dose:model`; `CalculateDoseUseCase` с валидацией/арифметикой и прежний `doseModule` — в KMP `:dose:domain` (`commonMain`, зависит только от :core и :dose:model). `shared.androidMain` и `androidApp` явно подключают нужные модули; Koin-root по-прежнему один. `DoseFormatting.kt` **осознанно остаётся** в presentation части `:shared`: одну русскую строку результата используют диагноз и инструмент агента, UI-форматирование не относится к domain. 8 прежних host-тестов перенесены в :dose:domain и прошли; новый Koin device-тест на Pixel_10a (эмулятор) прошёл 1/1, два фейковых ViewModel-flow теста в :shared остались зелёными 2/2, formatter зафиксирован отдельным host-тестом. `:shared:testAndroidHostTest`, сборка shared test APK, debug APK и lint прошли. На Windows iOS-компиляция не запускается; Android-функциональность расчёта не менялась. Следующий вертикальный срез — RAG.

**Gradle-чекпоинт (29.09.2026):** `build-logic` содержит convention plugins для Kotlin-only KMP-модели (JVM + iOS), Android-only KMP-библиотеки, Android+iOS KMP-библиотеки, Android app, обычной Android library и общих Android host/device tests. Оба `:model` больше не применяют Android-плагин; JVM-варианты успешно разрешаются `:dose:domain`, `:web:domain`, `:shared` и приложением, iOS targets остаются в графе. Общие compileSdk/minSdk и JVM/Java target 17 вынесены из build scripts в conventions; JVM-байткод модели дозы имеет class-file version 61. `androidApp` и `vectorstore` сохраняют явный Kotlin Android plugin из-за ObjectBox/kapt и текущего project-wide opt-out из AGP 9 built-in Kotlin; параллельное обновление AGP до 9.3.3 сохранено. После изменений прошли `:dose:domain:testAndroidHostTest`, `:web:domain:testAndroidHostTest`, `:shared:testAndroidHostTest`, `:scan:testAndroidHostTest`, `:androidApp:assembleDebug`, `:androidApp:lintDebug`, сборки трёх test APK и commonMain metadata; `iosArm64CompileKlibraries` в dose:domain разрешает iOS-вариант dose:model. На Pixel_10a заново прошли dose DI 1/1, web DI/MockEngine 1/1 и два ViewModel-flow 2/2. На Windows нативная iOS-компиляция недоступна.

**Чекпоинт переноса RAG (30.09.2026):** `:rag:model` — Kotlin-only KMP (JVM/iOS) с неизменными пакетами/контрактами ответа и фрагментов; `:rag:domain` — Android-only KMP с UseCase, репозиторием, retrieval, Markdown-загрузчиком и `bolezni-tomat.md`, E5/tokenizer, reranker, единственным Koin-синглтоном Gemma и зависимостью от `:vectorstore`. Игнорируемый Git `tokenizer.json` перенесён локально в assets нового domain-модуля; при чистой установке его нужно скачать в новый путь из README. Индексная версия и имя marker-файла не менялись, второй движок Gemma не создаётся. `:shared` пока держит agent/diagnosis и их device-пробы, зависит от RAG в одну сторону; `ragRepositoryModule`/`ragDomainModule` доступны для их изолированных тестовых графов. Host-тесты RAG/Markdown/tokenizer переехали, а смешанный `RetrievalTest` остался в :shared из-за общего бюджета инструмента агента. Прошли `:rag:domain:testAndroidHostTest`, `:shared:testAndroidHostTest`, `:scan:testAndroidHostTest`, host-тесты dose/web, `:rag:model:compileCommonMainKotlinMetadata`, debug APK и lint. На Pixel_10a новый RAG DI/asset smoke прошёл 1/1, Agent/Diagnosis ViewModel smoke — 2/2. Эмуляторный smoke не проверяет реальную генерацию Gemma/E5: тяжёлые модели там не установлены; iOS нативно не собирается на Windows.

**Чекпоинт переноса Agent (30.09.2026):** `:agent:model` содержит `AgentUseCases`, параметры, progress reader/state и имена инструментов; Android-only `:agent:domain` — Koog, tools, citations, репозиторий и ленивый aggregate wiring. KMP `:agent:ui-flow` содержит экран/state/actions, `agent.flow.AgentViewModel`, mapper стадии и Koin-регистрацию ViewModel. UI-flow зависит только от model и `:ui-core`, без agent/domain или shared. App собирает domain+UI Koin-модули одной записью. Markdown-рендерер и его тесты вынесены в `:ui-core`; общий текстовый `formatDose` и тест — в Android-only `:dose:formatting`, чтобы tool не зависел от shared или Compose. `:core` переведён в Kotlin-only JVM/iOS KMP: его исходники уже целиком common, а JVM-вариант нужен Kotlin-only agent:model с публичным UseCase-контрактом. Singleton Gemma по-прежнему находится только в RAG. Перенесённые host-тесты Agent, стадии, Markdown и formatter прошли; host-регрессии shared/RAG/web/dose/scan, commonMain metadata Agent, debug APK и lint прошли. На Pixel_10a `AgentViewModelDeviceTest` из нового ui-flow через настоящий Koin UI-модуль прошёл 1/1, Diagnosis smoke — 1/1. Модельные device-пробы пока остаются integration-тестами :shared и компилируются. Владельцем ViewModel пока остаётся Activity; отдельный навигационный EntryPoint/back stack — следующий этап после Diagnosis, а не выполненная часть этого переноса. Полная Koog/Gemma runtime-интеграция на эмуляторе без моделей не запускалась; iOS нативная сборка недоступна на Windows.

**Чекпоинт Diagnosis (01.10.2026):** `:diagnosis:model` содержит контракты шагов и параметры построения товарного запроса; Android-only `:diagnosis:domain` — ленивый агрегат и QueryBuilder за `BuildDiagnosisQueryUseCase`/`BuildProductSearchQueryUseCase`. KMP `:diagnosis:ui-flow` содержит экран, состояние/действия, ViewModel, snapshot и Koin-регистрацию. UI-flow не зависит от domain/shared. Production-зависимости shared на feature-domain удалены; integration-пробы сохраняют их в androidDeviceTest. Snapshot и его ключ сохранены. Host-тесты Diagnosis/Agent/RAG/dose/web/scan/ui-core, commonMain metadata Diagnosis, debug APK и lint прошли. На Pixel_10a Diagnosis 2/2 (шаги через Koin, восстановление документов и отсутствие HTTP при null товарном запросе), Agent 1/1. Реальная Gemma/E5 генерация и нативная iOS-сборка не проверялись. Activity пока остаётся владельцем ViewModel; далее — граница Scan/shared и навигация.

## 1. Что реально происходит сейчас

| Факт | Текущее место | Следствие |
| --- | --- | --- |
| `:shared` держит переключение экранов и iOS-вход; бизнес-фичи вынесены | `shared/src/commonMain`; `agent`, `diagnosis`, `rag`, `web`, `dose`, `ui-core` | Production shared подключает два ui-flow, а domain нужен только integration-пробам. |
| `:scan` уже отдельный Android-only модуль | `scan/`; `scan/build.gradle.kts` содержит `implementation(project(":shared"))` | При переносе экранов из `:shared` легко получить цикл `shared ↔ scan`. Сначала разорвать зависимость, проверить фактические imports. |
| Поисковый RAG вынесен с Markdown assets, E5 и Gemma в отдельные Gradle-модули | `rag/model`, `rag/domain` | Agent и Diagnosis используют его из своих domain. Gemma-синглтон остаётся один. |
| Агент зависит от `SearchKnowledgeUseCase`, `SearchWebUseCase`, `CalculateDoseUseCase` | `agent/di/AgentModule.kt` | Направление зависимостей после разделения: `agent → rag, web, dose`, не наоборот. |
| Пошаговый диагноз отделён от правил построения запросов | `diagnosis/ui-flow`, `diagnosis/model`, `diagnosis/domain` | ViewModel управляет UI/snapshot, QueryBuilder вызывается через domain UseCase. |
| `MainActivity` получает сразу три ViewModel и соединяет `ScanEffect.DiagnoseDisease` с `DiagnosisUIEvent.OnDiagnose` | `androidApp/MainActivity.kt` | Activity знает внутренности разных flow; растёт с каждой фичей. |
| Сейчас настоящего navigation graph нет: `MainScreen` переключает `agentOpen` локальным `remember` | `shared/commonMain/MainScreen.kt`; `gradle/libs.versions.toml` без навигационной библиотеки | Просто перенести `by viewModel()` внутрь Composable недостаточно: с Activity как `ViewModelStoreOwner` lifecycle останется Activity-scoped. Нужны реальные flow-entry и владельцы back stack. |
| Lazy-провайдеры в `UiModule` имеют причину | `prepareKnowledge = { get<...>() }` и т. д.; `DiagnosisViewModel.resolve()` переносит вызов на `Dispatchers.Default` | Немедленное разрешение Gemma/E5 из конструктора ViewModel может заблокировать Main/дать ANR. Убрать **четыре лямбды**, сохранив **ленивость и фон**. |
| `SavedStateHandle`/`DiagnosisSnapshot` переживают убийство процесса, когда пользователь открывает ссылку товара | `DiagnosisViewModel.kt`, `DiagnosisSnapshot.kt` | При смене ViewModel owner нельзя потерять snapshot, документы для шага 2 и восстановление после Chrome/lowmemorykiller. |
| iOS пока использует `MainScreen` как UI-заглушку | `shared/iosMain/MainViewController.kt` | Новые common UI-модули должны оставаться собираемыми для iOS; Android-рантаймы и камера туда не протекают. |

Текущая регистрация DI живёт в `androidApp/AgroApplication.kt` (`appComponent`: `agent`, `config`, `core`, `dose`, `rag`, `scan`, `ui`, `webSearch`). Единственное `startKoin` остаётся там. Модульное разбиение **не** означает запускать отдельный Koin для каждого flow.

## 2. Целевые границы Gradle

Сохраняем `:androidApp` как composition root, `:core` как общий UseCase/ошибки и `:vectorstore` как Android/ObjectBox. **Имя `:shared` оставляем:** после переноса реализации фич оно обозначает небольшой KMP-корень приложения (тема/маршрутизация + iOS UI-вход). «App-shell» здесь только описание ответственности, переименовывать Gradle-модуль ради него не нужно. Общий Markdown-рендерер (`Markdown.kt` используется и агентом, и диагнозом) вынести в маленький KMP `:ui-core`: фичи не должны зависеть от `:shared`, если `:shared` их собирает.

| Фича | Модули и основное содержимое | Границы |
| --- | --- | --- |
| Dose | `:dose:model` — `CalculateDoseParams`, `DoseCalculation`; `:dose:domain` — `CalculateDoseUseCase`, DI | Без UI, сети и RAG. По возможности KMP. Отображаемое `formatDose` — presentation mapping диагноза, не бизнес-правило вычисления. |
| Web | `:web:model` — запрос и результат; `:web:domain` — Serper source/repository/use case/DI | Android-реализация Ktor пока остаётся в `androidMain`; ключ поступает только из app `ConfigModule`. Ни web, ни dose не знают агент/диагноз. |
| RAG | `:rag:model` — `RetrievedDocument`, `KnowledgeAnswer`, params; `:rag:domain` — use cases, порты, индекс/Markdown/embeddings/Gemma/retrieval/reranker, DI | Android implementation зависит от `:vectorstore` и `:core`; common model без Android. `bolezni-tomat.md` и `tokenizer.json` переносятся вместе с загрузчиком, не меняя содержание/индексную версию. Singleton Gemma не дублировать. |
| Agent | `:agent:model` — params/UI-neutral контракты; `:agent:domain` — Koog, tools, citations, progress, repository, DI; `:agent:ui-flow` — Compose UI `commonMain`, ViewModel/EntryPoint `androidMain` | Domain зависит от контрактов/реализаций rag, web, dose только там, где запускает tools. UI-flow видит `AgentUseCases` из model, но не собственный domain. KMP UI на iOS остаётся заглушкой. |
| Diagnosis | `:diagnosis:model` — `DiagnosisUseCases` и типы flow-контракта; `:diagnosis:domain` — `DiagnosisUseCasesImpl`, использование `QueryBuilder` внутри query-building UseCase, DI; `:diagnosis:ui-flow` — screen/state/actions/formatting в `commonMain`, ViewModel/Snapshot/EntryPoint в `androidMain` | `:diagnosis:ui-flow` **не** зависит от `:diagnosis:domain`, только от model-контрактов; модели из `:rag:model`, `:web:model`, `:dose:model` поднимаются как `api` лишь если раскрыты в публичных API. |
| Scan | Сначала существующий `:scan` | Android-only CameraX/ONNX, собственный ViewModel/EntryPoint. Убрать `:scan → :shared`; Scan публикует типизированное событие кандидата, app-shell решает переход в диагноз, не подключая `:diagnosis:domain` в scan. Расщеплять scan на три модуля только если появится реальная потребность. |

Целевой граф (стрелка означает «зависит от»):

```text
androidApp -> shared, scan, diagnosis:{domain,ui-flow},
              agent:{domain,ui-flow}, rag:domain, web:domain, dose:domain, core
shared -> diagnosis:ui-flow, agent:ui-flow, ui-core      [common KMP]
scan -> core, ui-core (если нужен)                       [Android; НЕ -> shared]
diagnosis:ui-flow -> diagnosis:model, rag:model, web:model, dose:model, ui-core
diagnosis:domain -> diagnosis:model, rag:domain/model, web:domain/model, dose:domain/model
agent:ui-flow -> agent:model, ui-core
agent:domain -> agent:model, rag:domain/model, web:domain/model, dose:domain/model
rag:domain -> rag:model, core, vectorstore
web:domain -> web:model, core       dose:domain -> dose:model, core
```

«Отдельный модуль» не означает отсутствие зависимостей вообще: агенту **нужны** контракты RAG/web/dose, а экрану диагноза — их модели. Чистая архитектура здесь означает зависимости в одну сторону, интерфейсы на границе и отсутствие циклов. `:shared` собирает UI-фичи сверху, а они на него не ссылаются; cross-flow переходы связывает корень Android-приложения. Текущую зависимость `:scan → :shared` сначала проверить по реальным imports и удалить/перенести необходимые общие контракты в `:core`/`:ui-core`, затем уже подключать фичи к `:shared`.

Названия модулей в таблице — **целевая** структура по навыкам `logic-module-dependencies` и `logic-domain-structure`; не создавать все пустые проекты одним коммитом. Сначала переносить работающие вертикальные срезы. Если трёхслойность для простого `dose` окажется чистым boilerplate, зафиксировать отдельно по результатам первого среза, не смешивая слои тихо. Подключать Gradle convention plugins после появления повторяющихся build scripts, не раньше. iOS/KMP `commonMain` не должен импортировать `androidMain`, `:vectorstore` или Koog/LiteRT.

## 3. `DiagnosisUseCases` вместо четырёх лямбд

Интерфейс в `:diagnosis:model` — четыре исходных шага и два построителя запросов, все свойства ленивые:

```kotlin
interface DiagnosisUseCases {
    val prepare: UseCase<Unit, Boolean>
    val buildDiagnosisQuery: UseCase<String, String>
    val buildProductQuery: UseCase<BuildProductSearchParams, String?>
    val ask: UseCase<AskKnowledgeParams, KnowledgeAnswer>
    val search: UseCase<SearchWebParams, List<WebSearchResult>>
    val calculate: UseCase<CalculateDoseParams, DoseCalculation>
}
```

`DiagnosisUseCasesImpl : DiagnosisUseCases, KoinComponent` живёт в domain/wiring; `prepare`, `ask`, `search`, `calculate` получают конкретные реализации через `by inject<...>()` по правилу `logic-domain-wiring`. Koin-регистрация одна: `factoryOf(::DiagnosisUseCasesImpl) bind DiagnosisUseCases::class` (если конструктор пуст); feature-UI entry передаёт `useCases = container.useCases` или `get<DiagnosisUseCases>()`. Аналогично для агента — свой `AgentUseCases`, но `AgentProgressReader` остаётся отдельным состоянием событий, а не маскируется под UseCase.

```kotlin
class DiagnosisViewModel(
    private val saved: SavedStateHandle,
    private val useCases: DiagnosisUseCases
) : ViewModel() {
    // ВАЖНО: доступ к useCases.ask/prepare на рабочем dispatcher внутри
    // viewModelScope.launch, а не в конструкторе или на Main во время init.
}
```

`KoinComponent` допускается **только** в агрегате-wiring, не внутри ViewModel, UseCase или репозитория. `by inject` откладывает создание тяжёлой цепочки до обращения к свойству; `resolve()`/`withContext(Dispatchers.Default)` по-прежнему выполняет это обращение вне Main. Даже `PrepareKnowledgeUseCase` тянет E5/индекс: сам факт `viewModel { DiagnosisViewModel(..., get<DiagnosisUseCases>()) }` должен оставаться дешёвым. В тестах — hand-written fake агрегата с четырьмя свойствами и отдельный Koin-test на lazy resolution (конструирование VM не открывает Gemma/E5). Для `getOrThrow()` внутри ViewModel сохранить обработку ошибок/cancellation. Обновить любые аргументы конструктора в существующих host/device тестах, не менять контракт шагов.

Первый срез объединил четыре исходных UseCase. При переносе Diagnosis правила QueryBuilder вынесены за `BuildDiagnosisQueryUseCase` и `BuildProductSearchQueryUseCase`; ViewModel получает только их контракты. RAG остаётся универсальным и не получает правила выбора препарата внутрь себя.

## 4. Владение экраном и переходы между flow

`MainActivity` после миграции: `setContent { AgroAppEntryPoint() }` + базовая настройка окна. Без `DiagnosisViewModel`, `AgentViewModel`, `ScanViewModel`, `ScanAnalyzerFactory` и вручную сшитых `cameraPreview`/`cameraAction`/`cameraFeedback`. Корень отвечает только за top-level destinations и **одно** связывание `scan confirmed disease → diagnosis navigation payload`; ручной ввод с `?` ведёт туда же. Камера/permission/analyzer/crop/RAG/Koog у своих EntryPoint.

- `DiagnosisEntryPoint` владеет `DiagnosisViewModel` и `SavedStateHandle`; `ScanEntryPoint` — `ScanViewModel` и CameraX lifecycle; `AgentEntryPoint` — `AgentViewModel` и agent progress. Внутри entry — `viewModel { ... }`/Koin VM с **flow NavBackStackEntry в качестве ViewModelStoreOwner**, state/actions только в screen. Простое перемещение `by viewModel()` из Activity в Compose с прежним Activity owner **не решает задачу**.
- В текущем проекте нет navigation graph/dependency. Перед выбором NavHost/NavDisplay сделать минимальный KMP/Android/iOS build spike выбранной совместимой библиотеки. Затем зарегистрировать destinations приватными `NavGraphBuilder.<feature>()`, из одного `navigationGraph()`; на destination создавать `DependenciesContainer` из Koin с payload, а не конструировать все зависимости прямо в графе (см. `presentation-flow-navigation`). Не вводить самодельный глобальный EventBus для переходов.
- Навигационный payload от scan — выбранная человеком возможная метка, не «подтверждённый агрономический диагноз». После подтверждения перенести его в diagnosis flow *один раз*. Сейчас `DiagnosisViewModel.diagnose()` игнорирует запрос, если `!knowledgeReady` либо `running` активна: при переносе VM в destination необходимо удержать входящий payload до завершения `prepareKnowledge`, иначе пропадёт первый тап. Проверить duplicate taps, отмену анализа и reset.
- У Agent и Diagnosis сейчас Activity lifetime при переключении `?`. Определить сохранение back stack/restore state так, чтобы переход туда-обратно не обнулял ответ; `DiagnosisSnapshot` должен по-прежнему восстанавливаться после kill процесса в Chrome и сохранять retrieved documents для запроса товара. Показать, как эти владельцы создаются и удаляются, в integration-тесте.
- Не превращать UI-router в общий бизнес ViewModel. Ресурсы экранов — feature-scoped CompositionLocal по навыку `presentation-compose-screens`, общие UI-примитивы — `:ui-core`. `ScanStatus.Healthy/Uncertain/Candidate` и подтверждение RAG сохраняются.

## 5. Очерёдность реализации и доказательства

1. **Зафиксировать baseline.** Текущий commit/граф модулей, точные Gradle-команды и device-функции. Записать, какие тесты нужны на реальном устройстве (Gemma/ONNX/RAG), какие — host. Ни одной новой фичи параллельно.
2. **Малый вертикальный срез DiagnosisUseCases.** Пока в `:shared` завести модельный контракт и KoinComponent-impl в правильных пакетах, заменить четыре провайдера в `DiagnosisViewModel` одним `val useCases`; обновить `UiModule` и тесты. Verify: `:shared:testAndroidHostTest`, сборка device tests и debug APK; Koin graph resolves lazily off Main, ошибка/отмена/снимок/дозировка не изменились. Это самостоятельный checkpoint до переносов файлов.
3. **Web и dose — выполнены отдельными срезами.** Модели/use cases/DI и их тесты перенесены; Serper `BuildConfig` остаётся в app, Ktor CIO/ошибка при отсутствии ключа сохранены. В `appComponent` по одному модулю на фичу, прежних дублирующих определений нет.
4. **RAG и Agent вынесены.** RAG сохраняет Markdown/tokenizer и один Gemma singleton; Agent имеет model/domain/ui-flow и направление `agent → rag/web/dose`, UI → model/ui-core. App собирает один граф. Полные runtime-проверки с установленными моделями остаются частью end-to-end этапа.
5. **Diagnosis и QueryBuilder вынесены; дальше app-shell.** Убрать зависимость `:scan → :shared` до подключения app-shell → scan. Затем flow-entry, навигация и перенос владения ViewModel из Activity. Gradle/Koin и сборка должны оставаться согласованными.
6. **Очистка и end-to-end.** Удалить старые регистрации `uiModule`/дубли ресурсов в shared только после соответствующих миграций; оставить `:shared` как тонкий KMP-корень без реализации бизнес-фич. Прогнать `:shared:testAndroidHostTest`, тесты новых модулей, `:scan:testAndroidHostTest`, `:scan:assembleAndroidDeviceTest`, `:androidApp:assembleDebug :androidApp:lintDebug`; на macOS — iOS-компиляция/симулятор; на POCO F3 — ручной ввод, фото→Candidate→подтверждение→один RAG, Healthy/Uncertain без RAG, восстановление после Chrome, агент, препарат и расчёт. Device-тесты с Gemma запускать по классу/процессу из-за измеренного накопления памяти.

**Готово**, когда Activity ничего не знает о конкретных трёх ViewModel/use cases, в app есть один Koin root, `shared` больше не содержит бизнес-реализации rag/web/dose/agent, Gradle граф ацикличен, тяжёлые ресурсы всё ещё создаются не на Main, iOS UI-заглушка собирается, а прежние телефонные и RAG-сценарии подтверждены тестами и устройством. До согласования плана production-код не менять.
