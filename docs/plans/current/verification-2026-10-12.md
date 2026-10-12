# Проверка: REST-симулятор и предыдущие замеры

Ветка `feature/site-simulator-api`. Предыдущие resource/permission/errors изменения сохранены коммитом `5f40136`; этот отчёт фиксирует проверки серверного среза и дискового cache перед их коммитом.

## Реализация и автоматические проверки

FastAPI/SQLite, одна зона и четыре показателя, UTC/идентификаторы/единицы/качество, worker и сценарии. Android читает snapshot через Ktor, проверяет HTTP/schema, не подменяет ошибки демо. История SIMULATOR отделена от DEMO/DEVICE. [Запуск и контракт](../../../server/site_simulator/README.md).

Последний набор: **127 Android host passed / 1 skipped** (domain 69, ui-flow 41, android-data 17; skip — opt-in OpenWeather), **12 Python passed** (один Starlette/httpx deprecation warning). Не складывать с предыдущими прогонами.

```powershell
./gradlew.bat :greenhouse:domain:jvmTest :greenhouse:ui-flow:testAndroidHostTest :greenhouse:android-data:testAndroidHostTest :androidApp:assembleDebug :androidApp:lintDebug :shared:assembleAndroidDeviceTest :greenhouse:domain:compileCommonMainKotlinMetadata :greenhouse:ui-flow:compileCommonMainKotlinMetadata --continue --console=plain --quiet
```

APK/lint/common metadata/test APK собраны. Python: `.venv/Scripts/python.exe -m pytest -q` из `server/site_simulator`.

POCO F3 / Android 13 (`ecbef39a`), прямой instrumentation: **4/4** — два `GreenhouseSiteRecoveryDeviceTest`, `GreenhouseTabNavigationDeviceTest`, `GreenhouseScreenRenderingDeviceTest`. Первый запуск выявил загрязнение global Koin тестовой Activity; исправлена изоляция test-owned container, повторный последовательный набор прошёл без ослабления identity/assertions. Это production UI/ViewModel с управляемым источником, не связь с ПК.

## Реальный цикл обычного приложения: 12.10.2026

APK установлен с сохранением моделей/данных. `adb reverse tcp:8000 tcp:8000`, uvicorn на ПК `127.0.0.1:8000`. UI показывает сервер-симулятор, зону и устройство; встроенные demo-сценарии скрыты.

1. Успешный ответ: воздух **23.5 °C / 69.0 %**, грунт **18.9 °C / 43.0 %**, время **12.10 14:56**, четыре «Актуально».
2. Остановлен настоящий процесс uvicorn, на телефоне «Обновить». Ошибка **«Нет связи с сервером участка…»**, баннер **«Предыдущие замеры»**, пояснение, что данные не актуальны.
3. Все четыре числа и время **14:56** сохранены; четыре **«Предыдущий замер»**, «Актуально» отсутствует. График сохранён, подпись **«Показана ранее полученная история датчиков. Новые замеры с сервера не получены.»**
4. Запуск сервера → «Обновить»: **23.7 °C / 68.5 % / 19.0 °C / 42.8 %**, время **14:57**, четыре «Актуально»; ошибка/предыдущие пометки сняты.

XML/PNG в `C:\Users\vfree\AppData\Local\Temp\opencode\`: `site_api_live`, `site_api_stopped`, `site_api_previous_all`, `site_api_before_recovery`, `site_api_recovered`. Настройка удержания экрана при USB возвращена к исходному `stay_on_while_plugged_in=0`. Сервер оставлен работающим в normal.

## Границы

HTTP настоящего **симулятора**, не физических датчиков. Dashboard cache живёт в ViewModel; после force-stop offline-восстановление dashboard не реализовано, дисковая история сохраняется. Одна зона/24 часа; пока нет фонового polling Android, выбора зоны/7 дней, авторизации/удалённого доступа, release URL, событий duration/hysteresis/dedup/recovery или push. Реальный HTTP 503 обычного приложения отдельно не прогонялся (классификация и UI recovery покрыты тестами). Download/offline моделей и полевая точность здесь не проверялись.

## Последующее расширение: дисковый cache последнего набора

Прежняя граница выше относится к первому REST-срезу. Добавлено сохранение последнего успешного набора датчиков, исходного времени/идентификаторов и графика в Android SQLite. Миграция v1 → v2 добавляет `latest_snapshots`, не удаляя таблицу измерений. Сохранение полного набора атомарное; ключ включает URL/зону, новая REST-история разделена тем же ключом.

При ошибке сервера холодный запуск использует этот cache, переводит CURRENT в STALE и возвращает warning с предыдущими замерами. График фильтруется по окну 24 часа на момент восстановления. Старая погода и события не восстанавливаются как актуальные. Успешный ответ заменяет cache и снимает пометки. Ошибка записи не отбрасывает пригодный ответ сервера; более старый диск не заменяет более новые видимые данные. При отсутствии/повреждении cache сохраняются первоначальная ошибка и повтор, без демо-подстановки.

### Финальные проверки дискового cache

**162 host-теста прошли / 1 opt-in live-probe skipped / 0 failures/errors:** domain 88, android-data 28, ui-flow 46. Добавлены 35 тестов: cold-load fallback, отсутствие/повреждение cache, сохранение первоначальной ошибки, optional write failure, cancellation/fatal, точное время/null/zero/идентификаторы, миграция/reopen, URL/zone isolation, сохранение более свежего visible payload вместо старого cache, recovery. APK/lint/test APK/common metadata прошли; lint — 32 warnings, без errors.

Первый параллельный запуск Gradle столкнулся с Windows-lock/incremental cache. Финальная проверка выполнена последовательно, без удаления исходников или широкого сброса:

```powershell
./gradlew.bat :greenhouse:domain:jvmTest :greenhouse:android-data:testAndroidHostTest :greenhouse:ui-flow:testAndroidHostTest :androidApp:assembleDebug :androidApp:lintDebug :shared:assembleAndroidDeviceTest :greenhouse:domain:compileCommonMainKotlinMetadata :greenhouse:ui-flow:compileCommonMainKotlinMetadata --no-parallel --max-workers=1 "-Pkotlin.incremental=false" "-Pkotlin.compiler.execution.strategy=in-process" --console=plain --continue
```

На телефоне заново прошёл shared-набор **4/4** (те же recovery/navigation/rendering классы). Затем проверено **обычное приложение с настоящим сервером**, без тестовой подстановки:

1. До обновления SQLite v1 содержала 552 измерения. Новый APK установлен через `adb install -r`, модели/наблюдения не удалялись. После загрузки участка — SQLite v2, отдельный полный snapshot с UTC `2026-10-12T17:11:07.489762Z`; погоды/событий в payload нет. Проверка сравнения базы сохранила 300 исходных строк; остальные 252 уже старше 24 часов и удалены существующей rolling-window policy, не миграцией.
2. Успешная загрузка: **23.6 °C / 68.9 % / 18.9 °C / 42.9 %**, четыре «Актуально», время **12.10 20:11**.
3. Остановлен настоящий uvicorn. `am force-stop link.agroculturescare` → `am start`: **COLD**, новый PID (10183 → 12223), открыта вкладка «Участок». Восстановлены все четыре числа и исходное **20:11**, четыре «Предыдущий замер», баннер «Предыдущие замеры» и ошибка связи; «Актуально» нет, график сохранён.
4. Failed retry оставил те же значения/время. Сравнение SQLite payload до/после ошибки — побайтово одинаковый последний успешный набор. Второй force-stop/cold-launch при всё ещё выключенном сервере снова восстановил предыдущие замеры.
5. Сервер запущен → «Обновить»: **24.6 °C / 66.8 % / 19.2 °C / 41.9 %**, время **20:13**, четыре «Актуально»; ошибки/предыдущие пометки исчезли. Дисковый snapshot заменён, UTC `2026-10-12T17:13:45.549586Z`.

XML-сравнение `validate_site_cache_ui.py` подтвердило все четыре значения, статусы и время baseline/cold/recovery. Артефакты в approved temp: `site_cache_live`, `site_cache_cold_banner`, `site_cache_cold_all`, `site_cache_failed_retry`, `site_cache_second_cold`, `site_cache_recovered` (XML/PNG); копии SQLite `site_cache_before.db`, `site_cache_after_migration.db`, `site_cache_after_offline.db`, `site_cache_after_recovery.db`. `stay_on_while_plugged_in` возвращён к исходному **0**, сервер оставлен работающим.

Это проверка **без сервера участка**, не с отключением всех сетевых интерфейсов: интернет для подготовки моделей отдельно не блокировался. Восстановление возможно после успешной загрузки новой версией; старый график без полного snapshot не превращается в предполагаемые текущие значения. Дисковое сохранение погоды, background polling, реальные датчики и push остаются за рамками этого среза.

## Следующий срез: устойчивые серверные события

Предыдущие REST/SQLite/cache изменения закоммичены как **`16c672d`** — `add site simulator REST API and persistent offline measurements` (71 файл). Отдельное пользовательское изменение `opencode.jsonc` не включено. Этот раздел фиксирует проверки следующего среза событий перед его коммитом в той же ветке.

Серверные тестовые правила: overheat ≥ 30 °C / возврат ≤ 28 °C; cold_soil ≤ 10 °C / возврат ≥ 12 °C; dry_soil ≤ 20 % / возврат ≥ 25 %. Подтверждение 30 с, восстановление 15 с, допустимый разрыв 15 с. Старые/повторные timestamps не продлевают доказательство; stale/error/null/не установлен/пропуск не подтверждают норму. Неподтверждённые интервалы сбрасываются, активный эпизод сохраняет UUID и становится unknown. SQLite записывает показания, состояния правил и эпизод атомарно; перезапуск не создаёт дубликат и не закрывает тревогу автоматически.

Snapshot v1 дополнен `events`; старый ответ без этого поля совместим. Android проверяет идентификаторы/метрики/единицы/время/состояние/числа и не выводит локальные мгновенные тревоги для REST. UI показывает историю активных и восстановленных эпизодов, время с секундами, параметры тестового правила и unknown. При предыдущих данных состояния событий скрыты; дисковый sensor-cache их не содержит. [Контракт и сценарии](../../../server/site_simulator/README.md).

### Автоматический результат

- **52 Python-теста прошли**, один Starlette/httpx deprecation warning, ошибок нет. Детерминированные часы/данные: границы длительности/гистерезиса, краткий всплеск, gap, известный пропуск до gap deadline, fresh/duplicate/out-of-order/future, null/zero/NaN/invalid percent, активный unknown, recovery, restart, независимость идентификаторов, read-only GET, окно/лимит и атомарный rollback. Прежние 12 серверных тестов входят в эти 52.
- **176 Android host-тестов прошли / 1 live-probe skipped / 0 failures/errors**: domain 99, android-data 28, ui-flow 49. Новый контракт/strict validation, отсутствие client-inferred alarm, online evidence, cache без статусов, точность/неизменность UI-моделей и previous-clearing. Числа не складываются с предыдущими 162.
- Финальный последовательный Gradle-набор из команды выше прошёл: APK/lint/shared test APK/common metadata. Первый интеграционный запуск выявил отсутствующий import и три прежних ожидания локальных мгновенных событий для SIMULATOR; исправлены import и намеренно изменившиеся assertions, остальные точные поля/проверки сохранены.
- POCO F3: прежний адресный shared-набор **4/4** прошёл на новой production-реализации. Новые server-event карточки дополнительно проверены в обычном приложении, не этим fixture-набором.

### Реальный сервер → обычное приложение

1. `hot_and_dry`: два подтверждённых эпизода, `started_at=2026-10-12T18:30:36.214474Z`, `activated_at=2026-10-12T18:31:07.937430Z` (не раньше 30 с). UUID overheat **`45658494-e68d-4abc-80d4-325a1375630d`**, dry_soil **`d2a565c8-706d-4e24-95ed-bfade54afd8c`**.
2. `threshold_wobble`: на телефоне **29.3 °C / 22.0 %**, оба эпизода остаются активными с теми же ID. Две карточки «Превышение подтверждено», показаны отдельные пороги восстановления и длительности.
3. `missing_data`: те же активные ID, `data_quality=unknown`, `recovered_at=null`. На телефоне два пояснения **«Нет свежих данных для проверки. Событие не закрыто.»**, «Норма восстановлена» отсутствует.
4. Остановлен/запущен настоящий uvicorn в missing_data. API сохранил **точно те же** unknown-эпизоды/ID/время, не создав дубликат.
5. `normal`: первый свежий нормальный sample ещё не закрывает события (сохранён JSON pending). Затем новые sample за ≥ 15 с закрыли те же два эпизода, `recovered_at=2026-10-12T18:57:34.517279Z`. В обычном приложении две карточки **«Норма восстановлена»**, отображается **12.10 21:57:34**, начало и подтверждение сохранены.

JSON/PNG/XML в approved temp: `site_events_active.json`, `site_events_band.json`, `site_events_unknown.json`, `site_events_normal_pending.json`, `site_events_recovered.json`; `site_events_active_cards`, `site_events_unknown_cards`, `site_events_recovered_cards`. Скриптовые assertions подтвердили оба ID, минимальные длительности и реальные UI-тексты.

Финальный APK после accessibility-группировки карточек установлен повторно с сохранением данных; карточки нормы повторно получены из настоящего API (`site_events_final_apk_live`, `site_events_final_apk_cards`). Дополнительно в обычном приложении проверен HTTP **503** через `connection_error`: прежние статусы событий скрыты, вместо них «Без свежих замеров события не пересчитываются» (`site_events_503_previous`). `normal` + успешное обновление возвращает серверную историю (`site_events_503_recovery`). Настройка удержания экрана при USB возвращена к исходному **0**, сервер оставлен работающим в normal.

FCM — выбранный **следующий** транспорт, не подключён в этом APK. Пока нет Firebase-проекта/credentials, token registration/auth, outbox/отправки/push-permission и проверки закрытого приложения. События пока видны при ручном обновлении; реальные датчики/калибровка, фоновой Android polling и гарантии доставки не проверялись.
