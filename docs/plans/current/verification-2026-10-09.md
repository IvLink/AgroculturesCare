# Проверка геолокации, UI и SQLite — 09.10.2026

## Проверенный срез

- «Участок»: координаты телефона, приблизительное разрешение, повтор и очистка прежнего места при новом запросе.
- Текущая погода и прогноз разделены, интервалы прогноза — отдельные карточки. Упоминания провайдера и строка «Название в ответе API» удалены из UI.
- Монохромная нижняя навигация, круглая контурная кнопка «?».
- SQLite-история полученных замеров за последние 24 часа. Демо-сценарии и DEVICE разделены; синусоида демо-источника не сохраняется как измерения.
- Robolectric подключён обычными test-only Gradle-зависимостями; init-script для host-тестов не требуется.
- Возврат из настроек обрабатывается по lifecycle текущего экрана, а не graph-owner ViewModel. Legacy location listener дополнен callbacks для Android 10.

## Сборка и host-тесты

```text
./gradlew.bat :androidApp:assembleDebug :androidApp:lintDebug :greenhouse:ui-flow:compileCommonMainKotlinMetadata --continue --console=plain
./gradlew.bat :greenhouse:domain:jvmTest :greenhouse:ui-flow:testAndroidHostTest :greenhouse:android-data:testAndroidHostTest :shared:testAndroidHostTest :shared:assembleAndroidDeviceTest --continue --console=plain
```

APK/lint/common metadata прошли; host-тесты и test APK завершились **BUILD SUCCESSFUL**. Первый объединённый запуск превысил лимит терминала 240 секунд после успешных APK/lint/metadata и domain-тестов. Повтор с кешем завершил остальные проверки.

После найденной на телефоне проблемы с возрастом приблизительного положения повторно выполнены:

```text
./gradlew.bat :greenhouse:android-data:testAndroidHostTest :androidApp:assembleDebug :androidApp:lintDebug --continue --console=plain
```

Результат: **BUILD SUCCESSFUL**. Последние JUnit XML всех проверенных модулей суммарно: **106 прошли / 0 failures / 0 errors / 1 skipped**.

| Модуль | Прошли | Пропущены |
|---|---:|---:|
| `greenhouse:domain` | 46 | 1: opt-in live-probe |
| `greenhouse:ui-flow` | 27 | 0 |
| `greenhouse:android-data` | 12 | 0 |
| `shared` — загрузчик | 21 | 0 |

SQLite-тесты проверяют базу на диске и повторное открытие, границы/удаление старых данных, отсутствие дублей, `null`/ноль и разделение источников/сценариев. Геолокационные тесты проверяют разрешения, выключенные службы, исключение GPS при approximate permission и возраст последнего положения. ViewModel-тесты покрывают отмену/поздние результаты.

APK: `androidApp/build/outputs/apk/debug/androidApp-debug.apk`. Test APK: `shared/build/outputs/apk/androidTest/shared-androidTest.apk`. JUnit XML — в `build/test-results/jvmTest` или `build/test-results/testAndroidHostTest` соответствующего модуля.

## POCO F3 / Android 13 — обычное приложение

Устройство `ecbef39a` подключено, APK установлен через `adb install -r` с сохранением моделей/данных.

1. При открытии «Участка» появился системный location dialog; выбрано **Approximate / While using the app**. В package permissions подтверждены COARSE=true, FINE=false.
2. Геолокация телефона изначально была выключена (`location_mode=0`). Приложение показало недоступное положение и погоду, без подстановки фиксированного места; датчики/график остались доступны.
3. Геолокация включена для проверки. Нажатие «Определить местоположение» получило реальную погоду: **20,9 °C, 46% RH**, место в ответе — «Каменское». Координаты пришли от телефона и отличались от прежней конфигурации Елизаветовки.
4. На скриншоте проверены отдельные прогнозные карточки, монохромные иконки и контурная круглая кнопка «?». Подписи провайдера и строки «Название в ответе API» нет.
5. На устройстве создан `databases/greenhouse-measurements.db`. После `am force-stop`, нового запуска и открытия участка график сохранил раннюю точку **13:55** и добавил новую около **14:00**. После переустановки исправленного APK ранние точки также остались: диапазон **13:55–14:05**.

### Найденная и исправленная проблема

После перезапуска приблизительное положение старше двух минут отбрасывалось, а нового сетевого обновления за 20 секунд не было. `dumpsys location` показывал включённый сетевой provider и сохранённое положение около пяти минут давности. Для погодной секции возраст принятого положения теперь ограничен **15 минутами при COARSE** и **двумя минутами при FINE**, по монотонным часам; будущее время не принимается. Более старое положение требует нового запроса.

Добавлен регрессионный тест с приблизительным положением возрастом пять минут и граничными 15 минутами. После исправления и установки нового APK погода снова загрузилась без выдачи FINE-разрешения; показаны время наблюдения 13:57 и время получения ответа 14:05.

Артефакты PNG/XML: `/sdcard/AgroAI/diagnostics/` и `C:\Users\vfree\AppData\Local\Temp\opencode`, префикс `plot_20261009_`; ключевые снимки: `permission`, `forecast_cards`, `retained_history_ready`, `weather_after_fix`.

## Instrumentation — новая версия

```text
./gradlew.bat :shared:connectedAndroidDeviceTest "-Pandroid.injected.device.serial=ecbef39a" "-Pandroid.testInstrumentationRunnerArguments.class=link.agroculturescare.navigation.GreenhouseTabNavigationDeviceTest,link.agroculturescare.greenhouse.GreenhouseScreenRenderingDeviceTest" --console=plain
```

**2/2 прошли**, BUILD SUCCESSFUL. Rendering-тест исполняет реальные Koin ViewModel/mapper/EntryPoint/screen с фиксированными данными и без запроса location permission; проверяет отображение, действия, ошибку/восстановление и Activity recreation. Navigation-тест проверяет клики shell и восстановление flow-owner с fake entries. Эти тесты не подменяют ручную проверку живой погоды и SQLite обычного приложения.

JUnit XML: `shared/build/outputs/androidTest-results/connected/androidMain/TEST-M2012K11AG - 13-_shared-.xml`.

## Границы

- На устройстве отдельно не проверены выдача точного положения, постоянный отказ и полный цикл изменения разрешения в настройках. Legacy Android 10 listener не запускался на Android 10.
- 24-часовое окно/дедупликация/разделение сценариев проверены host-тестами; на телефоне проверено фактическое накопление и сохранение после перезапуска, не сутки непрерывной работы.
- На момент первого погодного среза датчики были демонстрационными, история снимков — mock. Позднее реализована настоящая локальная история; результаты приведены ниже. Фонового опроса датчиков и постоянного погодного cache по-прежнему нет.
- Большие скачивания моделей, новый лист → RAG и process-death restoration UI здесь не проверялись. Полный перезапуск для SQLite не доказывает восстановление UI после смерти процесса.

## Последующие UI-правки 09.10.2026

- Экран подготовки моделей: светло-салатовый градиент и качающийся росток с солнцем, нарисованный в Compose. Анимация работает при проверке/скачивании моделей. На телефоне проверен экран проверки существующих моделей, большие файлы заново не скачивались.
- Камера: TextureView (`PreviewView.COMPATIBLE`), скрытие превью/отсоединение surface provider при dispose; убран навигационный fade и добавлен непрозрачный фон общего контента. В проверенных переходах камера → история/участок/агропоиск новый экран показан без просвечивающего превью. Кадры ADB сняты примерно через 1–2 секунды после начала нажатия; это не покадровый видеопрофиль первых миллисекунд.
- Затемнение камеры увеличено с 0,35 до 0,48. Скруглённое отверстие маски и белая рамка используют один радиус.
- «?» заменён лупой с accessibility-подписью «Агропоиск», крестик — векторной иконкой. Правый отступ обеих кнопок — 16 dp; открытие, готовые поля ввода и закрытие экрана проверены на телефоне.
- Все четыре sensor-card измеряются по высоте самой высокой карточки. На POCO F3 их clickable bounds одинаковы: **479 × 429 px**. Используется `Card(onClick)` со скруглённым ripple, а не внешний прямоугольный `Modifier.clickable`.
- Широта/долгота выведены отдельными строками с пятью знаками после запятой. Строка «Ответ получен» убрана; mapper-тест проверяет точность округления и отрицательную широту, ViewModel-тесты — очистку обеих координат при смене разрешения/места.
- В истории добавлено пояснение: это накопленные демо-замеры датчиков, не погода. Подключённые `/weather` и `/forecast` не дают исторические наблюдения; постоянные значения внутри демо-сценария дают ровную линию.

Проверка: `:androidApp:assembleDebug`, `:androidApp:lintDebug`, `:greenhouse:ui-flow:compileCommonMainKotlinMetadata`, `:shared:assembleAndroidDeviceTest` прошли. **38 host-тестов** (`greenhouse:ui-flow` — 27, `ui-core` — 11) и адресные **2/2 device-теста** прошли. Более ранний результат 106 относится к совокупности модулей предыдущего среза, не к новому полному прогону.

Артефакты текущей проверки находятся в approved temp directory с префиксом `ui_polish_`; ключевые снимки — `loading`, `plot`, `coordinates`, `fast_history_1`, `fast_search_1`. Runtime-выдача нового location permission здесь не выполнялась: ранее выданное приблизительное разрешение сохранено.

### Единый вид двух поисков

Два входа агропоиска оформлены отдельными контурными карточками: «Поиск по болезни» → «Найти рекомендации» и «Вопрос по уходу» → «Получить ответ». Добавлены понятные пояснения/примеры без технических названий. Общий `SearchInputCard` задаёт одинаковые поля, кнопки, скругления и отступы; оба входа находятся в одном прокручиваемом контейнере с учётом клавиатуры. Ввод сохраняется раздельно, пустое поле не отправляется.

На POCO F3 проверены обе карточки и ввод: поля **904 × 176 px**, кнопки **904 × 143 px**. Заполнение только болезни активирует только её кнопку; вопрос остаётся пустым и неактивным. С открытой клавиатурой прокрутка делает кнопку нижней карточки доступной. Тестовый текст удалён, генерация ответа не запускалась. Артефакты: `search_cards_ready`, `search_cards_independent_inputs`, `search_cards_keyboard_scrolled` в approved temp directory.

APK/lint и common metadata `agent:ui-flow`/`shared` прошли; 11 существующих host-тестов `ui-core` прошли, test APK собран. Полная common metadata выявила прежний JVM-only `System.currentTimeMillis()` в `MonitorScreen`; заменён на `kotlin.time.Clock`, итоговая common-сборка прошла.

## Настоящая история телефона и отдельный агропоиск

Реализованы `history:model/domain/android-data/ui-flow`, typed `HistoryFlow`, отдельные рекомендации истории и агропоиска. Поиск push-ится поверх текущей вкладки, не сбрасывает её back stack; нижней панели на нём/рекомендациях нет, закрытие возвращает к исходной вкладке. Старый mock Monitor не регистрируется в app graph.

### Хранение и происхождение изображения

- SQLiteOpenHelper/SQLiteDatabase: `phone-observations.db`, UUID primary key; файлы `files/phone-observations/<id>.jpg`.
- Успешный анализ одного запрошенного кадра автоматически сохраняет candidate/healthy/uncertain/reject, независимо от рекомендаций. ModelUnavailable и техническая ошибка запись не создают.
- `CapturedLeafImage` кеширует именно crop-массивы detector: JPEG формируется из них, без повторного получения кадра/пикселей. Размеры — 160×160 для reject и 224×224 для classified результатов.
- Scores healthy/uncertain сохраняются из реального classifier output; reject хранит `1 − supportedProbability`. Model ID содержит имя/полный SHA-256. В первоначальном UI модели отображались в карточке; последующая правка скрывает их названия и процент reject, сохраняя метаданные в базе.
- Stable-ID retry сохраняет исходную запись и пиксели; `.part`/`.trash` и управляемые orphan-файлы восстанавливаются/очищаются. Удаление убирает запись вместе с изображением.
- Лента: фото/дата/результат, оценка для classified исходов; фильтры календарных дат и результата; только candidate имеет рекомендации. Reject показывает понятный текст и подсказку переснять, без процента. Кандидат остаётся предположением, рекомендации его не подтверждают.

### Сборка и host-проверка

```text
./gradlew.bat :androidApp:assembleDebug :androidApp:lintDebug :history:domain:compileCommonMainKotlinMetadata :history:ui-flow:compileCommonMainKotlinMetadata :shared:compileCommonMainKotlinMetadata --continue --console=plain
./gradlew.bat :history:domain:jvmTest :history:android-data:testAndroidHostTest :history:ui-flow:testAndroidHostTest :scan:testAndroidHostTest :scan:assembleAndroidDeviceTest :shared:assembleAndroidDeviceTest --continue --console=plain
```

Сборка/lint/common metadata прошли. Host XML: **123 passed / 0 failed / 0 skipped** — domain 28, Android-data 15, History UI 31, scan 49. Это адресный набор этого среза, не полный прогон всех модулей приложения.

### Device-тесты — POCO F3 / Android 13

```text
./gradlew.bat :scan:connectedAndroidDeviceTest "-Pandroid.injected.device.serial=ecbef39a" "-Pandroid.testInstrumentationRunnerArguments.class=link.agroculturescare.scan.AgroImageAnalyzerHistoryDeviceTest,link.agroculturescare.scan.ObservationThumbnailEncoderDeviceTest" --console=plain
./gradlew.bat :shared:connectedAndroidDeviceTest "-Pandroid.injected.device.serial=ecbef39a" "-Pandroid.testInstrumentationRunnerArguments.class=link.agroculturescare.navigation.AgroSearchNavigationDeviceTest,link.agroculturescare.navigation.HistoryRecommendationsNavigationDeviceTest,link.agroculturescare.navigation.GreenhouseTabNavigationDeviceTest,link.agroculturescare.greenhouse.GreenhouseScreenRenderingDeviceTest" --console=plain
```

**17/17 passed / 0 failures / 0 errors / 0 skipped**:

| Тест | Прошли |
|---|---:|
| `AgroImageAnalyzerHistoryDeviceTest` | 8 |
| `ObservationThumbnailEncoderDeviceTest` | 2 |
| `AgroSearchNavigationDeviceTest` | 3 |
| `HistoryRecommendationsNavigationDeviceTest` | 2 |
| `GreenhouseTabNavigationDeviceTest` | 1 |
| `GreenhouseScreenRenderingDeviceTest` | 1 |

Analyzer-тесты используют настоящий RGBA ImageProxy → CameraLeafImage → кешированные detector-consumed crop → save UseCase → настоящие SQLite/JPEG, с контролируемым detector вместо ONNX. Включены closure/неактивные callbacks, отсутствие дублей, all outcomes, ModelUnavailable/failure, disk-insert failure без потери кандидата. Навигационные тесты проверяют реальные клики/owner/back stack/payload с fake RAG-usecases, не загружают Gemma.

JUnit XML: `scan/build/outputs/androidTest-results/connected/androidMain/TEST-M2012K11AG - 13-_scan-.xml`, соответствующий shared XML в той же структуре `shared/build`. Host XML — `build/test-results/...` каждого проверенного модуля.

### Обычное приложение — ручная проверка

APK установлен с сохранением моделей/данных. Проверены пустая настоящая история; поиск без tabs и возврат именно в историю; физический кадр камеры → **reject / 99 % / «Сохранено в историю»** → карточка с мини-фото/датой/model identity. Реальный JPEG появился в app-private directory. Фильтр candidate дал пустую ленту; возврат к all/today показал запись. Полный `am force-stop` и запуск сохранили запись/изображение. Удаление убрало карточку и файл; директория стала пустой.

Артефакты PNG/XML в approved temp directory и `/sdcard/AgroAI/diagnostics/`: `history_real_empty`, `history_search_standalone`, `history_search_return`, `history_camera_capture`, `history_real_observation`, `history_filter_empty`, `history_filter_today`, `history_reopened`, `history_delete_dialog`, `history_deleted`.

**Границы:** ручной кадр дал reject; candidate/healthy/uncertain сохранение проверено controlled detector/device fixtures. Новая физическая болезнь → полный ответ Gemma не запускалась; RAG payload/flow-owner/back проверены без реальной генерации. Полевая точность, CSV/PDF, аккаунты/sync, фоновые датчики/push вне этого среза. Итоговый APK после presentation-correction установлен; перед последним визуальным снимком телефон снова заблокирован.
