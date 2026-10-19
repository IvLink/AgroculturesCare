# Pico H: программная подготовка без оборудования — 19.10.2026

## Сначала выполнен запрошенный коммит

`313bcb0` — `secure site API access and verify Cloudflare mobile tunnel`, 76 файлов, предыдущий HEAD `4a308ac`, ветка `feature/site-simulator-api`. Коммит содержит проверенный срез API/Cloudflare/Android и evidence. `opencode.jsonc`, игнорируемые Firebase configs/private key, SQLite, APK и venv в него не включены. После коммита из прежних изменений остался только пользовательский `opencode.jsonc`. Push/merge не выполнялись.

## Новый результат и его границы

- `firmware/pico_h/`: MicroPython `main.py`, request buffer/device protocol, SHT35 CRC/single-shot, SEN0308 raw/ручная калибровка, DS18B20 ROM/conversion/ошибки; GPIO соответствует выбранному комплекту.
- `server/pico_receiver/`: strict v1 validation, challenge/response serial client, ограниченные buffers/deadlines, durable sequence ledger и отдельная SQLite acquisition staging. Не импортирует `agro_site`, не меняет рабочий REST-симулятор/API/Android и не отправляет FCM.
- Явная JSONL fixture и `--check-fixture` только проверяют формат, не создают SQLite/serial, не заявляют свежесть. Нет fallback на fixture при ошибке USB. Чужая/симуляторная SQLite и смешение hardware/fixture mode отвергаются.
- [Протокол и следующий шаг](pico-preparation.md), [запуск приёмника](../../../server/pico_receiver/README.md), [загрузка/калибровка firmware после покупки](../../../firmware/pico_h/README.md).

**Не реализован ещё адаптер DEVICE → API/Android.** Данные приёмника не выдаются за рабочие измерения телефона. Pico/Pi/сенсоров нет, прошивка не загружалась на плату, MicroPython/Pi OS/PTY/физический USB не запускались. GPIO-питание, CRC на реальном кабеле, watchdog/bus recovery, 7-метровая цепочка, reboot/длительный disconnect и агрономическая калибровка остаются аппаратными проверками.

## Исполняемая проверка

Из `server/pico_receiver`, отдельный ignored `.venv`, Python 3.11, pyserial 3.5, pytest 9.1.1:

```powershell
& .venv/Scripts/python.exe -m pytest -q
& .venv/Scripts/python.exe -m agro_pico --check-fixture fixtures/uncalibrated-v1.jsonl --board-id 0011223344556677
& .venv/Scripts/python.exe -m agro_pico --help
```

**87 passed / 0 failed / 0 skipped**, около 0.6 s. Fixture CLI: `source=fixture, validated=1, database_writes=0, freshness_verified=false`; это грамматическая проверка, не настоящая доставка USB.

Финальный повтор использовал отдельный approved `--basetemp`; JUnit XML — `C:\Users\vfree\AppData\Local\Temp\opencode\pico_preparation_tests.xml`. `compileall` firmware/приёмника на CPython прошёл; это не проверка MicroPython bytecode/runtime. Fixture-проверки не создали `server/pico_receiver/data/`. Plan-validator: **26 documents / 141 local links PASS**, `git diff --check` PASS; новый Pico-код не добавлен в индекс.

Тесты используют fake I2C/ADC/OneWire/serial и временные SQLite. Проверены:

- Исполнение настоящих `main.run`/Device/Sensors на hardware fakes: точные GPIO, I2C0/address/команда 0x2400, новое DS conversion/ожидание, единицы, четыре значения и правильный nonce.
- SHT CRC по независимому вектору BEEF → 92; bad CRC/length дают null/error без демо. Официальный MicroPython DS18X20 выбрасывает **plain `Exception("CRC error")`**, OneWire — свой `OneWireError`: учтены адресно и тестируются. Неизвестные/fatal ошибки не скрываются под сенсорной ошибкой.
- Отсутствующий/неоднозначный/выбранный по ROM DS18B20, выход за диапазон, ноль/отрицательная температура, NaN/Infinity, ADC rail и отсутствие/ошибка калибровки. Raw сохраняется, процент не появляется до двух явных опор; host повторно проверяет формулу.
- Строгая версия/shape/units/board, malformed JSON/UTF-8, duplicate keys, bool-as-number, чрезмерные целые/NaN, oversize и побайтовая fragmentation/CRLF.
- Host выдаёт разные nonce на каждый опрос; старый ответ/boot noise игнорируются и не продлевают deadline. Timeout, поздний ответ, clock jump/backwards, partial write и USB exception не заменяют последний frame/время.
- Host receipt UTC, не Pico ticks, проходит Device → transport → валидатор → отдельная SQLite с reopen. Durable duplicate/out-of-order/new-boot, конкурентный duplicate (одна транзакция), rollback без продвижения ledger, семидневная очистка без забывания high-water.
- Отказ чужой SQLite до изменения её байтов; запрет source-mode mixing. Fixture CLI не вызывает serial/DB и не допускает `--db`; hardware CLI `--once` проверен только с serial fake и tmp DB.

Регрессия **существующего** сервера из `server/site_simulator`: `.venv/Scripts/python.exe -m pytest -q` — **151 passed**, прежняя deprecation warning Starlette/httpx. Рабочая БД не использовалась ни в одном из этих тестов. Android production-код после `313bcb0` не менялся; новый APK/device-прогон в Pico-срезе не запускался и аппаратной проверки не заявляет.

## Продолжение

Новый Pico-срез пока не закоммичен. Следующее программное изменение: DEVICE-адаптер acquisition → защищённый API (строго один writer, без одновременной симуляции), отдельные provenance/cache и UI raw/uncalibrated. Сохранить semantics host receipt timestamp и предыдущих значений при потере связи; не выдавать `latest` без проверки возраста за current. После покупки — bench-проверки физики/версии MicroPython и перенос на Pi с OS time sync/ограниченными правами/systemd. Текущие сервер/Cloudflare/история не перенастраивались в ходе подготовки Pico.
