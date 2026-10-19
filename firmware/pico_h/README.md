# Pico H: прошивка чтения датчиков и watchdog/recovery (MicroPython)

**Это подготовка без оборудования, не проверенная физическая установка.** Драйверы/USB loop проверены на CPython с явными fake I2C/ADC/OneWire. Прошивка ещё не загружалась на настоящий Pico; USB-питание, распиновку конкретных модулей, MicroPython runtime и калибровку предстоит проверить после покупки.

Pico только считывает датчики и отвечает Pi через USB CDC. Здесь нет Wi-Fi, API credential, Firebase, HTTP, управления поливом или истории. Сервер/авторизация/FCM остаются на Pi; сейчас их временно заменяет ПК.

## Контакты выбранной сборки

| Устройство | Pico H | Примечание |
|---|---|---|
| SHT35 SDA/SCL | GP0 / GP1, I2C0, 100 kHz | Адрес 0x44 по умолчанию; 0x45 только по конкретному модулю |
| SEN0308 signal | GP26 / ADC0 | `read_u16()`, относительный индекс после ручной калибровки |
| DS18B20 data | GP2 | Три провода, резистор 4.7 kΩ между DATA и 3V3 |
| Сервисный вход (не датчик) | GP15 | Вход с подтяжкой; GP15 → GND при холодном старте оставляет REPL без WDT/измерений |
| Питание всех датчиков | 3V3 OUT и GND | Не VBUS/5 V, не EN/VREF; ADC нельзя подавать больше 3.3 V |

Сверять маркировку купленных модулей/проводов. Подробная [сборка без пайки](../../docs/plans/current/assembly.md). Полученный USB-кабель/удлинитель проверяются отдельно, сначала короткий кабель на столе. Не подключать питание при монтаже.

## Установка — после появления Pico

1. Установить **официальный RP2 MicroPython для Raspberry Pi Pico (RP2040)**, не Pico W/Pico 2. Следовать [инструкции MicroPython](https://docs.micropython.org/en/latest/rp2/tutorial/intro.html); MicroPython latest docs могут описывать development build, версию реально установленного stable UF2 записать в bench evidence. Включать BOOTSEL/записывать UF2 только на выбранную физическую плату.
2. В отдельном инструментарном venv установить `mpremote`. Остановить приёмник, чтобы он не занимал USB-порт. В примерах `COM7` — **заменяемый пример**, на Pi использовать собственный `/dev/serial/by-id/...`.
3. Для безопасной записи/обновления **обесточить Pico**, соединить **GP15 с GND**, затем подключить USB. Это сервисный вход, не вывод питания и не номер клеммы/контакта 15: сверить именно маркировку GP15 своей платы. При таком холодном старте `main.py` не включает WDT/измерения. На уже работающем WDT нельзя рассчитывать, что Ctrl+C/soft reset его отключит.
4. Из корня проекта получить и записать board ID (не секрет), загрузить семь файлов, `main.py` последним. Для существующей установки сначала сохранить и перенести **свой** config/ROM/калибровку: не затирать реальные опоры файлом с `None`.

```powershell
mpremote connect COM7 exec "import machine; print(machine.unique_id().hex())"
mpremote connect COM7 fs cp firmware/pico_h/pico_recovery.py :pico_recovery.py
mpremote connect COM7 fs cp firmware/pico_h/pico_sensors.py :pico_sensors.py
mpremote connect COM7 fs cp firmware/pico_h/pico_device.py :pico_device.py
mpremote connect COM7 fs cp firmware/pico_h/pico_hardware.py :pico_hardware.py
mpremote connect COM7 fs cp firmware/pico_h/pico_runtime.py :pico_runtime.py
mpremote connect COM7 fs cp firmware/pico_h/pico_config.py :pico_config.py
mpremote connect COM7 fs cp firmware/pico_h/main.py :main.py
mpremote connect COM7 exec "import machine; machine.reset()"
```

5. Пока GP15 соединён с GND, проверить imports/API/версию UF2 и config. Затем обесточить Pico, снять сервисную перемычку и подключить снова: штатно `main.py` запускает WDT и USB acquisition. Все изменения проводов — только без питания.

Нужны RP2 `machine.WDT`, `machine.I2C(..., timeout=...)`, `Pin.OPEN_DRAIN`, `time.ticks_ms/ticks_diff`, `onewire`, `ds18x20`, `select`, `json`, `math`, `os.urandom`. Интерфейсы сверены с исходниками MicroPython **v1.29.0**, но UF2 на плате пока не установлен/не проверен. Нельзя молча игнорировать неподдерживаемый timeout или работать без WDT вместо исправления версии. Никаких произвольных debug-print в USB stdout: REPL/boot noise host отбрасывает, измерения — только по challenge.

WDT включён по умолчанию (8000 ms); это **не** разрешённый возраст кадра: host по-прежнему отклоняет roundtrip >3 s. Он питается только после завершённого шага USB-цикла, в том числе idle без Pi. Таймеры/IRQ, датчиковые операции и recovery callbacks WDT не кормят. Ошибки одного сенсора не вызывают бесконечные reboot, если цикл жив; зависшие read/convert/write и неизвестные fatal errors оставляют WDT без feed. [Алгоритм, пределы и аппаратная приёмка](RECOVERY.md).

## Настройка `pico_config.py`

- `SHT35_ADDRESS`: только фактический адрес 0x44/0x45, без автоподстановки другого датчика.
- `DS18B20_ROM`: `None` допускает ровно один найденный DS18B20 (family 0x28). При двух зондах нужен точный ROM нужного; отсутствующий/неоднозначный зонд даёт null/error, не произвольный выбор.
- `SOIL_DRY_RAW`, `SOIL_WET_RAW`: изначально `None`. Получать по **своему** сенсору/питанию/грунту, записывая условия сухой/увлажнённой опоры. Диапазон `read_u16` 0..65535, не Arduino 0..1023. Минимальное расстояние опор 1000 кодов (около 50 mV при 3.3 V), иначе конфигурация отклоняется. Не копировать числа из fixture или чужого скетча.
- `WATCHDOG_ENABLED=True`, `WATCHDOG_TIMEOUT_MS=8000` (допустимо 4000..8388 ms). `False` — только явная настройка диагностики; она не выключает уже запущенный WDT, необходим настоящий reset/снятие питания. Сервисная перемычка при холодном старте безопаснее обновления активного WDT через Ctrl+C.
- `I2C_TIMEOUT_US=50000` (1000..100000), `RECOVERY_FAILURE_LIMIT=3` (1..10), `RECOVERY_RETRY_MS=5000` (1000..60000). Recovery выполняется только на последующем запросе после серии ошибок, с ограничением частоты; значения/ROM/опоры не подменяются.

Без калибровки SEN0308 выдаёт `status=uncalibrated`, `value=null`, реальный `raw`; процента/тревоги «сухо» нет. С опорами — `clamp(100*(raw-dry)/(wet-dry),0,100)`, округление 0.01. Это **относительный индекс**, не VWC и не агрономическая рекомендация. Raw/обе опоры передаются для прослеживаемости. Значение ADC 0/65535 считается ошибкой rail, но промежуточный raw сам по себе **не доказывает**, что аналоговый датчик подключён: отсутствие/floating input проверяется на стенде.

При каждом запросе SHT35 получает команду 0x2400 (обязателен ACK обоих байтов) и ожидание 16 ms; CRC-8 проверяется для обоих слов. DS18B20 запускает новое преобразование, ожидает 750 ms и использует CRC-проверку библиотеки. Ошибки датчика дают null/error только его показателям; старые/нулевые значения не придумываются. После серии ошибок I2C восстанавливается ограниченными open-drain импульсами/STOP и SHT soft reset, OneWire пересоздаётся с обязательным presence, ADC — на том же GP26. Никакого power-cycle через GPIO или автоматической калибровки.

## Протокол и host

Pi запрашивает **новое** измерение каждые 5 секунд с новым случайным request ID. Pico не рассылает накопленные старые замеры и не объявляет свой ticks счётчик UTC. [USB v1, время, границы и тесты](../../docs/plans/current/pico-preparation.md), [приёмник](../../server/pico_receiver/README.md).

Подготовлены отдельный acquisition archive, DEVICE-адаптер защищённого API/Android и явная operator policy событий/FCM; рабочая симуляторная БД для fixture не используется. Firmware **0.2.0**, wire protocol по-прежнему **v1**. Ни firmware recovery, ни native WDT reset пока не проверены на железе; software evidence не заменяет аппаратную приёмку.
