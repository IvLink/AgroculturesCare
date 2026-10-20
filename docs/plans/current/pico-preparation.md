# Pico H → USB → Pi: подготовка программной части

**Статус 19.10.2026:** API/Cloudflare-срез зафиксирован коммитом `313bcb0`, без `opencode.jsonc` и секретов, push/merge не выполнялись. Подготовлены [MicroPython-прошивка](../../../firmware/pico_h/README.md), [Python-приёмник](../../../server/pico_receiver/README.md), USB v1 и отдельный DEVICE-адаптер защищённого API/Android. Pico/Pi/сенсоры ещё не куплены, физическая работоспособность **не подтверждена**. Интеграция проверяется только в изолированных БД; симуляторная история/FCM не получают fixture-данных.

**Продолжение 20.10:** adapter сохранён в `c9a0dc4`, DEVICE-policy/events/FCM — в `f72f101`. Firmware **0.2.0** с WDT по прогрессу цикла, bounded per-resource recovery, explicit I2C timeout/ACK и сервисным GP15 при холодном старте сохранена отдельным последующим коммитом `add Pico watchdog and bounded sensor recovery`. [Software evidence](verification-2026-10-20-pico-watchdog.md), [безопасное обслуживание/приёмка](../../../firmware/pico_h/RECOVERY.md). Native hardware reset и восстановление шин пока не подтверждены.

Firmware-коммит — `25ca6c0`, последующий [локальный backup/restore пары SQLite](../../../server/site_simulator/BACKUP.md) — `ec1ca3c`: source/board/archive/sequence/cursor сохраняются, rollback старой очереди push блокируется persistent review, снятие guard требует post-restore кадра. [Проверки](verification-2026-10-20-backup-restore.md) — только временные software DB, не hardware/рабочая история. Далее начат отдельный [fixture fault/soak](verification-2026-10-20-fault-soak.md).

## 1. Граница этого этапа

Pico только читает SHT35 (GP0/GP1), SEN0308 (GP26), DS18B20 (GP2 + 4.7 kΩ). Все датчики — 3.3 V, перед физическим включением сверить полученные модули по [инструкции сборки](assembly.md). Raspberry Pi принимает USB, позже станет владельцем SQLite/API/FCM. Никаких секретов/сервера на Pico и обязательного промежуточного домашнего ПК в конечной системе.

Текущий результат — изолированный acquisition archive и **адаптер DEVICE → защищённый API → Android** с явным выбором одного источника, board/archive pinning, raw/uncalibrated UI и предыдущими значениями при отсутствии свежих кадров. На POCO F3 проверен software fixture → отдельная SQLite → API с авторизацией → APK через ADB reverse; это не hardware evidence и не повтор HTTPS/LTE. [Проверки интеграции](verification-2026-10-19-device-adapter.md). Физических кадров пока не было.

## 2. USB v1 — опрос, а не очередь старых показаний

USB CDC, номинально 115200, UTF-8 NDJSON, один JSON на строку, LF или CRLF. Pi каждые 5 s выдаёт новый случайный 128-bit `request_id`, Pico **после его получения** заново читает датчики и отвечает с тем же ID. Никаких backlog/sample replay, RTC-UTC от Pico или автозамены измерений демо.

Запрос (приведённый nonce — только пример):

```json
{"protocol":"agro-pico","version":1,"type":"read","request_id":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}
```

Ответ — структура [явной fixture](../../../server/pico_receiver/fixtures/uncalibrated-v1.jsonl):

```json
{
  "protocol": "agro-pico", "version": 1, "type": "sample", "firmware": "0.1.0",
  "request_id": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
  "board_id": "0011223344556677", "boot_id": "11111111111111111111111111111111",
  "sequence": 0, "ticks_ms": 4000,
  "readings": {
    "air_temperature": {"unit":"celsius","status":"ok","value":23.75},
    "air_humidity": {"unit":"percent","status":"ok","value":61.25},
    "soil_temperature": {"unit":"celsius","status":"ok","value":18.5},
    "soil_moisture": {"unit":"percent","status":"uncalibrated","value":null,
                      "raw":30000,"dry_raw":null,"wet_raw":null}
  }
}
```

Это **не настоящие замеры** и не готовые опорные значения калибровки.

| Поле/ограничение | Контракт |
|---|---|
| `board_id` | `machine.unique_id().hex()`, 8..16 bytes lowercase hex, задаётся host явно; не первый автоматически найденный порт |
| `boot_id` | 16 случайных bytes hex на запуск `main.py`; новый boot допускает sequence=0 |
| `sequence` | Целое 0..2³¹−1, увеличивается на каждый ответ; пропуски допустимы, повтор/уменьшение отклоняются durable store |
| `ticks_ms` | Диагностический монотонный счётчик MicroPython с wrap, не UTC/абсолютный uptime; для свежести/дат графика не используется |
| Метрики | Ровно четыре перечисленных; temperature в celsius, humidity/soil relative index в percent |
| Значения | Только конечные числа, не boolean; air −40..125 °C, DS18B20 −55..125 °C, индексы 0..100 |
| `status` | `ok` с числом, `error` с null; только почва допускает `uncalibrated` с null/raw |
| SEN0308 raw | `read_u16` 0..65535; rails 0/65535 дают error, floating/disconnect по одному ADC значению гарантированно не определяется |
| Калибровка | Без двух реальных опор нет процента; для `ok` опоры передаются в frame и host повторно проверяет формулу/округление |
| Размеры | Запрос максимум 256 символов ASCII-структуры, ответ максимум 2048 bytes; oversize строка отбрасывается целиком до LF |
| Валидация host | Strict keys/version/type, duplicate JSON keys, malformed UTF-8, NaN/Infinity, неизвестные unit/metrics/status отклоняются |

У SHT35 проверяются оба CRC-8 (poly 0x31, init 0xFF), используется single-shot 0x2400 + ожидание 16 ms. DS18B20 — новое преобразование + 750 ms и штатный CRC scratchpad `ds18x20`. Без найденного/однозначного DS18B20 не выбирается случайный зонд. Неисправность одного датчика не превращает остальные в демо/нули.

## 3. Время и недоступность

Pi измеряет request/response по monotonic clock; допустимый общий roundtrip ≤ 3 s, внутри него включены преобразования датчиков. Новый случайный nonce не позволяет принять старую строку USB-буфера за текущую. Буфер очищается перед запросом, boot/REPL/несоответствующие ответы не продлевают deadline; дополнительно ограничен общий объём шума на запрос. Это защита от случайной задержки/replay, **не криптографическая аутентификация** вредоносного устройства: физический USB/сервисный пользователь — доверенная граница, board ID не секрет.

Сохраняются host `requested_at`/`received_at` UTC и roundtrip, а не выдуманное `measured_at` на Pico. Это время приёма свежего обмена (в пределах до 3 s от измерения), а не точное сенсорное UTC; часы Pi должны синхронизироваться ОС. Скачок wall clock внутри обмена > 0.5 s или уход назад отклоняется. После reset Pico не требуется восстановление «сенсорного UTC».

При USB disconnect/timeout/invalid frame не пишутся новые frames/нулевые значения и не переписывается время последнего принятого. API при отсутствии кадров >15 s/ошибке archive переводит прежние числа в `stale`, сохраняет их исходное время, raw и историю. Ошибка одного сенсора отличается от отсутствия USB-кадров. На Pico нет архива, поэтому выключенный Pi оставляет честный разрыв, а не backfill после включения. API/Android отказываются считать будущие/просроченные кадры свежими. Уход host clock назад между кадрами блокирует импорт до исправления времени/некорректного archive оператором; автоматического переписывания дат или пропуска плохих кадров нет.

## 4. Изоляция

- `server/pico_receiver/data/pico.sqlite3` — отдельная ignored acquisition БД, не `site_simulator/data/telemetry.sqlite3`.
- Перед DDL проверяются application ID, версия и source mode; чужая SQLite и смешение fixture/hardware отвергаются. Frame/high-water sequence записываются одной транзакцией; rollback не продвигает dedup.
- Raw frames — 7 дней, durable sequence ledger — переживает reopen/очистку старых frames. Latest timestamp меняется только при принятом новом frame, не при GET/retry/reconnect.
- `--check-fixture` проверяет только формат и **не открывает** serial/SQLite; `freshness_verified=false`. Тестовые транспорты/БД находятся только в tests/tmp, не запускаются в рабочем сервере. Автоматического fixture fallback нет.
- Ни приёмник, ни firmware не отправляют push. Существующие тестовые FCM thresholds симулятора не переносим на некалиброванные физические значения автоматически. Подготовлена отдельная [операторская policy DEVICE](../../../server/site_simulator/DEVICE_EVENTS.md), без неё события и DEVICE FCM выключены; fixture никогда не отправляет FCM.
- API читает acquisition через `mode=ro`, повторно валидирует frames и хранит cursor/данные атомарно в отдельной source/board/archive-pinned БД. Замена archive требует осознанного нового API-хранилища; автоматического смешивания нет.
- Android фиксирует source/board в build config, проверяет origin/device каждого ответа, разделяет credential/cache keys и SQLite-файлы (`greenhouse-fixture-…`, `greenhouse-device-…`). Fixture крупно помечена как искусственная. Для `device`/`fixture` нет автоматического наследования simulator alarm rules; FCM только на `device` с явной policy/server/phone opt-in.

## 5. После покупки и следующий программный срез

1. Зафиксировать stable MicroPython UF2/version, проверить imports/USB stdin/stdout, board ID и первый опрос на коротком USB без датчиков: ошибки явные, не fabricated values.
2. Подключить по одному SHT35/DS18B20/SEN0308, проверить адрес/ROM/CRC, датчиковые диапазоны и сравнение с контрольным термометром. Зафиксировать реальные raw и опоры почвы.
3. Проверить всю цепочку 5+2 м, питание/перезапуски, unplug/replug, Pico/Pi reboot, зависшую I2C/OneWire шину, длительную работу. Watchdog/bus recovery подготовлены в firmware 0.2.0, но пока проверены только CPU-моделями. Сначала подтвердить надёжность железа, потом считать установку готовой.
4. Адаптер/raw UI зафиксированы в `c9a0dc4`; программно подготовлены отдельные DEVICE-пороги/USB-watchdog/outbox/FCM. Следующий этап — проверка всей цепочки с реальными датчиками, выбор собственных опор/порогов и настоящие DEVICE-уведомления. Публичного endpoint произвольной загрузки frames нет.
5. Перенести сервисы на Pi, проверить OS time sync, systemd/ограниченные права по [подготовленным шаблонам](../../../deploy/raspberry-pi/README.md), затем постоянный Cloudflare hostname при наличии домена. Runtime Pi/systemd не проверен текущими fake-тестами.

## Первичные источники

- [MicroPython RP2 quick reference: USB REPL, I2C, ADC, OneWire](https://docs.micropython.org/en/latest/rp2/quickref.html).
- [MicroPython DS18X20: scratchpad CRC и тип исключения](https://github.com/micropython/micropython-lib/blob/master/micropython/drivers/sensor/ds18x20/ds18x20.py), [OneWireError](https://github.com/micropython/micropython-lib/blob/master/micropython/drivers/bus/onewire/onewire.py).
- [Sensirion SHT3x driver: single-shot 0x2400 и преобразования](https://github.com/Sensirion/embedded-sht/blob/master/sht3x/sht3x.c).
- [DFRobot SEN0308: 3.3–5.5 V питание, 0–2.9 V выход, распиновка](https://wiki.dfrobot.com/Waterproof_Capacitive_Soil_Moisture_Sensor_SKU_SEN0308).

[87 software-тестов и точная точка продолжения](verification-2026-10-19-pico-preparation.md); наличие исходников пока не доказывает работу физической установки.
