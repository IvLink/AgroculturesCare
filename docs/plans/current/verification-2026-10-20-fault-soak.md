# Изолированный SQLite fault/soak — 20.10.2026

## Статус

По разрешению владельца backup/restore сохранён в **`ec1ca3c`** (`add validated SQLite pair backup and safe restore`). Fault/soak-срез сохраняется отдельным коммитом `add isolated multiprocess SQLite fault soak`; разрешение на коммит получено 21.10.2026. `opencode.jsonc` исключён, push/merge не выполнялись; production Android/firmware/server code этим срезом не меняется.

Добавлен воспроизводимый [fixture-only multiprocess harness](../../../server/site_simulator/SOAK.md), `tests/fault_soak.py`, и 12 быстрых regression-тестов для самого harness/oracle. Рабочие SQLite, телефон, serial, backend, Cloudflare и Firebase этим срезом не использовались.

**Отдельный десятиминутный wall-clock прогон завершён: PASS, 600.750 s, seed=20261020.** 649 действий, 1550 дочерних процессов, 250 принудительных завершений и 50 backup/restore-циклов; исходная fixture acquisition сохранила 754 уникальных кадра. После каждого действия и в конце полная сверка oracle прошла без потери/подмены значений, timestamps, истории, cursor или sequence ledger. Это не аппаратный/FCM soak.

## Проверки

| Проверка | Результат |
|---|---|
| Один полный shuffled smoke-cycle, 13 действий | PASS: 33 child processes, 5 forced kills, 1 backup/restore |
| Дополнительный smoke, seed=7, 26 действий | PASS: 64 child processes, 10 forced kills, 2 backup/restore, 20.641 s |
| Site server regression, включая 12 harness tests | **252 passed / 1 skipped** |
| Pico software regression | **155 passed** |
| Всего Python | **407 passed / 1 skipped** |
| compileall `agro_site`, harness и его unit-тесты | PASS |
| Отдельный wall-clock soak `--seconds 600` | **PASS: 600.750 s, 649 действий, 754 кадра** |
| Принудительное завершение до commit | **200**: по 50 в frame/ledger/current/cursor SQL points |
| Принудительное завершение после commit до acknowledgement | **50**, повтор дедуплицирован |
| Backup → verify → restore → catch-up → новый кадр → approve | **50 циклов**, immutable bundle не изменился |
| Документация/local links и `git diff --check` | PASS |

Platform skip — POSIX permission bits на Windows; Starlette/httpx deprecation warning остаётся. Эти тесты не новый Android/FCM/hardware прогон.

## Метод

- Каждый worker — отдельный Python process с повторным открытием fixture acquisition/API. Source/board/archive фиксированы; output только новый вне Git.
- Production `PicoStore.save`/`TelemetryStore.ingest_device` останавливаются handshake после выбранного SQL до commit, затем настоящий `Popen.kill`/wait. После kill logical dump обязан точно совпасть с pre-transaction состоянием. Повторная попытка коммитит целый кадр; kill после commit до acknowledgement, наоборот, обязан дедуплицироваться.
- Небольшие backlogs, новые boot IDs, error/null, gaps, невалидный payload, DELETE/WAL API и WAL checkpoint. Oracle сверяет полные raw/history/current/time/ledger, не только counts; 8 deliberate mutation tests доказывают обнаружение потери/подмены данных.
- Backup при unimported suffix, immutable SHA до/после restore, idempotent catch-up, persistent review и отказ approve без нового post-restore кадра. Продолжение/approval новой копии не продвигает исходную acquisition.
- Fixture sender/outbox отсутствует. Harness не импортирует HTTP/serial/Firebase; отдельный regression подтверждает отсутствие этих modules при чистом запуске.

## Команды и артефакты

Из `server/site_simulator`:

```powershell
& .venv/Scripts/python.exe tests/fault_soak.py --output 'C:\Users\vfree\AppData\Local\Temp\opencode\fault_soak_600s_20261020_a' --seconds 600 --seed 20261020
& .venv/Scripts/python.exe -m pytest -q --junitxml='C:\Users\vfree\AppData\Local\Temp\opencode\fault_soak_server_tests.xml'
& .venv/Scripts/python.exe -m compileall -q agro_site tests/fault_soak.py tests/test_fault_soak.py
```

Pico: тот же `pytest -q` из `server/pico_receiver`, XML `fault_soak_pico_tests.xml` в approved Temp. Smoke — `fault_soak_smoke_20261020_a`, его `result.json`: 13 rounds, 19 frames, 10.547 s, source=fixture. Это **не** 600 s результат.

Все DB/bundles/reports остаются в approved Temp **вне Git**, без реальных credentials/keys. Каталоги не очищаются автоматически. Точный источник результата: `fault_soak_600s_20261020_a/result.json`, `ok=true`, `source=fixture`, `hardware_usb_http_firebase_used=false`; `failure.json` отсутствует. Output shell command завершился успешно. Виртуальное окно исходных кадров 00:00 → 01:57 UTC 01.01.2026 **не** использовалось для вычисления wall duration.

В полном прогоне каждое из действий append/backlog/duplicate/gap/corrupt/crash_frame/crash_ledger/crash_readings/crash_cursor/lost_ack/backup/checkpoint выполнено по 50 раз, new_boot — 49. Последний shuffled cycle остановлен по wall duration; это ожидаемо, не пропуск fault branch. 50 новых post-restore кадров существуют только в отдельных восстановленных копиях, не в исходных 754 кадрах. Дополнительный seed=7 smoke хранится в `fault_soak_smoke_seed7_20261020/result.json`.

## Что это не доказывает и что дальше

Синтетическая UTC 01.01.2026 не является host UTC живой установки. Контроллер последовательно запускает workers; sustained concurrent HTTP/USB/FCM не проверяется. Kill процесса не равен power-loss/SD corruption, native WDT либо перезагрузке Pi. Недельный retention/pruned-ledger отдельно покрыт предыдущим backup regression, не десятиминутным физическим накоплением.

Итог и главная точка продолжения обновлены, коммит harness/tests/docs разрешён владельцем. Следующая обязательная приёмка — настоящее оборудование Pico/Pi/сенсоры/UTC/питание/USB 5+2 м и DEVICE → API/FCM → Android. До покупки полезен отдельный эксплуатационный срез: backup timer/rotation/offsite encryption с проверкой restore; либо по запросу возврат живого HTTPS стенда. Они не внедряются автоматически. Прежние backend/Cloudflare этим срезом не перезапускались; рабочие данные/АПК не менялись.
