# DEVICE acquisition → защищённый API → Android: программный срез 19.10.2026

## Результат и границы

Подготовлен явный источник `device` и отдельный `fixture` для программного стенда. Firmware/receiver не получают Firebase/HTTP credential. API читает acquisition SQLite read-only, повторно валидирует кадры и атомарно переносит cursor/показания/историю в свою отдельную SQLite. Endpoint загрузки произвольных frames не добавлен; обычные API credentials и авторизация остаются обязательными.

**Физические Pico/Pi/SHT35/SEN0308/DS18B20 отсутствуют.** Ни один результат ниже не подтверждает GPIO, MicroPython runtime, настоящий USB challenge/response, питание, калибровку или 7-метровый кабель. Телефонные кадры искусственные, крупно помечены в APK; передача в этом срезе — loopback/ADB reverse, не новый LTE/Tunnel hardware-прогон. Предыдущая настоящая HTTPS/LTE/FCM проверка описана [отдельно](verification-2026-10-19-cloudflare.md).

Ветка `feature/site-simulator-api`, HEAD `313bcb0`; firmware/receiver и новый adapter-срез пока **не закоммичены**, push/merge не выполнялись. `opencode.jsonc` — отдельное изменение владельца, не менялось этой работой.

## Контракт и изоляция

- `SITE_DATA_SOURCE=simulator|device|fixture`; для device/fixture обязательны явные API DB, acquisition DB, board ID. `fixture` требует дополнительного разрешения `SITE_ALLOW_FIXTURE=1`; это не fallback ошибки device.
- Receiver metadata v2 содержит постоянный archive UUID; upgrade v1 сохраняет frames. Read-only reader проверяет application ID/mode/UUID/board и валидность сохранённого payload/timing. API DB закрепляет source/board/archive, отвергает смену или simulator writer. До 500 кадров за цикл; повторный импорт не меняет исходный timestamp и не дублирует историю.
- `origin=device|fixture`, device ID `pico-BOARD`/`pico-fixture-BOARD`; Android проверяет их против build config. Для другого source/board — другой credential scope, cache key и физический SQLite-файл, чтобы fixture pruning не удалял рабочую историю симулятора.
- `connection=waiting` — ещё не получен кадр; пустые `waiting` readings не заменяют пригодный cache. `connected` — кадр не старше 15 s. При отсутствии свежих frames/ошибке archive — `disconnected`, прежние числа `stale`, raw/время/график сохраняются. Sensor `error` не означает автоматически потерю USB.
- `timestamp_kind=host_received_utc`, `last_received_at` — время исходного обмена, не момент импорта/GET и не выдуманное UTC Pico. Android дополнительно проверяет возраст относительно своих часов. Future/backwards/corrupt archive не обновляет latest/cursor и не даёт half-commit. Серьёзный уход часов назад между кадрами требует исправления часов/archive оператором; неверные строки автоматически не пропускаются и не датируются заново.
- SEN0308 без опор: `quality=uncalibrated`, `value=null`, `raw`; процентов/нулевых точек на графике нет. С опорами передаются dry/wet raw и проверенная формула; UI называет результат относительным индексом, **не VWC**.
- Device/fixture **не наследуют** simulator test thresholds: `events_configured=false`, событий/отправки FCM нет, карточка push скрыта, UI объясняет отсутствие настроенных порогов. Настоящие DEVICE-события/FCM — отдельный следующий этап.

## Автоматические проверки

| Срез | Результат |
|---|---|
| `server/site_simulator`: прежние API/access/FCM + новый adapter | **164 passed**, 0 failures/skips |
| `server/pico_receiver`: firmware/fake serial/store + archive reader/migration | **90 passed**, 0 failures/skips |
| Android host: domain/android-data/ui-flow, permissions, app | **299 passed / 1 opt-in live-probe skipped**, 0 failures/errors |
| Shared device fixtures на POCO F3 | **4/4 passed**, без пропусков |
| Debug APK, lintDebug, common metadata, shared test APK | PASS |
| CPython compileall, `git diff --check` | PASS |

Host totals из JUnit: greenhouse domain 143 (включая 1 skipped), android-data 31, ui-flow 64, permissions domain 21, ui-flow 25, app 16. Это 300 test cases, не 300 passed. Python сообщает прежний Starlette/httpx deprecation warning, не ошибку.

Покрыты waiting/null/raw/calibrated mappings, origin/board mismatch, freshness, cache/credential scope, raw codec/reopen, offline/waiting use case без перезаписи пригодного cache. Сервер: отдельные source DB, startup pinning, stale timestamp/график, restart cursor/dedup, gap/recovery без backfill, future/corrupt rollback, отсутствие test alarms/outbox даже при опасных искусственных значениях. Тест ветки `device` использует **только временную software DB**, не физические измерения.

Команды Python запускаются из соответствующей папки:

```powershell
& .venv/Scripts/python.exe -m pytest -q
```

Перед API-тестами установить reader в API venv: из корня `server/site_simulator/.venv/Scripts/python.exe -m pip install -e server/pico_receiver` (также добавить dev requirements). `--check-fixture fixtures/uncalibrated-v1.jsonl --board-id 0011223344556677` по-прежнему возвращает `database_writes=0`, `freshness_verified=false` и не открывает serial/DB.

Gradle из корня (запуски последовательно, один worker):

```powershell
./gradlew.bat :greenhouse:domain:jvmTest :greenhouse:android-data:testAndroidHostTest :greenhouse:ui-flow:testAndroidHostTest :permissions:domain:jvmTest :permissions:ui-flow:testAndroidHostTest :androidApp:testDebugUnitTest :androidApp:assembleDebug :androidApp:lintDebug :shared:assembleAndroidDeviceTest :greenhouse:domain:compileCommonMainKotlinMetadata :greenhouse:ui-flow:compileCommonMainKotlinMetadata '-PsiteApiBaseUrl=https://storm-participant-compiled-amendments.trycloudflare.com' '-PsiteSource=simulator' --no-parallel --max-workers=1 '-Pkotlin.incremental=false' '-Pkotlin.compiler.execution.strategy=in-process' --continue --console=plain --quiet
```

Отдельный такой же fixture-прогон: `-PsiteApiBaseUrl=http://127.0.0.1:8001 -PsiteSource=fixture -PsiteBoardId=0011223344556677`. Финальный установленный APK снова **simulator/HTTPS**, не fixture. Device tests запускались прямым instrumentation: `GreenhouseSiteRecoveryDeviceTest`, `GreenhouseTabNavigationDeviceTest`, `GreenhouseScreenRenderingDeviceTest`; новый Gradle connected XML этим не создаётся.

## Настоящий POCO F3, обычный APK, искусственные кадры

После разрешения владельца телефон разблокирован; все установки `adb install -r`, без удаления данных/моделей. Fixture API на 8001, оба файла DB — только в approved Temp; `tests/fixture_feed.py` может писать лишь fixture-owned acquisition DB. Это feeder с искусственным timing, не физический serial receiver.

1. Анонимное чтение 401, другой zone 403, docs/admin 404; явная отдельная API-привязка. В UI крупно «ТЕСТОВЫЕ КАДРЫ PICO · не реальные датчики».
2. Raw `30000`, `Нужна калибровка`, value отсутствует; остальные три метрики актуальны. Процента почвы до опор нет.
3. Искусственные опоры 50000/20000 и raw 35000 → 50%; UI поясняет «относительный индекс… не VWC». **Это не рекомендуемые опоры реального датчика.** Проверено переключение на 7 дней.
4. Отдельная искусственная ошибка температуры воздуха: value отсутствует/ошибка, USB-получение остаётся connected, прочие метрики не заменены демо.
5. Feeder paused: после 15 s API и APK показывают отсутствие свежих Pico/USB-данных; прежние числа, raw, timestamps и история сохранены.
6. Настоящая остановка fixture API → Android force-stop/явное открытие: предыдущие значения/raw/график подняты с диска. JSON cache до/после совпал целиком, включая payload digest и counts.
7. API restart при paused feeder: readings/last_received_at/history совпали с исходными, остались disconnected. Restart feeder с новым software boot ID → свежие calibrated readings вернулись **без нового кода**. Новых точек за паузу не придумано.
8. На финальном fixture APK connected → реальная остановка API → refresh: предыдущие значения сохранены, старое «USB: свежий кадр» больше не показывается. Рабочий simulator cache до/после всего fixture-цикла совпал (payload/264 history points и archive counts).
9. Fixture feeder/API остановлены, ADB reverse 8001 удалён; список reverse пуст. Возвращён обычный HTTPS simulator APK с сохранением прежней привязки/данных: POCO показал свежие readings через прежний Cloudflare URL и включённый push opt-in, повторная привязка не потребовалась. Локальный health `origin=simulator`, внешний анонимный HTTPS — 401. SHA-256 установленного APK совпал со сборкой. Новая доставка FCM в этом срезе не провоцировалась.

## Артефакты

Approved каталог: `C:\Users\vfree\AppData\Local\Temp\opencode\` (не Git):

- `device_adapter_server_tests.xml`, `device_adapter_pico_tests.xml`, `device_adapter_host_results.json`.
- `device_adapter_gradle_fixture.log`, `device_adapter_gradle_final.log`, `device_adapter_device_tests.log` (`OK (4 tests)`).
- API snapshots `device_adapter_api_*.json`; screenshots/XML `device_adapter_*` для raw, calibrated, error, USB stale, cold launch, recovery и network failure. Pairing credential не сохранялся в эти артефакты.
- Cache comparisons `device_adapter_cache_{before,after}_cold.json` и `device_adapter_original_{before,after_fixture}.json`.
- Изолированные `device_adapter_acquisition.sqlite3`/`device_adapter_api.sqlite3` содержат только тестовый стенд; не рабочая telemetry DB. Cache/credentials фикстуры на телефоне остаются в отдельной области и не выдаются simulator-сборке.
- Финальный APK: `androidApp/build/outputs/apk/debug/androidApp-debug.apk`, SHA-256 `2e3a8dc8802119629751d74db740986db6b5087c395ca0be1dc09a0683ec4744`.
- Отдельный сохранённый fixture APK `device_adapter_fixture.apk`, SHA-256 `3df18181ba058e7622e70d7ca9a0f4d74ced81df5e3a4ed2c7264de81bbacd11`.

## Следующая точка

1. Проверить реальную MicroPython firmware, GPIO/CRC/ROM и опоры SEN0308 на коротком USB, затем кабель 5+2 м и длительные fault/reboot сценарии.
2. Развернуть сервисы на Pi по [шаблонам systemd](../../../deploy/raspberry-pi/README.md), проверить синхронизацию UTC и права на реальной ОС. Шаблоны пока не установлены и не runtime-verified.
3. Отдельно реализовать проверенные DEVICE-пороги/события/FCM; до этого UI честно сообщает, что они не настроены. Watchdog/bus recovery и постоянный Cloudflare hostname тоже ещё не готовы.
4. Зафиксировать законченный срез отдельным коммитом, исключив `opencode.jsonc`, секреты, БД, APK, venv/cache. Самостоятельного push/merge не было.
