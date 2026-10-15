# Настоящая FCM-доставка на POCO F3 — 15.10.2026

## Результат

Подтверждён путь **ПК-симулятор → Firebase Admin/FCM → обычный APK на POCO F3 / Android 13** (`ecbef39a`). Это не instrumentation sender, не broadcast/локальный вызов notification poster и не фиктивная подписка. APK установлен через `adb install -r`, модели и пользовательские данные сохранены. Привязка выполнена через обычный UI с одноразовым кодом.

База — `feature/site-simulator-api`, события `932997f`. FCM-срез включает код, тесты, нижеследующее UI-исправление и результаты проверок. Отдельный пользовательский `opencode.jsonc` в этот срез не входит.

## Что проверено на телефоне

| Сценарий | Наблюдение |
|---|---|
| Отказ Android 13+ | После «Не разрешать» серверная таблица устройств пуста. Повторное явное действие открыло permission dialog; после Allow привязка включилась |
| Foreground activation | Настоящий `hot_and_dry` подтвердил два эпизода; оба outbox `sent`, одна попытка. Реальные Android notifications содержат совпадающие UUID/title/time |
| Background/screen off | Home → экран выключен → **ADB reverse удалён**. `normal` подтвердил recovery; сообщения заменили activation тех же эпизодов. Зафиксировано `mWakefulness=Dozing`, display suspend blocker false. REST телефона не был доступен; FCM шёл через его интернет |
| Повторы/порядок | Четыре явных повторных отправки через настоящий FCM: две recovery, затем две старые activation. Recovery не откатились, дополнительных карточек этих эпизодов нет; disk receipts содержат исходные UUID/phase. Это контролируемый replay, не сбой транспорта |
| Нажатие | Из «Истории» открыта настоящая шторка Android и нажато уведомление перегрева. Открылся «Участок», время замеров обновилось с 19:19 на 19:48 без ручного «Обновить» |
| Offline opt-out | Без ADB reverse кнопка сначала сохранила локальное отключение/pending. Сервер ещё enabled; новое cold-soil событие принято настоящим FCM, но его UUID не появился в notifications/receipts телефона |
| Восстановление связи | После восстановления ADB reverse **WorkManager сам** выполнил DELETE: enabled=0, FID=NULL. Forced jobscheduler run и ручная запись в таблицу привязки не использовались |
| Повторное включение | Та же привязка включается обычной кнопкой без нового кода; сервер снова enabled=1 |
| Хранение | После обновления APK/запуска привязка сохранилась. Повторные opt-out/enable записались правильно; binding JSON на телефоне содержит только `iv`/`ciphertext`, без plaintext credential. Использовались production Android Keystore/AtomicFile, не Robolectric shadow |
| Финальная сборка | Новый cold-soil episode и recovery доставлены в фоне также на финальном APK с UI-исправлением |

`sent` сам по себе означает только FCM acceptance. Здесь дополнительно сопоставлены реальные Android notification records/UI.

### Точные эпизоды

| Правило | UUID | Активация / восстановление, время телефона EEST |
|---|---|---|
| overheat | `62cee265-859d-4698-9ceb-0ee9585c9048` | 15.10 19:22:06 / 19:23:47 |
| dry_soil | `e1d8b642-4b8d-4f61-b816-9808332e02a8` | 15.10 19:22:06 / 19:23:47 |
| cold_soil при opt-out | `91a0d6f4-a126-4b07-b766-d71c8148e5ce` | FCM activation принята, локальный показ отфильтрован |
| cold_soil, финальный APK | `7fcd6f54-ceac-4c0d-98cb-c5349dc22fd4` | 15.10 19:56:56 / 19:57:52 |

Первые два события активированы в UTC `2026-10-15T16:22:06.571132Z`, восстановлены в `16:23:47.251840Z`. Исходные timestamps сохранены в server evidence; UI округляет отображение до секунд.

## Исправление по результатам настоящего теста

После успешного фонового DELETE UI сохранял старые `syncPending`/ошибку даже после возвращения в приложение: неизменившийся permission не давал нового callback. Теперь EntryPoint перечитывает локальный push status при `ON_RESUME`; «Обновить» также перечитывает его. Завершённый opt-out снимает pending и старую ошибку. Это локальная проверка, **не фоновый REST polling**.

Добавлен регрессионный host-тест. На финальном APK повторён offline disable → автоматический retry → Home/возврат: обе надписи исчезли, подписка осталась отключённой. Статус обновляется при resume/refresh, не непрерывным наблюдением за WorkManager.

## Автоматические проверки

- **73 Python passed**, одна прежняя Starlette/httpx deprecation warning. Из `server/site_simulator`: `./.venv/Scripts/python.exe -m pytest -q`.
- **257 Android host passed / 1 opt-in live-probe skipped / 0 failures/errors**: domain 115+1 skipped, ui-flow 55, android-data 28, permissions domain 21, permissions ui-flow 25, app 13.
- APK, lint, shared test APK, common metadata domain/ui-flow — **PASS**. Полная последовательная Gradle-команда — [в предыдущем evidence](verification-2026-10-13.md).
- Instrumentation **4/4 PASS**: recovery (2), navigation (1), rendering (1). Это управляемая UI-регрессия, не доказательство настоящей FCM-доставки.

```powershell
adb -s ecbef39a shell am instrument -w -r -e class "link.agroculturescare.greenhouse.GreenhouseSiteRecoveryDeviceTest,link.agroculturescare.navigation.GreenhouseTabNavigationDeviceTest,link.agroculturescare.greenhouse.GreenhouseScreenRenderingDeviceTest" "link.agroculturescare.shared.test/androidx.test.runner.AndroidJUnitRunner"
```

Первый запуск указал неверный package navigation-теста, получил ClassNotFoundException; после исправления весь набор выполнен заново. Gradle connected XML при прямом `am instrument` не обновляется.

## Артефакты

В `C:\Users\vfree\AppData\Local\Temp\opencode\`, префикс `site_fcm_`, суффикс `20261015`:

- `foreground_active`, `background_recovery`, `replay_after_recovery`: JSON records AgroAI notifications.
- `background_recovery_server`, `offline_optout_server`, `final_server`: REST events/outbox без FID/credential.
- `permission_prompt`, `permission_denied`, `enrollment_wait`, `notification_open_site`: XML/PNG обычного UI.
- `offline_optout_fixed_before`, `offline_optout_fixed_after_resume`: воспроизведение/исправление статуса.
- `final_recovery`, `final_refreshed`: уведомление финального APK и свежий экран.
- `site_fcm_shared_device_20261015.txt`: `OK (4 tests)`.

## Границы

- Короткий screen-off/Dozing и foreground/background на одном POCO подтверждены. Длительный deep idle, перезагрузка телефона, OEM battery restrictions и отсутствие интернета на часы не проверены.
- `am kill` не завершил фоновый процесс (PID остался). Доставка из полностью отсутствующего процесса **не считается проверенной**. Force-stop в настройках не выполнялся и не приравнивается к обычному закрытию.
- Настоящая смена FID/переустановка не инициировалась; rotation/revocation/invalid-FID покрыты host/server tests.
- Hysteresis/unknown/restart ранее проверены в настоящем REST-срезе; весь сценарий заново ради FCM не повторялся. Outbox rollback/lease/retry/restart проверен Python-тестами; сбой интернет-транспорта FCM не индуцировался. Настоящий сетевой retry проверен для WorkManager opt-out.
- Нет exactly-once/мгновенной гарантии FCM. Физические датчики, удалённый HTTPS API и погодные push остаются отдельными этапами.

Финально: сервер `normal` на loopback `:8000`, ADB reverse восстановлен, уведомления включены явно, финальный APK установлен без удаления моделей/истории. USB stay-awake возвращён к исходному `0`.

Финальный аудит: outbox 7 записей `sent`, ни одной pending/failed; APK/Git admin credential checks — PASS, `git diff --check` — PASS, документация — 19 документов / 105 локальных ссылок PASS.

[Актуальный план](README.md), [настройка FCM](../../../server/site_simulator/README.md).
