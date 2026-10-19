# Pico firmware 0.2.0: watchdog/recovery — 20.10.2026

## Результат и границы

На базе **`f72f101`** (DEVICE policy/events/FCM), после `c9a0dc4` (Pico/DEVICE adapter), подготовлен и проверен отдельный firmware-срез. По разрешению владельца он сохранён следующим коммитом с сообщением `add Pico watchdog and bounded sensor recovery`. `opencode.jsonc` — изменение владельца, не менялось и в коммит не включено; секреты/БД/локальные артефакты исключены. Push/merge не выполнялись.

Firmware 0.2.0 сохраняет USB schema v1 и четыре показателя. Добавлены прогресс-зависимый hardware WDT, bounded восстановление I2C/OneWire/ADC и безопасный boot-maintenance. API/Android production code, рабочие telemetry/acquisition БД, текущие uvicorn/Cloudflare/FCM и установленный APK не менялись. Новых APK/device/FCM-проверок в этом срезе нет: прежние 306 host / 5 device относятся к [DEVICE-events](verification-2026-10-19-device-events.md).

**Плат/датчиков пока нет.** CPython-тесты и модели GPIO/WDT не доказывают native MicroPython API/runtime, настоящий аппаратный reset, безопасную электрическую форму импульсов или восстановление купленного датчика. Интерфейсы RP2 сверены по upstream v1.29.0, конкретный stable UF2 ещё не установлен. `mpy-cross`/native MicroPython на CPU здесь не запускались; compileall — только CPython syntax check.

## Поведение

- WDT по умолчанию 8000 ms (конфигурация 4000..8388); config валидируется до arm. WDT создаётся до инициализации датчиков и кормится только после законченного шага USB loop. Idle без Pi — здоровый прогресс; HUP без POLLIN не вызывает read, EOF/HUP rate-limited. Никакого feed из timer/IRQ, датчикового wait, recovery или `finally`.
- Recoverable sensor error возвращает null/error только своей группе, не намеренный reboot. Unknown/fatal/KeyboardInterrupt не подавляются; застрявший цикл/USB output перестанет кормить WDT. То, что аппаратный таймер действительно перезапустит Pico в этих условиях, нужно подтвердить на железе.
- После трёх последовательных ошибок — не больше одной попытки rebuild на последующем challenge, cooldown 5000 ms. `ticks_diff` wrap и долгий idle учтены. Failed rebuild снимает доверие к старому handle: до новой разрешённой попытки ошибка, не чтение старого объекта/значения. Успех требует нового валидного измерения, не только создания драйвера.
- I2C0 GP0/GP1: explicit native timeout 50000 µs, open-drain release, максимум 9 SCL clocks + STOP с count-bound ожиданием SCL, re-init I2C, ACK обоих байтов SHT reset 0x30A2 и 15 ms. После неудачного reset GPIO снова release/input, успешный I2C constructor заново выбирает mux. Команда нового измерения также требует ACK обоих байтов: старую конверсию после partial command не читать как свежую.
- DS18B20 GP2: release open-drain, новый OneWire, required presence, новый DS18X20. Настроенный ROM не подменяется другим. ADC GP26 пересоздаётся без управления питанием, без смены dry/wet raw. Uncalibrated по-прежнему null/raw, rail error не нормализуется в 0%.
- **GP15 — новый только входной сервисный контакт.** GP15 → GND при холодном старте оставляет REPL без WDT/датчиков/USB acquisition, даже при ошибочном runtime config. Датчиковые GPIO неизменны. Подробности cold boot/неостанавливаемого WDT и загрузки семи файлов — в [инструкции](../../../firmware/pico_h/README.md) и [RECOVERY](../../../firmware/pico_h/RECOVERY.md).
- Bus recovery сохраняет boot ID/sequence. Hard reset должен давать новый boot ID и sequence=0. Host сохраняет прежние nonce/freshness3s/UTC приёма и dedup; watchdog8s не расширяет freshness budget. Firmware не хранит/не воспроизводит старые измерения.

## Проверки

| Проверка | Результат |
|---|---|
| Pico receiver + firmware/recovery CPU-only | **155 passed**, 0 failures/skips |
| Прежний site API/access/events/FCM regression | **191 passed**, 0 failures/skips |
| CPython compileall firmware/receiver/tests | PASS |
| Fixture-only CLI: serial/SQLite не открываются | `database_writes=0`, `freshness_verified=false` |
| Current docs/local links и `git diff --check` | PASS |

Новые тесты: threshold/успех/cooldown recovery, отсутствие same-request retry и старого handle, ticks wrap/long idle, fatal errors, CRC failure → свежий challenge, независимость групп, сохранение explicit ROM/calibration, ACK partial rejection, nine-clock/STOP/stuck SDA/SCL/GPIO cleanup, timeout/SHT reset ordering, OneWire presence, GP26-only rebuild. Main wiring проверяет WDT-before-sensors, invalid config before WDT, maintenance entry и явный WDT-off diagnostic mode.

USB loop tests проверяют idle/HUP/EOF/garbage, отсутствие feed при fatal poll/read/sample/write и partial output. Виртуальный idle **600 s** выполняется без настоящего ожидания и без host/sensor calls. Модель зависшего шага **8001 ms** выбрасывает специальный `SimulatedWatchdogReset`: это проверка отсутствия промежуточного feed, **не** реальный reset аппаратным таймером.

Изолированная integration цепочка исполняет настоящие Device/Sensors → fake CDC → настоящий host validator → временную fixture-owned SQLite. CRC ошибки остаются null, recovery обновляет только новым nonce/frame с исходным UTC receipt. Эмулированный hard reset/USB disconnect не обновляет latest; новый boot/sequence=0 принимается, старый nonce отбрасывается. Рабочая история не использовалась.

## Команды и evidence

Из `server/pico_receiver`:

```powershell
& .venv/Scripts/python.exe -m pytest -q --junitxml='C:\Users\vfree\AppData\Local\Temp\opencode\pico_watchdog_tests.xml'
& .venv/Scripts/python.exe -m compileall -q agro_pico tests ../../firmware/pico_h
& .venv/Scripts/python.exe -m agro_pico --check-fixture fixtures/uncalibrated-v1.jsonl --board-id 0011223344556677
```

Из `server/site_simulator`: `.venv/Scripts/python.exe -m pytest -q` (не запускать site-тесты из receiver без корректного module path). Прежний Starlette/httpx deprecation warning остаётся предупреждением, не сбой тестов.

Артефакты approved Temp: `pico_watchdog_tests.xml`, `pico_watchdog_server_tests.xml`, `pico_watchdog_git_warnings.log`. В test fixtures board ID искусственный, clocks/ROM/calibration/CRC/GPIO — программные модели. Секреты или FCM credentials не использовались.

## Точка продолжения

1. После появления железа — cold-boot service jumper, официальный UF2/API, по одному реальные датчики и свои опоры, короткий USB, настоящий WDT reset/boot ID и безопасная проверка bus recovery.
2. Затем питание/USB 5+2 м, unplug/replug/idle/reboot, Pi systemd/time sync и настоящий DEVICE → API/FCM → Android. Никаких выводов об агрономической точности из этих software-тестов.
3. До покупки ещё возможны отдельные долгий изолированный fault/soak и backup/restore; они не выполнены как эксплуатационный прогон/автоматизация резервирования данным срезом.
4. Firmware-срез зафиксирован по разрешению владельца. Рекомендуемая следующая программная задача — backup/restore обеих SQLite с проверкой archive/cursor/ledger; она пока не начата. Затем возможен отдельный длительный изолированный fault/soak-прогон, без подмешивания fixture в рабочую историю.
