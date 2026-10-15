# Проверка FCM — 13.10.2026

**Исторический чекпоинт.** Блокер телефона снят 15.10: [настоящая доставка, итоговые проверки и UI-исправление](verification-2026-10-15.md). Ниже сохранены результаты и ограничения именно 13.10.

## Что реализовано

База — ветка `feature/site-simulator-api`, события `932997f`. Новый срез пока не закоммичен. `opencode.jsonc` — отдельное изменение пользователя, не относится к продукту.

- Firebase project `agroai-7fc6b`; client package `link.agroculturescare` и server project совпадают. Client JSON игнорируется Git; private service-account JSON вне репозитория/APK. Содержимое private key и access token не выводилось.
- Android BoM 35.0.0 / Messaging 26.0.0, `register()`/`onRegistered()`/Installation ID; сервер Admin 7.7.0 `Message(fid=...)`. Эти символы проверены компилятором/реальным установленным SDK, не взяты из старого token-примера.
- Одноразовый CLI-код на 5 минут, hashed credentials, Bearer-настройка только своей привязки, HTTPS/loopback, persistent rate limit, `site_id` и zone isolation.
- Outbox атомарен с событием/замерами; разные phase, dedup, lease/retry/restart/expiry, FID rotation и opt-out. Google-вызовы вне транзакции замеров.
- Android Keystore/AES-GCM no-backup binding; WorkManager для регистрации/обновления/отключения. Offline opt-out сохраняется до сетевого DELETE; sync CAS не восстанавливает отозванное локальное согласие.
- Централизованное уведомительное permission: диалог только после действия пользователя, старый Android без runtime-диалога; настройки только явно. Начальный callback не включает FCM.
- Data-only уведомления с site/zone validation и disk receipt dedup; recovery заменяет activation эпизода. Нажатие направляет в участок и ставит fresh refresh, даже во время текущей загрузки.

## Выполненная проверка и её границы

Python: `server/site_simulator/.venv/Scripts/python.exe -m pytest -q` из `server/site_simulator` — **73 passed**, одна существующая Starlette/httpx deprecation warning. Включены 21 новый push-case: expiry/replay/auth/rate/transport, отсутствие sender, malformed bodies, atomic rollback, dedup, lease ownership/restart, backoff/terminal state, FID rotation/repair, recipients/obsolete activation/retention, fake sender retry/acceptance/unregistered.

Android/Gradle запущен последовательно (`--no-parallel --max-workers=1`), без competing builds. Финальный полный адресный прогон **PASS**: 256 host-тестов прошли, один opt-in live-probe skipped, 0 failures/errors. APK, lint, shared test APK и common metadata domain/ui-flow прошли.

| Модуль | Passed | Skipped |
|---|---:|---:|
| greenhouse:domain | 115 | 1 |
| greenhouse:ui-flow | 54 | 0 |
| greenhouse:android-data | 28 | 0 |
| permissions:domain | 21 | 0 |
| permissions:ui-flow | 25 | 0 |
| androidApp | 13 | 0 |

Среди новых host-тестов: exact pairing/registration methods и Bearer header, HTTP-before-decode, invalid scope/acknowledgement, HTTPS guards, нормализация кода, offline opt-out ordering, concurrent CAS, permission initial/explicit callbacks, queued notification refresh, encryption/scoping и duplicate/out-of-order notification phases. Test XML — соответствующие `build/test-results/`; lint — `androidApp/build/reports/lint-results-debug.html`. APK: `androidApp/build/outputs/apk/debug/androidApp-debug.apk`. Проверка ZIP APK на admin credential filenames/`BEGIN PRIVATE KEY` и `git ls-files` для Firebase JSON — **PASS**, секреты не выводились.

```powershell
./gradlew.bat :greenhouse:domain:jvmTest :greenhouse:ui-flow:testAndroidHostTest :permissions:domain:jvmTest :permissions:ui-flow:testAndroidHostTest :greenhouse:android-data:testAndroidHostTest :androidApp:testDebugUnitTest :androidApp:assembleDebug :androidApp:lintDebug :shared:assembleAndroidDeviceTest :greenhouse:domain:compileCommonMainKotlinMetadata :greenhouse:ui-flow:compileCommonMainKotlinMetadata --no-parallel --max-workers=1 "-Pkotlin.incremental=false" "-Pkotlin.compiler.execution.strategy=in-process" --continue --console=plain --quiet
```

Host-проверки не являются настоящей FCM-доставкой. Android storage/notification tests используют Robolectric и синтетический AES key вместо аппаратного Keystore. В Robolectric 4.14 воспроизведён сбой AtomicFile: простая последовательность `first` → `second` сохраняет `first` (legacy startWrite/modern finishWrite). Test-only `FaithfulAtomicFileShadow` согласует все методы транзакции; отдельный тест замены байтов и строгие opt-out/CAS assertions сохранены. Production продолжает использовать штатный Android AtomicFile, без тестового shadow. Работа Keystore и AtomicFile на физическом телефоне **ещё не проверена в этом срезе**.

Сервер с пользовательским credential успешно выполнил **настоящую авторизацию service account в Google** (`credential.get_access_token()`; напечатан только PASS). Это не проверка FCM API-доставки, project permission на send или регистрации телефона. `/api/v1/push/status` возвращал `configured:true`. Рабочая БД и восстановленные эпизоды прежнего среза сохранены; не создавались фиктивные live-подписчики или push в случайные FID.

## Блокер настоящего телефона

`adb devices -l` — пустой список. Новый APK собирается, но **не установлен** на POCO; новой instrumentation и ручной проверки нет. Прежний APK/модели/данные телефона не изменялись. Host тесты, fake sender и Google auth не подменяют требуемый ПК → FCM → обычное приложение.

После подключения/разблокировки телефона:

1. `adb -s ecbef39a reverse tcp:8000 tcp:8000`, установить APK через `adb install -r` (без удаления данных).
2. Создать свежий CLI-код и включить уведомления явно. Проверить отказ/повтор и настройки Android, отсутствие автоматической подписки.
3. Настоящий `hot_and_dry` ≥30 с: получить activation при открытом и при фоновом/закрытом экране. Точный event UUID/time сравнить с REST/outbox, не только со скриншотом уведомления.
4. `threshold_wobble`/`missing_data` не должны давать новые activation/recovery. Restart сохраняет UUID/очередь; `normal` ≥15 с даёт recovery того же эпизода.
5. Проверить повтор/дедупликацию, открытие участка по нажатию, offline opt-out, серверный DELETE после восстановления и FID update. Ротацию FID безопасно проверять отдельной управляемой фикстурой, не выдавая её за обычное поведение SDK.
6. Проверить процесс/background/MIUI отдельно от Android force-stop. После force-stop доставка до повторного запуска **не обещается**.

## Ограничения

FCM acceptance ≠ delivery/display, нет exactly-once/мгновенной гарантии. Inflight/принятый FCM message невозможно отозвать; телефон фильтрует локальный opt-out и неверные scopes. Данные уведомления показывают время события, не обещают текущие показания. Серверная история — источник истины. API телеметрии/управления симулятором пока без авторизации; не публиковать весь сервис в интернет. Release URL и удалённый доступ, реальные датчики, погодные push, выбор зон/7 дней остаются отдельными задачами.

[Настройка и протокол FCM](../../../server/site_simulator/README.md), [актуальный план](README.md).
