# Ресурсы приложения и общие разрешения — 10.10.2026

## Реализованный срез

- `:core:android`: общий `Context.findActivity()` с защитой от циклов `ContextWrapper`; Kotlin-only `:core` не получает Android API.
- `ResourceOwner` управляет временем жизни SQLite и Ktor-клиентов приложения. Регистрация по identity, освобождение в обратном порядке, повторный `close()` безопасен; ошибка одного release не мешает остальным.
- Провайдеры создают базы истории/замеров и HTTP-клиенты погоды/загрузчика. Четыре production `onClose` удалены из Koin definitions; DI только связывает зависимости.
- `AgroApplicationRuntime` владеет корневым графом и ресурсами. Явное завершение используется для остановки/замены графа и тестов после завершения потребителей; уход со страницы и пересоздание Activity не закрывают общие базы/клиенты. `Application.onTerminate()` не используется. При смерти процесса ресурсы освобождает ОС.
- Неудачный startup освобождает созданный контейнер и ресурсы, сохраняя исходное исключение; чужой уже запущенный Koin-граф не останавливается.
- `:permissions:model/domain/ui-flow`: общие контракты/use cases камеры и геолокации; Android/Compose-host один раз над навигацией. `Activity`, `Context` и launcher не входят в доменные контракты.
- `PermissionSessionViewModel` принадлежит Activity и сохраняет pending-запрос при её пересоздании. Одновременные запросы одного типа объединяются, разных типов выполняются последовательно. Отмена одного ожидающего не запускает второй системный диалог.
- `ScanEntryPoint` и `GreenhouseEntryPoint` используют общий delegate; системный launcher, checks и lifecycle observer находятся в инфраструктуре разрешений.
- COARSE достаточно для погоды; повтор не требует FINE. Постоянный отказ не открывает настройки автоматически: только явное действие пользователя, завершение после background/resume host. Возврат из настроек перечитывает разрешения.
- `PermissionExceptionsResolver` сохраняет coroutine cancellation. `AgroAgentRepositoryImpl.ask()` и его structured `coroutineScope` не изменялись.

## Регрессия при пересоздании Activity

Первый device-прогон обнаружил лишнюю доставку результата: request-history уже записана перед launcher, а `shouldShowRequestPermissionRationale()` ещё возвращает false для незавершённого диалога. Новый delegate ошибочно получал `PERMANENTLY_DENIED`, затем `GRANTED` из callback.

Host-регрессия воспроизвела точную причину: при замене adapter с retained session ожидалось `DENIED`, получено `PERMANENTLY_DENIED`. Исправление сохраняет pending-диалог: промежуточный check не классифицирует его как постоянный отказ, recreated delegate присоединяется к существующему запросу. Окончательный callback читает фактическое разрешение/rationale и завершает session до публикации свежего snapshot. Проверка постоянного отказа после завершённого диалога сохранена.

Device-тест усилен: после recreation до callback не должно быть доставленных результатов; после callback — ровно один результат и один launcher за весь сценарий.

## Сборка и host-тесты

```text
./gradlew.bat :core:android:testAndroidHostTest :permissions:domain:jvmTest :permissions:ui-flow:testAndroidHostTest :greenhouse:android-data:testAndroidHostTest :history:android-data:testAndroidHostTest :shared:testAndroidHostTest :androidApp:testDebugUnitTest :androidApp:assembleDebug :androidApp:lintDebug :shared:assembleAndroidDeviceTest :permissions:domain:compileCommonMainKotlinMetadata :shared:compileCommonMainKotlinMetadata --continue --console=plain
```

Итог после исправления: **BUILD SUCCESSFUL**, APK/lint/test APK/common metadata прошли. Последние XML адресного набора: **128 passed / 0 failures / 0 errors / 0 skipped**; неизменённые задачи Gradle могут быть `UP-TO-DATE`. Это не полный прогон всех модулей приложения.

| Модуль | Прошли |
|---|---:|
| `core:android` — resources/Context | 21 |
| `permissions:domain` — policy/DI/cancellation | 18 |
| `permissions:ui-flow` — Android adapter/retained session | 23 |
| `greenhouse:android-data` — location/SQLite/ownership | 15 |
| `history:android-data` — SQLite/JPEG/ownership | 18 |
| `shared` — загрузчик/реальный CIO client ownership | 25 |
| `androidApp` — runtime/rollback/погодный client | 8 |

SQLite ownership-тесты используют реальную базу Robolectric: закрытие DI не закрывает её, явное завершение owner закрывает handle. HTTP ownership-тесты создают настоящий CIO client, проверяют прежние timeouts и завершение client/engine jobs, без сетевых запросов. Runtime-тесты покрывают startup failure, чужой global graph, повторное закрытие и освобождение ресурсов при ошибке cleanup.

Host XML: `build/test-results/testAndroidHostTest`, domain — `build/test-results/jvmTest`, app — `build/test-results/testDebugUnitTest`. APK: `androidApp/build/outputs/apk/debug/androidApp-debug.apk`; test APK: `shared/build/outputs/apk/androidTest/shared-androidTest.apk`.

## Device-проверка — POCO F3 / Android 13

Выполнены восемь `PermissionHostIntegrationDeviceTest` для настоящих Compose host/delegate/use cases/ActivityStore и минимальной навигации. Test-only ActivityResultRegistry/Context заменяют OS dialogs и выдачу разрешений; фикстуры исполняются в отдельном test APK, не меняют данные и разрешения пользовательского приложения.

Покрываемые сценарии: grant/denial; manual request во время initialization; два delegate и уход/возврат; pending request при recreation; grant/revocation при resume; manual refresh без повторной доставки snapshot; COARSE-only; постоянный отказ и явный возврат из настроек.

```text
adb -s ecbef39a install -r -t shared/build/outputs/apk/androidTest/shared-androidTest.apk
adb -s ecbef39a shell am instrument -w -e class link.agroculturescare.permissions.PermissionHostIntegrationDeviceTest,link.agroculturescare.navigation.AgroSearchNavigationDeviceTest,link.agroculturescare.navigation.HistoryRecommendationsNavigationDeviceTest,link.agroculturescare.navigation.GreenhouseTabNavigationDeviceTest,link.agroculturescare.greenhouse.GreenhouseScreenRenderingDeviceTest link.agroculturescare.shared.test/androidx.test.runner.AndroidJUnitRunner
```

Итоговый совместный прогон: **OK (15 tests)**, 29,801 секунды, без failures:

| Тест | Прошли |
|---|---:|
| `PermissionHostIntegrationDeviceTest` | 8 |
| `AgroSearchNavigationDeviceTest` | 3 |
| `HistoryRecommendationsNavigationDeviceTest` | 2 |
| `GreenhouseTabNavigationDeviceTest` | 1 |
| `GreenhouseScreenRenderingDeviceTest` | 1 |

Сначала повтор был заблокирован защищённым keyguard: Activity не возвращалась в RESUMED, Compose hierarchy была недоступна. После разблокировки permission-набор прошёл. Совместный запуск затем выявил загрязнение Koin-контекста новой тестовой Activity: последующие navigation/rendering fixtures не находили свои ViewModel. Изолированные прогоны 8/8 и 7/7 подтвердили зависимость от порядка. Новая fixture переведена на test-owned `koinApplication` + `KoinIsolatedContext`, закрытие после ActivityScenario; каждый сценарий проверяет неизменность `GlobalContext`. После пересборки test APK общий прогон 15/15 прошёл. Production-граф ради тестов не менялся.

Прямой `am instrument` выводит итог JUnit в терминал; Gradle connected XML этим способом не обновляется.

AGP connected task с `--serial ecbef39a` падает до instrumentation в `DeviceProviderInstrumentTestTask.getFilteredDevices` (`ImmutableCollection.remove`). Прямой ADB runner запускает instrumentation и позволяет обойти этот сбой runner.

## Обычное приложение — финальный APK

```text
adb -s ecbef39a install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
adb -s ecbef39a shell am force-stop link.agroculturescare
adb -s ecbef39a shell am start -W -n link.agroculturescare/.MainActivity
```

Установка успешна, модели/данные сохранены. На разблокированном телефоне проверены:

- Холодный запуск, живое CameraX-превью и кнопка анализа, без повторной выдачи уже имеющегося camera permission.
- Переход камера → участок → история → участок. Существующие записи истории с thumbnails остались; reject-карточки показывают подсказку без процента и названия модели.
- Участок получил реальную погоду: **15,9 °C / 58% RH**, Каменское; координаты телефона и прогноз отображаются. Package runtime permissions: CAMERA=true, COARSE=true, FINE=false у основного пользователя.
- График содержит сохранённые точки от 09.10 и новые от 10.10. База не закрылась при переходах вкладок.
- Открытие настоящих системных настроек приложения через ADB и возврат кнопкой Back на участок без изменения разрешений: погода/график остались доступны, приложение вернулось без ошибки. Это не цикл permanent denial → кнопка приложения → изменение разрешения.

PNG/XML: approved temp directory `C:\Users\vfree\AppData\Local\Temp\opencode` и `/sdcard/AgroAI/diagnostics/`, префикс `permissions_20261010_`; ключевые снимки `camera`, `weather`, `history`, `plot_return`, `settings_return`.

## Границы

- Финальная обычная сборка проверена с ранее выданными CAMERA/COARSE. Новый настоящий permission dialog, permanent denial и изменение grants в системных настройках вручную в этом срезе не проверялись; соответствующие ветки проверены device fixtures.
- Activity recreation не доказывает восстановление pending-запроса после смерти процесса.
- Проверена common metadata; iOS native build/runtime на Windows не запускались.
- Большие скачивания, новый физический лист → полный ответ Gemma и полевая точность модели в этом инфраструктурном срезе не проверялись.
- Предыдущие UI/история/погода и результаты другого набора: [проверка 09.10.2026](verification-2026-10-09.md).

## Последующий срез: ошибки поиска препаратов и scroll

После проверки exceptions доработаны network source/resolver поиска и локализованный UI feedback. HTTP error body больше не превращается в пустую выдачу; transport/body-read timeout различаются. Кнопки остаются в layout во время запроса, transient feedback добавляется после стабильного содержимого. Автоматической прокрутки к ошибке нет.

Адресные host XML: **83 passed / 0 failures / 0 errors / 0 skipped** — web/domain 32, ui-core 23, Diagnosis UI 28. Более ранние 128 и 546 относятся к другим наборам, не являются суммой этого прогона.

Сборка/lint/common metadata и все использованные test APK прошли. На POCO F3 через прямой `am instrument` выполнены:

| Набор | Прошли |
|---|---:|
| shared: новая проверка scroll/connection/HTTP 503 | 2 |
| shared: permissions | 8 |
| shared: поиск/история/участок/navigation/rendering | 7 |
| scan: analyzer/history/thumbnail | 22 |
| Agent ViewModel | 1 |
| Diagnosis ViewModel | 2 |
| Web production DI с MockEngine | 1 |
| **Итого** | **43** |

Геометрия реального `DiagnosisScreen` с длинным восстановленным ответом: scroll **7746 px**, bounds кнопки **[44, 2047, 1036, 2190]** до нажатия, во время busy и после network/server failure — одинаковые. Ошибка не сдвигает viewport; текст и действия проверяются после явной пользовательской прокрутки к feedback. Тесты проверяют разные title/description, сохранённый диагноз, отсутствие ложного no-products результата и точный запрос retry.

Дополнительный Diagnosis device-прогон сначала выявил гонку state readiness/action guard и timeout следующего шага. После исправления и четырёх детерминированных host-регрессий прежние device-тесты прошли **2/2** без увеличения их timeout; shared-набор повторно прошёл **17/17**.

```text
adb -s ecbef39a shell am instrument -w -e class link.agroculturescare.diagnosis.DiagnosisProductFailureScrollDeviceTest,link.agroculturescare.permissions.PermissionHostIntegrationDeviceTest,link.agroculturescare.navigation.AgroSearchNavigationDeviceTest,link.agroculturescare.navigation.HistoryRecommendationsNavigationDeviceTest,link.agroculturescare.navigation.GreenhouseTabNavigationDeviceTest,link.agroculturescare.greenhouse.GreenhouseScreenRenderingDeviceTest link.agroculturescare.shared.test/androidx.test.runner.AndroidJUnitRunner
adb -s ecbef39a shell am instrument -w -e class link.agroculturescare.scan.AgroImageAnalyzerHistoryDeviceTest,link.agroculturescare.scan.ObservationThumbnailEncoderDeviceTest link.agroculturescare.scan.test/androidx.test.runner.AndroidJUnitRunner
adb -s ecbef39a shell am instrument -w -e class link.agroculturescare.agent.AgentViewModelDeviceTest link.agroculturescare.agent.ui_flow.test/androidx.test.runner.AndroidJUnitRunner
adb -s ecbef39a shell am instrument -w -e class link.agroculturescare.diagnosis.DiagnosisViewModelDeviceTest link.agroculturescare.diagnosis.ui_flow.test/androidx.test.runner.AndroidJUnitRunner
adb -s ecbef39a shell am instrument -w -e class link.agroculturescare.WebSearchRepositoryDeviceTest link.agroculturescare.web.domain.test/androidx.test.runner.AndroidJUnitRunner
```

Установлен финальный app APK через `adb install -r`, холодный запуск показал проверку имеющихся моделей. Ошибки сети/503 в UI проверены управляемыми device-фикстурами, HTTP-классификация — production DI/MockEngine; настоящие сетевые интерфейсы телефона не отключались, новый полный ответ Gemma не запускался. [Подробный контракт ошибок](../../error-handling.md).
