# Авторизация API: локальная проверка и блокер Cloudflare — 19.10.2026

**Исторический локальный checkpoint до включения VPN.** Позже в этот день сетевой блокер снят и проверен настоящий HTTPS/LTE: [актуальное продолжение и оставленный стенд](verification-2026-10-19-cloudflare.md). Ниже зафиксированы исходные проверки и состояние до продолжения, не текущий статус туннеля.

## Итог и границы

Авторизация реализована для одной зоны. Настоящие ПК → USB/ADB reverse → обычный APK на POCO F3: привязка, чтение без notification permission/при выключенных push, отзыв, предыдущие значения/история после cold launch, повторная привязка. Это **не** проверка удалённого HTTPS. Quick Tunnel не получил hostname из-за таймаута `api.trycloudflare.com:443`; нельзя считать доступ через мобильный интернет выполненным. R2, домен и входящие порты не настраивались.

Код пока не закоммичен, ветка `feature/site-simulator-api`, предыдущий HEAD `4a308ac`. Отдельный `opencode.jsonc` не относится к срезу.

## Контракт

- Индивидуальная привязка API: CLI `python -m agro_site.access code`, 8 символов base32, 5 минут, одно использование. Persistent лимит 10 неверных попыток/минуту. SQLite хранит SHA-256 кода/credential.
- Только `GET /health` и `POST /api/v1/access/pair` без Bearer. Чтения snapshot/current/history/events/zones/rules/push-status — с Bearer. Другая зона — 403, неизвестный/отозванный credential — 401. Credential действует до отзыва/повторной привязки, без автоматического срока истечения; проверена граница истечения **кода**, не истечение долгоживущего credential.
- `/api/v1/simulator`, `/docs`, `/redoc`, `/openapi.json` — 404 даже авторизованному телефону. Сценарий меняется локальным CLI; тесты старого API явно включают fixture-only `allow_simulator_control=True`.
- Привязка API не требует Firebase/FID/notification permission. Push включается отдельно, использует уже выданный API credential и identity. DELETE push не отзывает чтение. Отзыв API отключает push и отменяет pending/inflight очередь, но не может отозвать уже принятое Google сообщение.
- Старые FCM credentials не получают API-права автоматически; upgrade отключает подписки без действующего API grant, не меняя readings/events.
- Android: отдельный no-backup AES-GCM/Keystore файл; AAD привязывает доступ к URL/зоне/назначению. Неэкспортируемый ключ, URL/zone isolation, CAS-инвалидация только отвергнутого credential. Redirects HTTP-клиента отключены, секреты не передаются через URL. Декодирующие/транспортные ошибки привязки не сохраняют credential-bearing cause. Validation HTTP не возвращает входные значения.
- Право чтения отдельно от push opt-in; локальные предыдущие measurements/cache не удаляются при отзыве. SQLite v2/codec v1 и исходные timestamps сохранены.

## Автоматические проверки

Из `server/site_simulator`: `.venv/Scripts/python.exe -m pytest -q` — **151 passed**, одна deprecation warning Starlette/httpx, без failures. Покрыты unauthorized paths, malformed Bearer, wrong zone, default admin/docs denial, HTTPS/loopback и недоверенные forwarded headers, код 299/300/301 секунд, replay/concurrent redemption, persistent rate limit/restart, повторная привязка/отзыв/restart, невозможность reenable push при отзыве между HTTP guard и SQLite transaction, opt-out/read independence и upgrade старой подписки.

Адресный Gradle-прогон:

```powershell
./gradlew.bat :greenhouse:domain:jvmTest :greenhouse:android-data:testAndroidHostTest :greenhouse:ui-flow:testAndroidHostTest :permissions:domain:jvmTest :permissions:ui-flow:testAndroidHostTest :androidApp:testDebugUnitTest :androidApp:assembleDebug :androidApp:lintDebug :shared:assembleAndroidDeviceTest :greenhouse:domain:compileCommonMainKotlinMetadata :greenhouse:ui-flow:compileCommonMainKotlinMetadata --no-parallel --max-workers=1 "-Pkotlin.incremental=false" "-Pkotlin.compiler.execution.strategy=in-process" --continue --console=plain --quiet
```

**287 passed / 1 optional live-probe skipped / 0 failures/errors**; APK, lint, common metadata и test APK собраны. Source sets: domain 133 passed/1 skipped, android-data 29, ui-flow 63, permissions domain 21, permissions ui-flow 25, androidApp 16. Первый повтор 19.10 обнаружил устаревшую fixture-дату FCM `12.10`, которая вышла за семидневный срок receipts: тест переведён на недавнее событие относительно того же wall clock, production pruning не ослаблен. Последний лог: `site_access_gradle_final.log` в approved temp.

Device-фикстуры — **4/4 passed** через прямой `am instrument` (`GreenhouseSiteRecoveryDeviceTest`, `GreenhouseTabNavigationDeviceTest`, `GreenhouseScreenRenderingDeviceTest`), runner `link.agroculturescare.shared.test/androidx.test.runner.AndroidJUnitRunner`. Лог `site_access_device_tests.log`, `OK (4 tests)`. Это отдельный регрессионный fixture-набор; он не подменяет настоящий телефонный API/FCM цикл и не обновляет Gradle connected XML.

## Настоящий HTTP и телефон

- Live `127.0.0.1:8000`: семь путей чтения без credential — 401/no-store; временный host grant — snapshot 24/168 часов 200, wrong-zone 403, admin/docs 404, DELETE push сохраняет чтение, revoke → 401. Credential не печатался/не сохранялся; временный grant отозван. Проверка не вставляла искусственных замеров в live DB.
- Обычный `link.agroculturescare`, POCO F3 `ecbef39a`, Android 13; установка только `adb install -r`, модели/данные сохранены. API pairing при выключенных уведомлениях, затем реальное чтение 24/168 часов.
- Локальный отзыв активного телефонного grant → refresh показывает необходимость привязки и «Предыдущие замеры». Все четыре значения/времени и недельный cache остались исходными. `am force-stop` + повторное открытие подтвердили сохранность; это проверка cache, не FCM после force-stop.
- Cache до/после отзыва и cold launch: тот же payload SHA-256 `31cce698c39cea047161e3224bdefa3a4d94177dabac6fba76e9b6298e266b76`, 260 архивных точек, readings `2026-10-19T13:01:12.144116Z`. Реальная история содержит разрыв, пока сервер не работал; он не заполнялся.
- Повторная привязка выполнена при `POST_NOTIFICATIONS granted=false`: fresh значения получены, permission dialog не запускался. После восстановления прежнего разрешения отдельное «Включить уведомления» успешно подключило FCM **без второго кода**.
- Регрессия настоящего FCM после API-привязки: `hot_and_dry` задавался локальным CLI, затем ADB reverse снят. На обычном телефоне пришли активации перегрева/сухого грунта в `13:06:49Z`; после локального `normal` пришли recovery в `13:08:04Z` с теми же UUID: `8851e95a-3026-4b04-8668-07dd842f716b`, `f0306f6a-6fac-4449-befa-503d3a6e4b26`. Это сервер → Google → телефон без REST-туннеля, **не** свидетельство удалённого доступа к API. Артефакты `site_access_fcm_activation.json`, `site_access_fcm_recovery.json`.
- Вспомогательный ADB pairing helper теперь проверяет foreground MainActivity и единственное поле AgroAI **до** выдачи/ввода кода. Во время подготовки permission revoke завершил процесс; один неиспользованный тестовый код был сразу аннулирован. Рабочие credentials/приватные ключи в evidence не включены.

Артефакты находятся в `C:\Users\vfree\AppData\Local\Temp\opencode`: `site_access_*.png/xml/json`, `site_access_live_checks.py`, `site_access_phone_pair.py`, `site_access_cache_*.sqlite3/json`, Gradle/cloudflared logs. Cache-файлы не содержат API credential; encrypted enrollment не извлекался с устройства.

## Cloudflare: точка продолжения

Бинарный `cloudflared` 2026.10.1 скачан из официального GitHub release; SHA-256 сверён с release asset digest. Запуск:

```powershell
cloudflared tunnel --url http://127.0.0.1:8000 --no-autoupdate --protocol http2
```

19.10, `12:58:53Z`: запрос Quick Tunnel завершился `context deadline exceeded (Client.Timeout exceeded while awaiting headers)`. DNS API возвращает два IPv4; отдельные TLS/443 запросы к обоим адресам дают connect timeout. Документация `developers.cloudflare.com/tunnel/` с того же ПК отвечает 200. Туннель завершён, hostname не получен, API наружу не опубликован. VPN/маршрутизация владельца не менялись.

Далее согласовать сеть/VPN ПК, повторить создание Quick Tunnel, проверить внешний HTTPS и отказ/redirect внешнего HTTP (включая поддельные forwarded headers), собрать APK с временным HTTPS URL, привязать его, проверить refresh/history/offline и FCM по мобильному интернету без USB reverse. Прокси доверять только loopback (`--forwarded-allow-ips=127.0.0.1`), не `*`. Постоянный URL потребует домена; Quick Tunnel — только development test. Не начинать Pico вместо незавершённого удалённого доступа.

## Оставленное состояние

- Защищённый uvicorn работает на `127.0.0.1:8000`, один worker, `normal`, с внешним Firebase Admin key; HTTP access log выключен. Cloudflared завершён после таймаута, публичного адреса нет.
- На POCO установлен последний debug APK с сохранением данных; SHA-256 извлечённого установленного APK совпал со сборкой: `850585c7dcf99574eb6c8884d257f4c1bcd3b9838c802f750c1751c63ede63dc`. В APK не найдены filename Firebase Admin SDK key либо PEM-marker приватного ключа; это адресная проверка, не универсальный аудит всех секретов.
- `adb reverse tcp:8000 tcp:8000` восстановлен. Обычное приложение вновь открыто, привязка пережила обновление APK, refresh успешен, уведомления включены, исходное notification permission восстановлено. Screen stay-awake и VPN не менялись.
- План-validator: **21 document / 117 local links PASS**, `git diff --check` PASS. Изменения не закоммичены; не включать отдельный пользовательский `opencode.jsonc` при будущем коммите.
