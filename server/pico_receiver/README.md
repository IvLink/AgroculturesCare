# Приёмник Pico USB — изолированная подготовка к Raspberry Pi

Python 3.11+, USB CDC/pyserial, одна явно выбранная плата. Это **acquisition archive**, не второй API и не замена рабочего `site_simulator`. Никаких Firebase/HTTP/Android credentials здесь нет. Подготовлен [read-only DEVICE-адаптер API/Android](../site_simulator/README.md), проверенный на изолированных программных кадрах, не на физических датчиках; серверные тревоги для DEVICE ещё не настроены. [Полный контракт и точка продолжения](../../docs/plans/current/pico-preparation.md).

## Без оборудования — безопасная проверка

PowerShell из `server/pico_receiver`:

```powershell
python -m venv .venv
& .venv/Scripts/python.exe -m pip install -r requirements-dev.txt
& .venv/Scripts/python.exe -m pytest -q
& .venv/Scripts/python.exe -m agro_pico --check-fixture fixtures/uncalibrated-v1.jsonl --board-id 0011223344556677
```

В последней команде board ID/данные — **явная fixture**, не настоящая плата. Результат: `source=fixture`, `validated=1`, `database_writes=0`, `freshness_verified=false`. Это только проверка формата: файл не является доказательством свежести/работы USB. Команда не открывает serial и SQLite; `--db`, `--port`, `--once` с ней запрещены. Unit/integration-тесты используют только временные БД и fake I2C/ADC/OneWire/serial, не рабочую историю.

## С оборудованием — после покупки/проверки проводов

Сначала [установить Pico-прошивку](../../firmware/pico_h/README.md), узнать `machine.unique_id().hex()` своей платы. Не копировать fixture ID. Указать **свой** порт, не автоматически найденный первый COM/USB:

```powershell
# Примеры-плейсхолдеры: заменить COM7 и YOUR_BOARD_ID_HEX на свои значения.
& .venv/Scripts/python.exe -m agro_pico --port COM7 --board-id YOUR_BOARD_ID_HEX --once
& .venv/Scripts/python.exe -m agro_pico --port COM7 --board-id YOUR_BOARD_ID_HEX
```

На Pi (Raspberry Pi OS, Python venv):

```sh
python3 -m venv .venv
.venv/bin/python -m pip install -r requirements.txt
.venv/bin/python -m agro_pico --port /dev/serial/by-id/YOUR_DEVICE --board-id YOUR_BOARD_ID_HEX
```

Доступ к выбранному serial-устройству должен быть у сервисного пользователя (обычно группа `dialout`); не запускать всё от root и не делать `chmod 777`. На POSIX порт открывается с `exclusive=True`; Thonny/mpremote/другой приёмник должны быть закрыты. Номинальная скорость 115200, USB CDC не GPIO UART, GP0/GP1 остаются I2C датчика.

`--once`: один опрос, exit 0 при валидном ответе, 1 при timeout/disconnect. Обычный цикл: запрос каждые 5 секунд, bounded read 0.2 s/write 2 s, общий freshness budget 3 s; reconnect каждые 2 s. Ctrl+C закрывает порт, exit 130. Нет fallback на fixture/симулятор, произвольной записи GPIO, автоматического выбора порта или удалённого endpoint записи измерений.

## Время, происхождение и SQLite

По умолчанию `server/pico_receiver/data/pico.sqlite3` (игнорируется Git), `--db` задаёт **отдельный** staging-файл. **Не указывать** `server/site_simulator/data/telemetry.sqlite3`. До DDL проверяются SQLite `application_id`, schema version и source mode: чужая SQLite/БД симулятора и смешение fixture/hardware отклоняются. В тестах это дополнительно проверено по неизменности байтов чужой БД.

Сохраняются исходный валидированный frame, board/boot/sequence, `requested_at`, `received_at` и `roundtrip_ms`. Это **UTC-время получения на host**, не RTC Pico/точный момент каждого преобразования; Raspberry Pi OS должен иметь синхронизированные часы. Отставший ответ по другому nonce, превышение 3 s, скачок часов внутри обмена более 0.5 s, invalid JSON/CRC-derived errors, wrong board/version/units, NaN/Infinity или недопустимые диапазоны не становятся свежим измерением. Валидный frame с `status=error` сохраняет явную ошибку сенсора; испорченная/отсутствующая строка не меняет последний frame вообще.

Транзакция атомарно пишет frame и durable high-water sequence для `(board_id,boot_id)`. Повтор/уменьшение sequence не обновляет receipt time, новый boot допускает sequence=0. Raw frames хранятся 7 дней от времени получения; session high-water сохраняется и после очистки старой истории. Нет усреднения, interpolation или backfill за время отключения. `latest().received_at` не обновляется от чтения/ошибки/повтора; API вычисляет отсутствие свежих кадров по возрасту (15 s), а не считает факт наличия `latest` свежестью. Metadata v2 добавляет стабильный `archive_id` (UUID), upgrade v1 сохраняет frames; API закрепляет этот UUID и board ID в своей отдельной БД.

`tests/fixture_feed.py` — только явный программный стенд: требует `--db` и `--control` (JSON с `mode`: `uncalibrated`, `calibrated`, `sensor_error`, `paused`), может открыть лишь fixture-owned DB. Искусственные timestamps не доказывают USB challenge/response или работу железа. Не направлять на hardware/рабочую БД. Формат-only `--check-fixture` по-прежнему ничего не записывает.

Firmware/приёмник пока **не проверены на настоящем MicroPython/Pico/Pi**, PTY/реальном USB, полном 7-метровом кабеле, питании/длительном disconnect/reboot. Наличие файлов и успешные fake-тесты не означают, что физические датчики уже работают.

Firmware **0.2.0** добавляет WDT/recovery без смены USB schema v1: восстановление группы не меняет boot ID, hard reset должен создавать новый boot ID/sequence=0, nonce/freshness/durable ledger остаются прежними. Сервисный GP15 low при холодном старте намеренно отключает acquisition; отсутствие кадров не обновляет latest. [Recovery/обслуживание](../../firmware/pico_h/RECOVERY.md), [software evidence 20.10](../../docs/plans/current/verification-2026-10-20-pico-watchdog.md). Тест с эмулированным reset — не реальный USB/WDT прогон.

Для резервирования использовать [pair backup/restore API + acquisition](../site_simulator/BACKUP.md), не `copy` live SQLite без WAL и не отдельный reset sessions/cursor. UUID/archive/board/source и durable sequence ledger сохраняются даже для уже pruned boots. Restore — только в новую папку, затем **оба** процесса получают путь к восстановленной acquisition DB; старый и восстановленный receiver нельзя запускать одновременно на одной плате. CLI не открывает serial или Firebase.
