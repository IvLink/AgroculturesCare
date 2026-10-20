# Резервирование и восстановление пары SQLite

Локальный CLI, **без HTTP endpoint**, serial, Firebase или доступа к приватным ключам. Первая версия поддерживает только явно выбранную пару `device`/hardware либо `fixture`/fixture: API SQLite + acquisition SQLite одной платы. **Не направлять её на рабочую simulator DB**: simulator-only backup в этот формат не входит, автоматического fallback нет.

## Что сохраняется

- API: исходные показания/время/история, site ID, hash-привязки/отзывы, rule states/эпизоды, outbox/leases и rate limits.
- Acquisition: archive UUID, валидированные raw frames и полный durable `(board, boot, sequence)` ledger, включая boots, чьи кадры уже удалены retention.
- Если есть DEVICE-policy: её JSON с теми же порогами/опорами/длительностями, но `push_enabled=false`. Fingerprint не зависит от этого opt-in и остаётся прежним.
- `manifest.json`: format/version, UUID/UTC снимка, source/board/archive/site/policy identity, cursor, counts, SHA-256 файлов и логического содержимого. FID, credential/hash и содержимое кадров в консоль/manifest-summary не выводятся.

Это **чувствительная копия данных**, не публичный экспорт. SQLite содержит FID и credential hashes. Хранить на приватном диске/в каталоге с ограниченным доступом, желательно на отдельном зашифрованном носителе. Не публиковать в R2 bucket моделей, Git, APK, чат или общедоступное облако. Сервисный Firebase key, Cloudflare token, Android Keystore, OS config, Pico config/UF2 и модели **не включены**. Реальные firmware ROM/опоры/config и нужную версию приложения хранить отдельно в приватной операторской копии, **не добавляя файлы внутрь immutable bundle**.

На POSIX новые каталоги создаются 0700, файлы 0600 (либо строже из-за umask). На Windows/Python 3.11 POSIX bits не заменяют ACL: сначала выбрать действительно приватный родительский каталог. Шифрование, облачная загрузка, rotation/retention самих backup и systemd timer данным срезом не реализованы.

## Создание снимка

Команды ниже — из `server/site_simulator`, с установленными requirements и editable `server/pico_receiver` в API venv. Все пути/board ID — **заменяемые примеры**, не реальные данные установки.

```powershell
& .venv/Scripts/python.exe -m agro_site.backup create --source device --board-id YOUR_BOARD_ID_HEX --api-db 'C:\agroai\device-api.sqlite3' --pico-db 'C:\agroai\pico.sqlite3' --policy 'C:\agroai\device-policy.json' --destination 'C:\agroai-private-backups\2026-10-20-01'
```

Для API без policy параметр `--policy` не передавать. При настроенных правилах он обязателен, fingerprint/board должны совпасть с DB. Для программного стенда **явно** `--source fixture` и только fixture-owned acquisition DB. Source/board обязательны для каждой команды: копия fixture никогда не становится hardware.

Снимки читаются через SQLite backup API с учётом WAL, **не** `copy`/`cp` одного live `.sqlite3`. Сначала закрепляется read snapshot API, затем acquisition: вторая копия содержит импортированный API prefix, допускается ещё не импортированный suffix. Обычные writers могут продолжать работу; tool не меняет исходные данные и не удерживает долгую write-транзакцию. Read snapshots могут временно удерживать WAL от очистки; таймаут по умолчанию 120 s, `--timeout` 1–3600 s, cap файла 16 GiB, предварительная проверка свободного места с запасом 64 MiB. Это не защита от зависшего OS I/O или другого процесса, одновременно заполнившего диск.

Проверяются schema/application ID, `integrity_check`, source/board/archive/policy, payload/units/raw/calibration/UTC/sequence, high-water ledger, current readings против cursor frame, история, events и outbox/access consistency. Старые timestamps не заменяются временем backup. Если cursor frame уже удалён acquisition retention, backup **откажется**, а не перепрыгнет cursor: сначала восстановить штатный API catch-up и повторить. Future/backwards/corrupt данные также не исправляются молча.

Destination должен быть **новой** папкой с существующим родителем: существующий каталог, даже пустой, не перезаписывается. Output внутри Git checkout запрещён как для backup, так и для restore, чтобы чувствительные копии не попали в коммит случайно. Файлы fsync, затем manifest записывается последним. Незавершённая/повреждённая папка без корректного manifest/digests не принимается. При обычной ошибке удаляются только фиксированные файлы нового каталога, созданного этим вызовом; чужие директории не очищаются. После kill/power loss возможен остаток incomplete-каталога — проверить вручную и выбрать новый destination.

## Проверка immutable bundle

```powershell
& .venv/Scripts/python.exe -m agro_site.backup verify --source device --board-id YOUR_BOARD_ID_HEX --bundle 'C:\agroai-private-backups\2026-10-20-01'
```

Успех: JSON `ok=true`, `verified=true`, source/cursor/max ID и bundle UUID. Проверка не открывает порты и не пишет в backup DB. Missing/extra files, WAL/SHM, неверные hashes/версия/identities, symlink file, path-traversal в manifest и неподдерживаемые schema objects отвергаются. Внутри bundle только `api.sqlite3`, `pico.sqlite3`, опциональный `device-policy.json` и `manifest.json`; заметки/config держать рядом, не внутри. SHA-256 защищает от случайного повреждения, **не является подписью/аутентификацией против владельца файлов**, который может пересчитать manifest.

## Восстановление: безопасно по умолчанию

```powershell
& .venv/Scripts/python.exe -m agro_site.backup restore --source device --board-id YOUR_BOARD_ID_HEX --bundle 'C:\agroai-private-backups\2026-10-20-01' --destination 'C:\agroai\restored-2026-10-20'
```

Только в **новую папку**, не внутрь bundle. Исходные DB и backup не заменяются. Сначала проверяется bundle, затем копия пары; измерения, время, history, IDs, cursor и ledger сохраняются. После этого **только в восстановленной копии**:

1. Отзываются API credentials; очищаются неиспользованные API/push pairing codes. Нужна новая привязка телефона. Rate limits и уже отозванные записи сохраняются.
2. Все push subscriptions выключены/FID очищены; pending/inflight rows отменены, старые leases сняты. Sent/terminal records и event identities не переигрываются заново.
3. Устанавливаются persistent `restore_review_required`, restore UUID/UTC и исходный acquisition high-water. Sender initialization, enqueue, claim и регистрация FID заблокированы до операторского approval; даже случайно заданные Firebase env/`push_enabled=true` не включат доставку.
4. Policy скопирована с push off. Создаётся `restore-report.json` без секретов с новым restore ID и audit metadata. Это не ещё один backup manifest: работающие сервисы дальше меняют восстановленные DB обычным образом.

Если оператор **осознанно принимает rollback прав** к моменту снимка, можно добавить `--preserve-access`. Тогда API-привязки из снимка (включая уже revoked) сохраняются, но push всё равно выключены/на review. **Отзыв, сделанный после backup, отсутствует в старом снимке и может быть отменён таким restore**. Флаг не следует применять без проверки; безопасный default — новая привязка. Смена URL/source/board в APK всё равно требует своей привязки, Android Keystore из backup не восстанавливается.

Нельзя обещать exactly-once после утраты более новой базы: удалённый FCM мог уже получить сообщение, ещё не отражённое в backup. По умолчанию tool не переотправляет pending/inflight и держит доставку на review. Данные/отзывы/эпизоды после момента снимка могут быть потеряны; это point-in-time recovery, не sync и не внешний журнал доставки.

## Cut-over и разрешение будущих push

1. Остановить **старые** API/receiver и не запускать две установки с одним site identity. Не копировать поверх live DB и не менять исходный bundle.
2. После успешного завершения restore настроить **оба** процесса на `NEW_DIRECTORY/pico.sqlite3`, API — на `NEW_DIRECTORY/api.sqlite3`, policy — на `NEW_DIRECTORY/device-policy.json`, если есть. Archive UUID сохранён, отдельный source/board остаётся обязательным. Не запускать writer на файл внутри backup bundle.
3. Запустить restored receiver/API в review, пока без публичного cut-over; проверить OS UTC, integrity, чтение/правила/показания, fresh timestamps и catch-up. Restore сам не объявляет сохранённый latest свежим: API/Android по-прежнему учитывают возраст/USB. Сначала получить **новый** кадр после restore, а не только наличие недавно сделанного снимка.
4. По умолчанию перепривязать телефон. При явно сохранённом доступе проверить список grants/revocations локальным `agro_site.access --db ... devices`. Старый simulator/Quick Tunnel не перенастраивать автоматически.
5. Выполнить локальный approval с restore ID из отчёта:

```powershell
& .venv/Scripts/python.exe -m agro_site.backup approve --source device --board-id YOUR_BOARD_ID_HEX --api-db 'C:\agroai\restored-2026-10-20\api.sqlite3' --pico-db 'C:\agroai\restored-2026-10-20\pico.sqlite3' --policy 'C:\agroai\restored-2026-10-20\device-policy.json' --restore-id UUID_FROM_RESTORE_REPORT
```

Approval делает полный read-only scan, затем короткую write-транзакцию с повторной проверкой identity. Требуются совпадающий restore UUID, **новый acquisition ID выше сохранённого high-water**, приём после restore UTC, последний кадр не старше 15 s и API cursor, догнавший acquisition. Если receiver успел добавить кадр, который API ещё не импортировал, команда безопасно откажется — дождаться catch-up и повторить. В immutable bundle approval запрещён.

6. Только после review при необходимости включить `push_enabled=true` в operator policy и **перезапустить API**: ранее запущенный процесс не создал sender и не делает hot reload. Вновь включить push на телефоне по явному действию; при `--preserve-access` ранее сохранённый opt-in может автоматически синхронизироваться после снятия guard. Старые отменённые rows не восстанавливаются. Полностью выключенный Pi сам push отправить не способен.

## Pi и эксплуатационные границы

Те же команды на Pi используют `.venv/bin/python` из `server/site_simulator`. Запускать от service user с read-доступом к DB/policy и write-доступом к **приватному backup parent**, не от root без необходимости. Policy должна читаться `agroai` (например root:agroai 0640); systemd EnvironmentFile, который читает system manager, и Firebase private key — отдельные файлы/права, не часть bundle. [Pi templates](../../deploy/raspberry-pi/README.md).

Windows SQLite/WAL/CLI roundtrip проверен на временных fixture DB; POSIX permission bits/Linux directory fsync/systemd/SD power loss ещё не проверены на настоящем Pi. Автоматический ежедневный backup, offsite encryption/rotation и длительный fault/soak остаются отдельными задачами. [Evidence и актуальный план](../../docs/plans/current/verification-2026-10-20-backup-restore.md).
