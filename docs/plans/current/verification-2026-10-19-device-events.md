# DEVICE policy, события, USB-watchdog и FCM — 19.10.2026

## Что зафиксировано и что продолжено

- Готовые firmware/Pico receiver/DEVICE adapter сохранены отдельным коммитом **`c9a0dc4`** (`prepare Pico USB acquisition and isolated DEVICE API integration`, 74 файла). `opencode.jsonc`, секреты, SQLite, APK, venv/cache не включены; push/merge не выполнялись.
- После коммита подготовлен и проверен новый срез: явная operator policy → пороговые/USB episodes → прежний durable outbox/FCM → Android event/notification presentation. По разрешению владельца он сохранён отдельным коммитом после `c9a0dc4` с сообщением `add explicit DEVICE event policy USB watchdog and FCM support`; `opencode.jsonc`, секреты и локальные артефакты исключены. Push/merge не выполнялись.
- Настоящих Pico/Pi/сенсоров пока нет. Ни тесты, ни шаблоны не подтверждают MicroPython/USB/питание/калибровку, runtime Pi/systemd или настоящую DEVICE → FCM доставку. Симуляторные FCM/HTTPS были проверены ранее [отдельно](verification-2026-10-19-cloudflare.md).

## Реализация

1. `SITE_DEVICE_POLICY` — локальный JSON своей платы, strict schema/версии/чисел/полей/duplicate keys. По умолчанию **нет** DEVICE-правил и sender. Симулятор сохраняет прежние test rules, их автоматического переноса на DEVICE нет.
2. `overheat`, `cold_soil`, `dry_soil` получают явные пороги, hysteresis и времена activation/recovery. Dry-soil rule требует именно реальные dry/wet raw своей калибровки; raw/null/другие опоры/ошибки не становятся сухостью или нормой.
3. `usb_disconnected` — отдельный durable эпизод отсутствия свежих кадров, включая ситуацию до первого кадра. Grace timeout + activation duration, stable UUID, восстановление только по новым непрерывным кадрам. GET/повтор latest/timer не подтверждают recovery, gap/clock rollback не закрывают эпизод. Receiver/archive fault не объявляется аппаратно доказанным обрывом кабеля.
4. USB event не добавляет пятую сенсорную метрику и не выдумывает число: metric/unit/value/thresholds null. Android показывает даты/длительности связи без фиктивных °C/%. Свежие серверные события доступны даже при previous readings или ожидании первого кадра; offline cache не выдаёт их за свежие.
5. Threshold policy fingerprint закреплён в отдельной API DB, чтобы restart не переинтерпретировал старые episodes новыми порогами. `push_enabled` вынесен из fingerprint: server opt-out после restart отменяет pending/inflight, сохраняя данные/эпизоды/привязку. Измерения, cursor, episodes и новые outbox rows коммитятся атомарно.
6. Настоящий sender возможен только для `device` с явным server opt-in и Firebase configuration; телефон отдельно требует permission/opt-in, чтение от них не зависит. Fixture не инициализирует FCM и не добавляет push-outbox даже при наличии policy/key. Старые individual API credentials, revoke/opt-out, retry/lease/dedup сохранены.

[Формат policy, инструкции и эксплуатационные ограничения](../../../server/site_simulator/DEVICE_EVENTS.md). [USB-only шаблон](../../../deploy/raspberry-pi/device-policy.example.json) не содержит агрономических порогов, имеет placeholder платы и push off. [Systemd LoadCredential example](../../../deploy/raspberry-pi/agro-site-push.conf.example) содержит только путь, не приватный ключ; на Pi пока не проверен.

## Итоговая проверка

| Набор | Итог |
|---|---|
| Site API/access/events/outbox и DEVICE policy/watchdog | **191 Python passed**, без failures/skips |
| Pico firmware/fake serial/archive regression | **90 Python passed**, без failures/skips |
| Android host: greenhouse/permissions/app | **306 passed / 1 opt-in live-probe skipped**, 0 failures/errors |
| POCO F3 shared device fixtures | **5/5 passed**, 0 failures/skips |
| Обычный debug APK, lintDebug, common metadata, test APK | PASS |
| CPython compileall, `git diff --check` | PASS |

Android JUnit counts: domain 148 (включая один skipped), android-data 31, ui-flow 65, permissions domain 21, ui-flow 25, app 17. Всего 307 cases, не 307 passed. Python по-прежнему сообщает один Starlette/httpx deprecation warning, не сбой тестов.

Новые проверки: отсутствие defaults/strict invalid policy; duration/hysteresis/gap/unknown, calibrated-vs-raw/mismatched endpoints, pending/active IDs после restart, immutable thresholds и server opt-out. USB grace до первого кадра, sensor error при живой связи, distinct-frame recovery, clock rollback/gap, backlog 500+1 без ложного outage, delayed fresh frames без backdated recovery и atomic rollback с outbox/cursor. Configured DEVICE HTTP проверен на **временной software DB с fake sender**, в том числе push opt-out без потери read-access и revoke → 401; настоящий Firebase при этом не вызывается.

Android tests проверяют null-поля USB wire/model, неверные единицы/подставленные значения, длительности recovery, события при waiting без cache overwrite, отображение без фиктивных чисел и локализованное notification replacement/dedup. Robolectric notification test — **не реальная FCM-доставка**.

### POCO и оставленный стенд

Владелец разрешил и разблокировал POCO F3/Android 13. Новый изолированный device-тест запускает реальный EntryPoint/ViewModel/mapper/screen с явно искусственным USB episode до первого sample, прокручивает именно вертикальный список и проверяет карточку после Activity recreation. Ещё четыре прежних теста проверяют навигацию/рендеринг/потерю связи. Первый прогон нового теста не дошёл до карточки из-за выбора scroll action; test helper исправлен (vertical axis + bounded frame observation), финальный **полный** прогон `OK (5 tests)`.

После тестов установлен обычный **simulator/HTTPS** APK через `adb install -r`, без удаления моделей/данных. На «Участке» подтверждены прежняя привязка, сохранённый push opt-in и fresh readings через прежний Cloudflare URL. ADB reverse пуст; внешний анонимный HTTPS по-прежнему 401. Рабочий backend/scenario/FCM не перезапускались и не переводились в DEVICE; synthetic frames в его историю не вставлялись. Новые реальные уведомления не провоцировались.

APK: `androidApp/build/outputs/apk/debug/androidApp-debug.apk`, SHA-256 **`7946febfb0e76ff7dea2ddc7d9b11e1c448e4f128816cd134f501f14c6f1b072`**; установленный `base.apk` имеет тот же hash.

### Команды и артефакты

Python: из `server/site_simulator` и `server/pico_receiver` — `.venv/Scripts/python.exe -m pytest -q`; dev environments как в соответствующих README. Серверные тесты требуют установленного editable `server/pico_receiver` в API venv.

Gradle из корня:

```powershell
./gradlew.bat :greenhouse:domain:jvmTest :greenhouse:android-data:testAndroidHostTest :greenhouse:ui-flow:testAndroidHostTest :permissions:domain:jvmTest :permissions:ui-flow:testAndroidHostTest :androidApp:testDebugUnitTest :androidApp:assembleDebug :androidApp:lintDebug :shared:assembleAndroidDeviceTest :greenhouse:domain:compileCommonMainKotlinMetadata :greenhouse:ui-flow:compileCommonMainKotlinMetadata '-PsiteApiBaseUrl=https://storm-participant-compiled-amendments.trycloudflare.com' '-PsiteSource=simulator' --no-parallel --max-workers=1 '-Pkotlin.incremental=false' '-Pkotlin.compiler.execution.strategy=in-process' --continue --console=plain --quiet
```

Shared device runner: `link.agroculturescare.shared.test/androidx.test.runner.AndroidJUnitRunner`, классы `GreenhouseSiteRecoveryDeviceTest`, `GreenhouseTabNavigationDeviceTest`, `GreenhouseScreenRenderingDeviceTest`. Финальная пересборка test APK и direct instrumentation завершены после исправления helper; connected XML Gradle этими командами не обновляется.

Approved Temp `C:\Users\vfree\AppData\Local\Temp\opencode\`: `device_events_server_tests.xml`, `device_events_pico_tests.xml`, `device_events_host_results.json`, `device_events_gradle_final.log`, `device_events_test_apk.log`, `device_events_device_tests.log` (`OK (5 tests)`), `device_events_final_https.png/xml`, `device_events_final_refresh.png/xml`. Первичный `device_events_gradle_initial.log` содержит промежуточную compile-test ошибку адаптации nullable поля; финальный log/test results — успешные. Секреты/credential в эти доказательства не выводились.

## Точка продолжения

Программные policy/host USB-watchdog/outbox/Android проверены и зафиксированы. До покупки можно отдельно подготовить **firmware** watchdog/bus recovery Pico (пока не реализованы), изолированный длительный fault/restart-прогон и backup/restore. Затем реальное железо: короткий USB, драйверы/CRC/ROM, raw/свои опоры, выбранные operator thresholds, cable 5+2 м, длительные unplug/reboot/clock/fault сценарии и **настоящий DEVICE → FCM → Android**. Pi time sync/systemd/credentials и постоянный hostname требуют отдельной проверки. Полностью выключенный Pi не может сам отправить push — для этого нужен внешний монитор, не обещание фонового Android polling.
