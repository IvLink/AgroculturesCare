# Недельная история одной зоны — 15.10.2026

## Объём

База — FCM-коммит `3e19756`, ветка `feature/site-simulator-api`. Добавлен выбор **24 часа / 7 дней** для одной фиксированной зоны. Авторизация всего API, Cloudflare Tunnel/доступ без USB и Pico в этот срез не входят; это следующие этапы в согласованном порядке.

## Контракт и хранение

- Snapshot/history принимают `hours=1..168`, default 24 сохранён. Snapshot v1 дополнен необязательными для старых клиентов `history_hours`/`history_bucket_seconds`; новый Android проверяет их соответствие запросу, если поля присутствуют.
- До 24 часов — 300-секундный bucket, более суток — 1800-секундный. Выбирается **последняя настоящая точка каждого показателя**, с исходным временем/значением. Это не среднее, не bucket-start timestamp и не интерполяция. Пустые интервалы не создаются.
- `ROW_NUMBER` в SQLite ограничивает число декодируемых JSON: до 1348 history points для четырёх показателей за 168 часов. Сырые данные по-прежнему хранятся 7 дней; границы включительные.
- `LoadGreenhouseParams` передаёт scenario/период явно, без глобального mutable selection. Сценарий по-прежнему не отправляется в REST: управляется на ПК.
- Android всегда сохраняет полученные точки за 168 часов независимо от выбранного графика. Суточное обновление не удаляет более старую историю. В snapshot cache остаётся нормализованный архив с детализацией до 5 минут; на выходе фильтруется и укрупняется выбранный период.
- URL/zone isolation, SQLite v2 и codec v1 сохранены. Cache не хранит состояние UI/период, свежую погоду или события; при restore применяется выбранное окно. Старый day-only cache даёт только доступную часть недели, а не синтетические семь дней.
- X графика — реальное прошедшее время, не индекс точки; линии не соединяют пропущенные buckets. Ось охватывает выбранные 24/168 часов. Сохранение выбора через SavedStateHandle проверено host-тестом; после Android force-stop стартует стандартный период, доступную неделю можно выбрать offline.
- Семидневное окно относится к **датчикам**. История восстановленных событий остаётся за 24 часа плюс все активные; правила/FCM outbox/permission не менялись.

## Выполненные проверки

Python: **114 passed**, одна прежняя Starlette/httpx deprecation warning. 41 новый weekly case: 1/24/25/168 и invalid bounds, metadata, старые defaults, неизвестная зона, семь дней/будущие timestamps/другая зона, latest endpoint/zero/tie, отсутствие backfill, retention/rollback и неизменное окно событий. Dense fixture: 8068 сырых строк → 1348 точек, декодируется не больше 1348 payloads. Все фикстуры используют отдельные временные БД.

Android: **269 host passed / 1 opt-in live-probe skipped / 0 failures/errors**. Сюда входят domain 120+1 skipped, android-data 29, ui-flow 61, permissions domain 21, permissions ui-flow 25, app 13. Новые проверки: exact weekly HTTP params/metadata, реальные endpoints и null/zero, week archive при day response, partial old-cache restore, настоящая SQLite week→day→offline week с повторным открытием, выбор/ошибка периода и защита более свежих видимых датчиков, UTC/timezone/геометрия графика.

APK, lint, shared test APK и common metadata domain/ui-flow — PASS.

Адресная instrumentation на POCO F3 — **4/4 PASS** (recovery 2, navigation 1, rendering 1). Прямой runner и корректные package имена приведены в [FCM evidence](verification-2026-10-15.md); вывод этого прогона — `site_weekly_shared_device_20261015.txt`. Это управляемая UI-регрессия, отдельно от настоящего API/обычного APK ниже; Gradle connected XML не обновляется.

```powershell
./gradlew.bat :greenhouse:domain:jvmTest :greenhouse:android-data:testAndroidHostTest :greenhouse:ui-flow:testAndroidHostTest :permissions:domain:jvmTest :permissions:ui-flow:testAndroidHostTest :androidApp:testDebugUnitTest :androidApp:assembleDebug :androidApp:lintDebug :shared:assembleAndroidDeviceTest :greenhouse:domain:compileCommonMainKotlinMetadata :greenhouse:ui-flow:compileCommonMainKotlinMetadata --no-parallel --max-workers=1 "-Pkotlin.incremental=false" "-Pkotlin.compiler.execution.strategy=in-process" --continue --console=plain --quiet
```

Python запускается из `server/site_simulator`: `./.venv/Scripts/python.exe -m pytest -q`.

## Настоящий ПК → обычное приложение на POCO F3

APK установлен с `install -r`, модели/история не удалялись. Сервер перезапущен на той же настоящей SQLite, без добавления искусственных исторических строк.

1. Настоящий HTTP `hours=24`: 112 точек, earliest `2026-10-15T16:19:55.659858Z`, запрос 16 мс; `hours=168`: 228 точек, earliest `2026-10-11T10:59:56.813231Z`, 312 мс. Это разовые замеры данного стенда, не SLA или benchmark Pi.
2. В обычном приложении выбраны «7 дней»: заголовок/детализация 30 минут, ось 08.10–15.10, реальные накопленные данные 11/12/15.10 и пустые промежутки без соединяющей линии. Полной семидневной истории ещё нет — она не выдумана.
3. После возврата в «24 часа» график ограничен сутками, но SQLite snapshot archive сохранил 316 точек и earliest 11.10. Схема осталась v2; ключ URL/zone тот же.
4. **Остановлен настоящий uvicorn**, не подставлена device-фикстура. Failed day refresh показал previous; «7 дней» переключились на доступную сохранённую неделю. Значения/время датчиков 21:31 остались прежними, погода/события не выдавались за свежие.
5. Пакет принудительно остановлен через `am force-stop`, отсутствие процесса проверено. Обычное приложение открыто без сервера: cache восстановил четыре датчика как previous. Снова выбраны «7 дней» — сохранённые более старые точки доступны, не только последние сутки.
6. Durable payload digest после суточного обновления, failed refresh и offline cold launch остался `c20843630cff3f45c2d3bb032e15363dff76990cb2e7e924bd22c2a3ce590022`. Failed loads не меняли реальные значения/времена/архив.
7. Сервер восстановлен, refresh обновил датчики до 21:34 и снял previous; недельное окно осталось выбранным. Архив earliest 11.10 сохранился, payload изменился только после свежего ответа.

Попытка предварительно завершить процесс через `run-as kill` не сработала; доказательство cold launch опирается только на последующий `am force-stop` с проверкой отсутствия процесса. Этот тест не является проверкой push после force-stop.

## Артефакты и границы

Каталог `C:\Users\vfree\AppData\Local\Temp\opencode\`, префикс `site_weekly_`, суффикс `20261015`:

- `real_api.json` — полные реальные ответы 24/168 часов и времена запросов.
- `day_chart`, `selected`, `full_chart`, `back_to_day` — XML/PNG обычного UI.
- `cache_before_day`, `cache_after_day`, `cache_offline`, `cache_cold`, `cache_recovered` — копии только telemetry SQLite и JSON digest/метаданные, без push credentials.
- `offline_day`, `offline_week`, `offline_cold_launch`, `offline_cold_sensors`, `offline_cold_week`, `recovered_sensors` — реальные состояния потери/восстановления.
- `site_weekly_shared_device_20261015.txt` — финальный `OK (4 tests)`.

Семидневные границы/плотная неделя проверены детерминированными временными фикстурами; настоящий стенд накопил только часть недели. Ни симулятор, ни фикстуры не являются физическими показаниями участка. Удалённого доступа без USB ещё нет, API остаётся локальным и не должен публиковаться до авторизации. История телефона/модели и private Firebase JSON не менялись.

Финально: установленный APK совпал по SHA-256 с собранным файлом; выполнен ещё один успешный refresh до 21:43, неделя осталась выбранной. Сервер оставлен `normal` на loopback `:8000`, push binding включён, ADB reverse сохранён. Временный USB stay-awake возвращён к исходному `0`. Проверки нового среза не включают повтор всей FCM-доставки, download/resume больших моделей или прогон RAG/Gemma.

[Актуальный план](README.md), [API и запуск](../../../server/site_simulator/README.md), [предыдущая FCM-проверка](verification-2026-10-15.md).
