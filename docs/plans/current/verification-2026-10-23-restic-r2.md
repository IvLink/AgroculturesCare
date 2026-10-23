# Fixture pair → restic encryption → R2 → download/restore — 23.10.2026

## Итог

Владелец подтвердил самостоятельное сохранение пароля restic с recovery attestation в `C:\Users\vfree\.agroai-secrets\restic-backup`, затем **отдельно разрешил** создание тестового repository и полный encrypted roundtrip. Реальный пароль в чат/argv/logs не передавался. S3 credentials ранее сохранены в отдельном `r2-backup` vault и [one-object R2 probe прошёл](verification-2026-10-21-r2-access.md).

**Настоящий encrypted R2 drill: PASS.** Загрузка содержит только fixture pair bundle, не рабочую историю.

- Bucket: **`agroai-backups`**.
- Новый retained prefix: **`fixture-restic-drill/bca57db8e3b64160b5290a9340df12ee`**.
- Snapshot: `c3e60b028ea83852a2c44f2d6ba2dd196644bc7f7389f1f05846b1bc7d44360b`.
- Исходная fixture: **12 frames**, API cursor **12**, **41 raw history rows**, error/null и calibrated/raw soil data, один recovered overheat episode, synthetic access binding.
- Downloaded bundle: **побайтно одинаковые SHA-256 всех четырёх файлов** (`api.sqlite3`, `pico.sqlite3`, `device-policy.json`, `manifest.json`) и `verify_backup` PASS.
- Pair restore: exact readings/values/units/raw/calibration/UTC/history/events/ledger/archive/cursor сохранены. Default access revoke, rejected sequence replay и persistent push quarantine PASS.
- `restic check --read-data`: PASS. Неправильный пароль в **отдельном процессе** отвергнут с **exit 12**, не замаскированной сетевой ошибкой.
- Исходные fixture DB и bundle не изменены. Рабочая telemetry SQLite, телефон, Android cache, Pico/USB/сенсоры, Firebase, backend/Cloudflare не использовались.

## Бинарник и инструменты

Использован официальный **restic 0.19.1**, release metadata: `https://api.github.com/repos/restic/restic/releases/latest` на дату проверки → tag `v0.19.1`, published 05.07.2026. ZIP загружен по HTTPS с `https://github.com/restic/restic/releases/download/v0.19.1/restic_0.19.1_windows_amd64.zip`; SHA-256 совпал с digest из официального release metadata:

```text
ZIP: da948ad707ed690426473aaba2046cd61f8f90f6f0e7dab6be0d5796531de67d
EXE: b0dd1fd21eea5d8fe1325f55f7118213c21f36de8a261e04c0624a5ab9fd7830
```

Из ZIP извлечён только точный expected entry в новый private approved-Temp directory. EXE hash дополнительно pinned в wrapper/runner; запуск другого бинарника запрещён. Это проверка hash/HTTPS provenance, **не отдельная GPG verification**. `restic version`: `0.19.1`, Go `1.26.4`, Windows/amd64. System-wide installation/PATH/registry не менялись.

- [PowerShell wrapper и руководство](../../../tools/backup/README.md#fixture--encrypted-resticr2--downloadrestore): DPAPI/ACL checks, anonymous stdin pipe Python, only safe allowlisted result.
- `restic_fixture_drill.py`: создаёт только fixture DB, pinned restic, new prefix/preflight, full backup/check/wrong-password/download/pair restore. Не принимает production SQLite paths, не реализует schedule/retention/forget/prune/repository reuse.
- Credentials/password существуют в памяти локального helper, а для **restic subprocess** — в стандартных **child-only environment variables**. Родительская среда Windows не меняется; plaintext password/config files и секреты в argv не создаются. Operator Cloudflare API Token не читается. Сырые stdout/stderr restic/provider не выводятся. ОС/процессы того же пользователя/администратор не считаются изолированными от process memory/environment; абсолютного RAM zeroization нет.
- `--no-cache`, verified TLS, region `auto`, отдельный snapshot selection, `restore --verify`; env очистка от посторонних cloud/password/profile/TLS/proxy overrides. Directory ACL ограничивает доступ к локальным plaintext fixture/downloaded SQLite. Служебные метаданные restic не следует считать полностью скрытыми.

## Команда и safe artifacts

Из корня репозитория:

```powershell
pwsh -NoProfile -File tools/backup/Test-ResticFixtureBackup.ps1 -ResticExecutable 'C:\Users\vfree\AppData\Local\Temp\opencode\.r2-vault-7848157486bf47b685fe6959dc63ab53\restic.exe'
```

Под approved Temp:

- `restic_binary_20261023.json`: версия, путь к EXE и hashes, без credentials;
- `restic_r2_fixture_drill_20261023.json`: sanitized successful wrapper report;
- `restic-fixture-bca57db8e3b64160b5290a9340df12ee/result.json`: detailed safe result;
- в том же run root `fixture-source`, `bundle`, `downloaded/bundle`, `restored-pair`, `tmp`; source/restore содержат **искусственную** историю, не реальную установку;
- `restic_r2_server_tests_20261023.xml`, `restic_r2_pico_tests_20261023.xml`.

Репозиторий в R2 **намеренно оставлен**, он не production. Согласия на широкое удаление/forget/prune/смену bucket policy не было, такие операции не выполнялись. При желании удаления нужен отдельный exact-prefix plan. DPAPI vaults не переписывались, их содержимое в отчётах не отражено. Synthetic source UTC: 01.01.2026 00:00:00 → 00:00:55; это не доказательство настоящего USB receipt/часов Pi.

## Регрессии

| Проверка | Результат |
|---|---|
| Site server regression | **252 passed / 1 skipped** |
| Pico software regression | **155 passed** |
| Python helpers: S3 probe 16 + restic drill 12 | **28 passed**, включая opt-in real-restic **LOCAL** integration |
| PowerShell helpers: R2 credentials 26 + password 11 | **37 passed**, synthetic inputs only |
| Всего Python | **435 passed / 1 skipped** |
| Python + PowerShell | **472 passed / 1 skipped** |
| compileall server/helpers, PowerShell parser | PASS |
| docs/local links, `git diff --check` | PASS |

Единственный skip в итоговом прогоне — POSIX permission bits на Windows. Starlette/httpx deprecation warning остаётся. LOCAL restic test действительно включён через `AGROAI_TEST_RESTIC`/`AGROAI_TEST_PARENT` (несекретные пути); в обычном запуске без env он opt-in skipped. Fake/unit tests не подключаются к R2. Настоящий R2 drill выше — отдельная проверка, а не добавочный unit-test count. Android/FCM/device тесты заново не запускались: production Android/server/firmware код не менялся.

## Точка продолжения

Исходный HEAD **`ea2e14e`**. R2/password/restic helpers/tests/docs сохраняются по разрешению владельца отдельным коммитом `add secure R2 credentials and encrypted restic fixture drill`. Отдельный пользовательский `opencode.jsonc` не менялся агентом и в staging/commit не включается. Push/merge не выполнялись.

Согласованный программный encrypted fixture roundtrip завершён. **Автоматического production backup всё ещё нет:** нужны production repository identity, запуск на Pi с SSH transfer/Linux 0600 credentials, проверка часов/места/прав, systemd timer/ошибки, retention policy и отдельная restore drill. Recovery password readback с независимого носителя не проверялся: текущий запуск использовал локальный DPAPI vault. Последний успешно сохранённый snapshot не доказывает recovery после потери Windows-профиля/Pi или 24/7 operation. Не считать тестовый prefix готовым production repository и не включать R2 object-expiry rules поверх restic.

Аппаратная приёмка Pico/Pi/датчиков/USB 5+2 м/питания/native WDT и настоящая DEVICE → API/FCM → Android остаётся обязательной. До неё можно отдельно подготовить timer/retention templates, но они не внедрялись автоматически данным срезом.
