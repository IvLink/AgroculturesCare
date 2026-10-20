# Cloudflare Quick Tunnel: настоящий HTTPS → LTE → Android — 19.10.2026

**После проверки:** этот срез зафиксирован коммитом `313bcb0` (без секретов и `opencode.jsonc`), push/merge не выполнялись. Ниже — evidence и состояние на момент проверки; дальнейшая [Pico-подготовка](pico-preparation.md) идёт отдельным срезом.

## Результат

Владелец включил VPN **на ПК**. Прежний таймаут `api.trycloudflare.com:443` исчез; cloudflared 2026.10.1 в `15:32:27Z` получил временный HTTPS hostname. Обычный APK на POCO F3 привязан по коду, получает реальные текущие измерения симулятора и историю 24/168 часов через мобильную LTE-сеть, **без ADB reverse, Wi-Fi и VPN на телефоне**. USB использовался только для установки/ADB UI/evidence, не как сетевой транспорт приложения.

Это временная проверка без домена и Cloudflare account. R2 bucket/модели не менялись, входящие порты роутера не открывались. Долговременная доступность, автозапуск и постоянный hostname не подтверждены/не настроены. Конечный сервер — Raspberry Pi; ПК пока временный стенд.

## Внешняя защита

Production-код после [локальной проверки API](verification-2026-10-19-api-access.md) не менялся. Uvicorn слушает только `127.0.0.1:8000`, proxy headers доверены только loopback, access log выключен. cloudflared запущен с `tunnel --url http://127.0.0.1:8000 --no-autoupdate --protocol http2`. Hostname передан сборке через `-PsiteApiBaseUrl=https://…trycloudflare.com`, не записан как постоянный адрес в исходники/`local.properties`.

Настоящие запросы по внешнему URL:

- `GET /health` — 200; snapshot/current/history/events без credential — 401/no-store.
- Удалённая привязка коротким кодом — 200, повтор кода — 400. Код выдавался только локально, code/credential не печатались и не сохранялись в артефактах.
- Авторизованные snapshots 24/168 часов — 200, валидная metadata/detail и реальные точки (на момент проверки 68/156). Другой zone — 403.
- Docs/Redoc/OpenAPI и GET/POST управления симулятором — 404 даже с валидным Bearer.
- DELETE push — 200, право чтения сохраняется; локальный отзыв временного host grant → удалённое чтение 401. Тестовый grant отозван в `finally`.
- Обычный внешний HTTP GET snapshot и POST pairing (без отправки секретов) — 403. Поддельные `X-Forwarded-Proto: https`, `X-Forwarded-For: 127.0.0.1` и `Forwarded` это не обходят: также 403.
- Независимый HTTP fetch из tool runtime (не из сети ПК) подтвердил health 200, anonymous snapshot 401, docs/admin 404.

Артефакт `site_tunnel_http_evidence.json`: 21 успешная проверка, без credentials/кодов; `site_access_cloudflared_vpn.log`: hostname и зарегистрированное HTTP/2 соединение. Действительный адрес находится в этом локальном логе и BuildConfig установленного APK. Он временный, не секретный, но становится недействительным после остановки/нового запуска cloudflared.

## Настоящее приложение и сохранность данных

POCO F3 / Android 13 / `ecbef39a`; установка только `adb install -r`. Android connectivity: active default network MOBILE/LTE, VPN/Wi-Fi не использовались; `adb reverse --list` пуст. Привязка через новую HTTPS-область выполнена без включения push. Новый URL имеет отдельные enrollment/cache; прежний loopback cache не удалялся и не подставлялся вместо нового.

1. Датчики получили fresh значения с исходными timestamps. Выбор 24 часа → 7 дней получил настоящую серверную историю; длинные разрывы не заполнялись.
2. Настоящий uvicorn остановлен (после проверки owning process/command line), cloudflared оставлен с тем же URL. Refresh получил ошибку сервиса, сохранил все четыре значения/времена/историю и «Предыдущие замеры».
3. Offline переключение 7 дней → сутки → 7 дней сохранило исходные данные и отметку предыдущей истории. График и полное недельное окно оставались доступны.
4. `am force-stop` → cold launch обычного приложения при остановленном backend восстановил предыдущие измерения из SQLite; enrollment также сохранился, повторного кода не потребовалось.
5. JSON evidence cache до/после outage/после cold launch совпадают полностью. HTTPS cache-key digest `a6871ee4b6144c22fe6ddef84023ac3395d8adbda930d8601197214ed8f79ea6`; payload SHA-256 `486a97054ef649e89e483c2b0b4e3e948bc906cb06971e198bf468e442e095ba`, 208 точек, время readings `2026-10-19T15:35:08.528749Z`. Прежний loopback payload тоже остался неизменным. Failed loads не переписали timestamps/cache и не включили демо.
6. Тот же uvicorn вновь запущен; refresh по тому же публичному URL вернул fresh данные и снял previous/error, без нового кода. Это настоящий удалённый цикл, не host/device fixture.

Артефакты в approved temp: `site_tunnel_initial_unpaired`, `site_tunnel_mobile_*`, `site_tunnel_offline_*`, `site_tunnel_cache_before_offline`, `site_tunnel_cache_after_offline`, `site_tunnel_cache_after_cold` (`png/xml/json/sqlite3` по типу проверки).

## Сборка и тесты

Повторён полный адресный Gradle-прогон из локального API evidence с новым `-PsiteApiBaseUrl=https://…trycloudflare.com`: domain/android-data/ui-flow/permissions/Android host tests, debug APK, lint, shared test APK, common metadata — PASS. 287 host passed / 1 optional live probe skipped / 0 failures/errors; лог `site_tunnel_gradle.log`. Финальный повтор pytest — 151 passed, одна deprecation warning Starlette/httpx. Ранее в этот день регрессионные device fixtures прошли 4/4; HTTPS/LTE проверки выше выполнены отдельно на обычном приложении. Plan validator — 22 documents / 123 local links PASS; `git diff --check` PASS.

## FCM и открытие события через HTTPS

После HTTPS-привязки отдельно нажато «Включить уведомления», без второго кода. `hot_and_dry` задавался локальным CLI, приложение ушло в background кнопкой Home. На телефоне пришли активации перегрева/сухого грунта в `15:37:25Z`, затем после локального `normal` — recovery в `15:38:40Z` с теми же UUID: `4fc5e860-8d84-420c-9e8c-ef8acd389392`, `ab62fe3e-41ae-44ec-9e35-a44867bf03c2`.

Настоящее нажатие на уведомление (MIUI сначала раскрыл группу, затем выбрано дочернее событие) открыло обычную MainActivity/«Участок» и обновило свежие показания через тот же HTTPS URL на LTE, без reverse. `dumpsys window`/UI подтвердили именно приложение, не только раскрытую шторку. Артефакты: `site_tunnel_fcm_activation.json`, `site_tunnel_fcm_recovery.json`, `site_tunnel_notification_opened.png/xml`, `site_tunnel_final_current.png/xml`.

## Оставленный стенд

- uvicorn и cloudflared работают; сценарий `normal`, один worker, приватный Firebase Admin key вне репозитория. Публичный API требует авторизацию; административные HTTP endpoints не открывались.
- Последний debug APK установлен с сохранением данных; SHA-256 извлечённого APK совпал со сборкой: `36c3dae5cce4cb5900ef9d083de18d62867820dbf269e398ffb96349f73d4f6f`. В APK не найдены filename Firebase Admin SDK key или private PEM-marker (адресный scan, не универсальный аудит всех секретов).
- На телефоне VPN/Wi-Fi выключены, LTE активен, список ADB reverse пуст; app привязан, push включены, fresh readings отображаются. Настройка USB stay-awake осталась `0`.
- Срез не закоммичен/pushed/merged. `opencode.jsonc` не трогался; актуальная точка продолжения — [основной план](README.md).

## Границы и продолжение

- Постоянный адрес требует домена на Cloudflare. После перезапуска Quick Tunnel потребуется новый URL, пересборка debug APK и отдельная привязка по этому URL; не обещать постоянный адрес текущей сборки.
- На текущем ПК VPN следует оставить включённым; сервер/туннель должны работать. Это не автозапуск и не 24/7 production deployment.
- Приватный Firebase Admin key остаётся вне Git/APK/чата. Одноразовый код передан приложению локально; API credential хранится в Keystore/no-backup, не BuildConfig. `opencode.jsonc` — отдельное изменение владельца.
- Длительный idle/reboot, настоящая FID rotation и FCM после Android force-stop не подтверждаются этой проверкой. При тесте force-stop проверяли только cache после явного запуска приложения.
- Следующее: зафиксировать законченный срез API/Cloudflare (без `opencode.jsonc`/секретов), затем подготовить протокол USB Pi ↔ Pico H, приёмник и отдельную Pico-прошивку. Физическая сборка/калибровка после покупки.

**Последующее состояние 19.10:** API/Cloudflare зафиксированы в `313bcb0`. После изолированной DEVICE/fixture-проверки на телефоне снова установлен обычный HTTPS APK; текущий SHA-256 `2e3a8dc8802119629751d74db740986db6b5087c395ca0be1dc09a0683ec4744` совпал с установленным. Старые API-привязка/push opt-in сохранены, свежие readings получены без ADB reverse. Это замена APK, не повтор нового полного FCM-прогона. [Новый срез, артефакты и точка продолжения](verification-2026-10-19-device-adapter.md).

**После продолжения DEVICE-событий:** адаптер сохранён в `c9a0dc4`; последний установленный обычный HTTPS APK — SHA-256 `7946febfb0e76ff7dea2ddc7d9b11e1c448e4f128816cd134f501f14c6f1b072`, установленный hash совпал. Прежние привязка/push opt-in сохранены, fresh readings/пустой reverse/анонимный HTTPS 401 проверены; новый полный FCM-прогон не выполнялся. [Актуальное evidence](verification-2026-10-19-device-events.md).

**Состояние 20.10 после перезапуска среды:** harness отменил прежние uvicorn/cloudflared процессы. При backup/restore-проверке read-only status показал: 8000 не слушает, cloudflared процессов 0. Эти процессы не перезапускались, новый URL/APK не создавались; исходная telemetry SQLite и телефонные данные не изменялись. Для нового живого HTTPS/LTE стенда нужен отдельный запуск, при новом hostname — сборка/привязка этого URL. [Текущий backup-срез и точка продолжения](verification-2026-10-20-backup-restore.md).
