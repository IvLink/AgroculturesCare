# Симулятор участка на ПК

FastAPI/SQLite, одна зона `zone-1`, устройство `simulator-1`, четыре симулируемых показателя. GPIO, аккаунтов и push нет; погоду Android получает отдельно из OpenWeather.

## Запуск (PowerShell из корня репозитория, Python 3.11+)

```powershell
python -m venv server/site_simulator/.venv
& server/site_simulator/.venv/Scripts/python.exe -m pip install -r server/site_simulator/requirements-dev.txt
& server/site_simulator/.venv/Scripts/python.exe -m uvicorn agro_site.app:app --app-dir server/site_simulator --host 127.0.0.1 --port 8000
```

Остановка — `Ctrl+C`. SQLite: `server/site_simulator/data/telemetry.sqlite3` (игнорируется Git), альтернативный путь — `SITE_SIMULATOR_DB`. Один процесс/worker: несколько workers запустят несколько циклов симуляции. Замеры создаются каждые 5 секунд независимо от Android. Сырые данные хранятся 7 дней; API отдаёт окно 1–24 часа с последней реальной точкой показателя в пятиминутном интервале, без интерполяции и заполнения прошедших суток.

## Телефон через USB

В другом терминале из корня:

```powershell
adb reverse tcp:8000 tcp:8000
./gradlew.bat :androidApp:assembleDebug
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

Debug по умолчанию использует `http://127.0.0.1:8000` через ADB. После переподключения повторите `adb reverse`. Откройте «Участок» → «Обновить». `install -r` сохраняет данные/модели.

В игнорируемом `local.properties` можно задать `GREENHOUSE_API_BASE_URL` и `GREENHOUSE_ZONE_ID` (по умолчанию `zone-1`). Или передать `-PsiteApiBaseUrl=http://127.0.0.1:8000` при сборке. Явное пустое значение (`-PsiteApiBaseUrl=`) выбирает встроенное демо. Ошибка REST **никогда** не переключает источник на демо. Release пока без серверного URL и cleartext HTTP — это локальный debug-срез.

Для доверенной LAN используйте `--host 0.0.0.0` и IP ПК в debug URL, общую сеть и разрешение firewall. API **без авторизации**, включая управление сценарием: не открывайте в интернет или недоверенную сеть.

## API v1

Swagger: `http://127.0.0.1:8000/docs`.

- GET `/health`, `/api/v1/zones`.
- GET `/api/v1/zones/zone-1/snapshot?hours=24`: согласованные текущие показания и история, используется Android.
- GET `/api/v1/zones/zone-1/current`, `/api/v1/zones/zone-1/history?hours=24`.
- GET/POST `/api/v1/simulator`: сценарий.

Snapshot: `schema_version: 1`, `origin: "simulator"`, `zone`, `device`, `scenario`, `generated_at`, `readings`, `history`. Замер: `sensor_id`, `device_id`, `zone_id`, `metric`, `unit`, `value`, `measured_at`, `quality`.

- Метрики: `air_temperature`, `air_humidity`, `soil_temperature`, `soil_moisture`.
- Единицы: `celsius` / `percent`. Почвенная влажность — относительный индекс, не калиброванный VWC.
- Время: RFC3339 UTC; `generated_at` не заменяет `measured_at`.
- Качество: `current`, `stale`, `error`, `not_installed`. Отсутствие — `null`, не ноль.

## Сценарии

```powershell
Invoke-RestMethod -Method Post -Uri http://127.0.0.1:8000/api/v1/simulator -ContentType application/json -Body '{"scenario":"hot_and_dry"}'
```

Доступны `normal`, `hot_and_dry`, `stale` (на 5 часов раньше), `not_installed`, `sensor_error`, `missing_data` (новых замеров нет, прежние устарели), `connection_error` (HTTP 503). Сценарий сохраняется в SQLite. После изменения обновите экран телефона; `normal` возвращает обычные замеры.

**Отключение:** после успешной загрузки остановите сервер и обновите экран. Значения, время и график сохраняются, появляется ошибка связи и «Предыдущие замеры»; карточки показывают «Предыдущий замер», не «Актуально». События по предыдущим данным не пересчитываются. Запустите сервер и обновите экран — успешный ответ снимает пометки.

Последний успешный набор датчиков и график теперь сохраняются в Android SQLite отдельно для адреса сервера и зоны. При ошибке API после полного перезапуска приложение восстанавливает их с исходным временем и пометками «Предыдущие замеры» / «Предыдущий замер». Актуальными они становятся только после нового успешного ответа. Погода и события из дискового cache не восстанавливаются как свежие; окно графика ограничено последними 24 часами на момент открытия. Если cache отсутствует или повреждён, остаются ошибка и повтор, без демо-подстановки. Сохранение начинается после успешной загрузки этой версией APK; старый график сам по себе не заменяет полный набор. Фонового polling в Android нет.

## Проверки

Из `server/site_simulator`: `./.venv/Scripts/python.exe -m pytest -q`.

[Результаты host/device и реального цикла](../../docs/plans/current/verification-2026-10-12.md).
