# Pair backup/restore API + acquisition — 20.10.2026

## Итог и статус

При подготовке HEAD был **`25ca6c0`** — зафиксированный Pico watchdog/recovery. Backup-срез сохранён по разрешению владельца в **`ec1ca3c`**: локальный SQLite pair CLI, полная проверка согласованности снимка и безопасный режим восстановленного API перед возобновлением push. `opencode.jsonc` — отдельное изменение владельца, исключено; push/merge не выполнялись.

Это **не резервная копия рабочего стенда**. Все executable проверки использовали отдельные temporary `device`-branch software DB или явно маркированные `fixture` DB. Ни production telemetry.sqlite3, ни телефонный cache, ни serial, ни Firebase key/sender не использовались. Android/firmware production code не менялись; новый APK/Android host/device или настоящая FCM-доставка этим срезом не проверялись. Прежние 306 host / 5 device относятся к [DEVICE-events](verification-2026-10-19-device-events.md).

## Реализация

- `python -m agro_site.backup create|verify|restore|approve`. Обязательные явные source `device|fixture` и board ID; simulator-only DB не принимается и не становится acquisition. Никакого HTTP admin endpoint.
- Read-only pinned snapshots: API сначала, acquisition потом; SQLite backup API включает WAL. Writers могут продолжать работу, вторая DB содержит API prefix, допустим unimported suffix. Полный scan/timeout, max-file и предварительный free-space guard; исходные DB не модифицируются.
- Strict schema/application ID, `integrity_check`, mode/UUID/site/policy, UTC/timing/sequence ledger, cursor/current vs raw frame, history/events/outbox/access consistency. Сохранены high-water для boots без retained raw frames. Missing cursor frame после pruning, future/backwards/corrupt data, неверная policy или чужая DB дают отказ, не изменение исходного времени/cursor.
- Immutable bundle: только две SQLite, optional push-off policy и manifest, fixed names/SHA-256/logical hashes/counts/identities; unknown/missing files, manifest traversal/duplicates, wrong version/source/board и corruption отвергаются. Manifest последним, fsync; существующие каталоги не перезаписываются. Output внутри Git checkout запрещён. Restore не пишет внутрь исходного bundle, approval в bundle запрещён.
- Restore только в новый private root. По умолчанию старые API grants revoked и pairing codes удалены; данные/исходные timestamps/history/events/cursor/ledger сохранены. `--preserve-access` — отдельное принятие риска rollback revocations к snapshot time, не автоматическая безопасность старых прав. Sent/terminal rows не переигрываются, pending/inflight отменены/leases сняты, FID subscriptions выключены.
- Persistent review guard блокирует sender initialization, enqueue, claim и FID registration, включая legacy paths. Работает даже с true push policy/Firebase environment. API reads/new pairing остаются независимы от push. Approval требует правильного restore ID, полного read-only validation, повторной identity-проверки в короткой write-транзакции, **нового** acquisition ID выше restore high-water, свежего UTC receipt и caught-up API cursor. Недавно созданный backup сам по себе не доказывает работу restored receiver.
- После approval нужен restart API и проверенная operator/phone push consent; old cancelled deliveries не возобновляются. Exactly-once после rollback не обещается: FCM мог получить сообщение после snapshot, а более новые grants/отзывы/эпизоды могут быть утрачены. SHA — checksum, не криптографическая подпись от злонамеренного владельца файлов.

[Операторские команды, права и cut-over](../../../server/site_simulator/BACKUP.md), [Pi templates](../../../deploy/raspberry-pi/README.md). Новый background backup timer/rotation/offsite encryption не устанавливались.

## Проверки

| Срез | Результат |
|---|---|
| Site API/access/events/outbox + pair backup/restore | **240 passed / 1 skipped**, 0 failures |
| Pico firmware/receiver regression | **155 passed**, 0 failures/skips |
| Всего Python | **395 passed / 1 skipped** |
| CPython compileall `agro_site` | PASS |
| Отдельные процессы CLI: create → verify → restore → fresh frame → approve | PASS, source=fixture |
| `git diff --check`, docs/local links | PASS |

Один skipped — проверка **POSIX permission bits** на Windows, не пропущенный функциональный roundtrip. Windows parent ACL данным тестом не доказывается; Linux/Pi directory fsync/systemd/SD power-loss runtime не запускались. Прежний Starlette/httpx deprecation warning остаётся предупреждением.

Новые тесты: exact values/time/history/events/ledger/access roundtrip, safe default/new enrollment, explicit preserved/revoked grants, inflight cancellation/lease ownership, no replay after catch-up, guard at REST and direct PushStore/PushDelivery, true-policy sender isolation. Также WAL inclusion, concurrent writers/snapshot prefix, pruned boot high-water, missing/corrupt/mixed/foreign/schema/clock/manifest rejection, forbidden overwrite/nesting/Git output, disk-space/timeout/KeyboardInterrupt cleanup, immutable inputs, matching restore ID/new frame/freshness/catch-up approval. Все faults создаются только в test/tmp.

### Отдельный executable drill

Approved Temp helper `verify_backup_restore_cli.py` создал новую **fixture-owned** acquisition/API пару, передал CLI реальные отдельные Python processes (`-m agro_site.backup`), затем проверил:

1. `create`/`verify` success и source=fixture.
2. `restore` сохранил исходное время/историю и отозвал старый **синтетический** credential.
3. Review flag выставлен, старой pending/inflight очереди нет.
4. Новая искусственная frame после restore продвинула cursor 1 → 2 только в restored copy; исходная API DB осталась на cursor 1.
5. `approve` с правильным restore ID снял review только после нового кадра/catch-up. Firebase, USB и hardware не открывались.

Это не hardware freshness evidence и не подтверждение доставки уведомления. JSON/DB остаются только в приватном временном каталоге; реальных credential/private keys/FID там нет. [Точный итог helper](#артефакты) сохранён отдельно.

## Команды проверки

Из `server/site_simulator`:

```powershell
& .venv/Scripts/python.exe -m pytest -q --junitxml='C:\Users\vfree\AppData\Local\Temp\opencode\backup_restore_server_tests.xml'
& .venv/Scripts/python.exe -m compileall -q agro_site
& .venv/Scripts/python.exe 'C:\Users\vfree\AppData\Local\Temp\opencode\verify_backup_restore_cli.py'
```

Из `server/pico_receiver`: `.venv/Scripts/python.exe -m pytest -q --junitxml='C:\Users\vfree\AppData\Local\Temp\opencode\backup_restore_pico_tests.xml'`. API venv требует прежний editable `server/pico_receiver`; новых runtime dependencies нет.

### Артефакты

`C:\Users\vfree\AppData\Local\Temp\opencode\`: `backup_restore_server_tests.xml`, `backup_restore_pico_tests.xml`, `backup_restore_cli_evidence.json`, helper `verify_backup_restore_cli.py`, temporary `backup_restore_fixture_*` directories, `backup_restore_git_warnings.log`. JSON helper содержит точный путь последнего isolated drill, source=fixture и результаты без credential.

## Состояние стенда и точка продолжения

Во время работы harness сообщил отмену прежних uvicorn/cloudflared процессов при перезапуске среды. Read-only проверка подтвердила: порт 8000 не слушает, cloudflared процессов 0. Этот срез их **не перезапускал**, не создавал новый hostname и не пересобирал APK. Старый Quick Tunnel не считать активным; возвращение HTTPS/LTE стенда требует отдельного запуска и при смене URL — сборки/привязки. Исходная рабочая SQLite не трогалась.

Backup/restore зафиксирован в `ec1ca3c`. Следующий **изолированный** [fault/restart/soak](verification-2026-10-20-fault-soak.md) начат отдельно; ежедневный timer/rotation/offsite — тоже отдельный эксплуатационный срез. Затем реальные Pico/Pi/датчики, UTC/power loss/USB 7 м и настоящий DEVICE → API/FCM → Android. Никогда не запускать исходную и восстановленную установку одновременно под одной site identity.
