# Подготовка R2 credentials на Windows

`Save-R2Credentials.ps1` — **локальный интерактивный помощник**, не backup job. Сохраняет данные, выданные Cloudflare, зашифрованными Windows DPAPI CurrentUser, с отдельным user-only NTFS ACL. Не открывает скриншоты, clipboard, SQLite, Firebase, APK; не выполняет сетевых запросов, не меняет R2 permissions и не запускает restic.

## Для владельца

В обычном отдельном терминале Windows, **не от администратора**, выполнить:

```powershell
pwsh -NoProfile -File "E:\AI\AgroculturesCare\tools\backup\Save-R2Credentials.ps1"
```

Нужен PowerShell 7 (`pwsh`), установленный в текущем стенде. Скрипт не меняет machine/user execution policy. Если политика Windows запретила запуск, сообщить только текст ошибки без секретов; не отключать её глобально. Не включать debug tracing при вводе ключей.

По одному вставить **полные значения без названий полей и без многоточий**, нажимая Enter после каждого:

1. `Account ID`.
2. `Access Key ID`.
3. `Secret Access Key`.
4. `S3 API endpoint` — `https://…r2.cloudflarestorage.com`, **без имени bucket в конце**. Поддерживаются также выданные Cloudflare jurisdiction endpoints EU/US/FedRAMP того же account ID.
5. `Your API Token` — можно сохранить для оператора; Enter пропускает его. Это **не пароль restic**, restic этот token не требует.

Весь ввод скрыт (`Read-Host -AsSecureString`), значения не передаются через argv/history и не печатаются. Bucket по умолчанию `agroai-backups`; для другого имени есть несекретный аргумент `-BucketName`.

Успех — `SAVED`, затем путь **`C:\Users\vfree\.agroai-secrets\r2-backup`** в текущем Windows-профиле. Там:

- `s3-credentials.dpapi`: account ID, bucket, endpoint, Access Key ID и Secret Access Key в одном зашифрованном документе;
- `cloudflare-token.dpapi`, если введён: отдельный зашифрованный operator token, не runtime config restic;
- `README.txt`: только несекретные пояснения.

Существующая папка **никогда не перезаписывается**, даже пустая. Для нового набора/ротации указать **другой новый** `-Destination`, у которого родитель уже существует. Output внутри Git, OneDrive, UNC/network path или через существующие junction/symlink ancestors отвергается. Штатный `.agroai-secrets` parent при необходимости создаётся приватным; если он уже существует, его ACL/содержимое **не меняются**, другие секреты (например Firebase) не затрагиваются. Скрипт пишет сначала в новый приватный staging sibling, затем перемещает его без замены существующего output. При обычном сбое удаляет лишь свои фиксированные staging files; после kill/power loss возможен остаток зашифрованного stage.

**DPAPI-файлы привязаны к этой учётной записи/Windows-профилю.** Не удалять профиль/систему до безопасного переноса: на Pi эти файлы напрямую не расшифруются. Когда Pi появится, отдельно подготовим контролируемый перенос нужных S3 credentials по SSH и Linux-файлы с правами 0600. Cloudflare API Token не нужен на рабочем Pi. Это временное защищённое хранение на ПК, не требование запускать backup на Windows.

NTFS ACL ограничен текущим SID, наследование отключено; права проверяются для каждого файла. Это не защита от malware текущего пользователя или администратора, способного захватить его сеанс. Буферы unmanaged conversion освобождаются, но абсолютное стирание всех управляемых строк из RAM не обещается. Значения не выводить в чат/скриншоты/логи. После подтверждённого сохранения удалить собственный скриншот с ключами из Desktop/OneDrive и его копий по своему решению; скрипт фотографии сам не удаляет.

## Отдельная проверка S3-доступа

`Test-R2Access.ps1` — **сетевая операция только по разрешению владельца**:

```powershell
pwsh -NoProfile -File "E:\AI\AgroculturesCare\tools\backup\Test-R2Access.ps1"
```

Проверяет ACL vault/файла, локально расшифровывает **только S3 credential document** и передаёт его через anonymous stdin pipe Python 3.11+ helper `r2_probe.py`. Ни API Token, ни переменные окружения с credentials, ни plaintext temp files, ни секреты в argv/выводе не используются. Сохранённый vault не меняется. Зависимостей Python сверх stdlib нет. Прямой HTTPS к account-specific R2 endpoint с проверкой TLS и SigV4/region `auto`; redirects не следуются, provider response bodies/Authorization не печатаются. PowerShell печатает лишь allowlisted status report.

По умолчанию разрешён именно bucket `agroai-backups`; подмена bucket/endpoint/config отвергается **до сети**. Helper создаёт уникальный `agroai-access-check/<UUID>.json` с небольшим **искусственным** payload, не SQLite/ключами. Сначала HEAD должен вернуть 404; PUT использует атомарный `If-None-Match: *`, чтобы не перезаписать существующее. Затем GET и точное сравнение bytes → DELETE только этого key → HEAD 404. Нет list-all/delete-prefix/bucket/admin operations. Уже существующий объект или conditional conflict не удаляются.

При неоднозначном сбое PUT/GET helper пробует bounded cleanup: GET должен подтвердить **свой точный nonce/payload** перед DELETE. Если ownership/удаление не подтверждены, результат `ok=false`, `cleanup_error` и несекретный `object_key` позволяют разобраться вручную. Не выдавать незавершённую cleanup за PASS. Внешнее завершение процесса/timeout может оставить единственный тестовый key; путь указывается в отчёте. Никаких повторных PUT и широкого cleanup нет.

`ok=true` требует всех четырёх флагов: `written`, `read_verified`, `deleted`, `absence_verified`. Это проверяет операции над одним key, **не** доказывает фактический scope ключа на другие buckets, private/public configuration, ListObjects/multipart/restic/rotation либо доступ с будущего Pi. [Результат настоящего roundtrip 21.10](../../docs/plans/current/verification-2026-10-21-r2-access.md).

## Куда ввести пароль restic

Сначала сохранить **независимую recovery copy**, например записать пароль на бумаге в безопасном месте. Она не должна зависеть от Windows-профиля/SD-карты Pi. Затем выполнить в отдельном обычном терминале:

```powershell
pwsh -NoProfile -File "E:\AI\AgroculturesCare\tools\backup\Save-ResticPassword.ps1"
```

Порядок вопросов:

1. Подтверждение recovery copy: ввести **только слово `SAVED`**, не пароль.
2. `New restic password (hidden)` — вставить придуманный пароль и нажать Enter.
3. `Repeat restic password (hidden)` — повторить его и нажать Enter.

Пароль не виден в терминале, не передаётся аргументом команды, в чат/скриншоты не отправляется. Проверяются совпадение с учётом регистра, длина 32–1024 и отсутствие управляющих символов; пробелы/символы **не обрезаются и не нормализуются**. Это не проверка случайности/стойкости введённой строки. При несовпадении/коротком пароле сохранения нет; повторить запуск, не присылая значения.

Успех — `SAVED: restic password encrypted...`, vault `C:\Users\vfree\.agroai-secrets\restic-backup`. `password.dpapi` — зашифрованный DPAPI CurrentUser пароль, `README.txt` — несекретные пояснения. Новый приватный каталог и оба файла проверяются owner-only ACL. R2 vault остаётся отдельным и не изменяется. Existing output не перезаписывается; для другого нового пути используется несекретный параметр `-PasswordVault`. Parent должен существовать. Те же запреты Git/OneDrive/junction/UNC и fixed staging cleanup, что у credential helper.

**Только локальное сохранение**, не restic init/upload/смена пароля существующего repository. Сам пароль пользователю нужно сохранить вне компьютера; один DPAPI-файл не заменяет recovery copy и не работает напрямую на Pi. Скрипт не читает R2 keys или рабочие данные и не делает сетевых запросов. Агент проверяет его только на искусственных паролях; реальный пароль владелец вводит сам.

## Fixture → encrypted restic/R2 → download/restore

`Test-ResticFixtureBackup.ps1` выполняет **настоящую сетевую проверку только по разрешению владельца**, с отдельно сохранёнными S3 credentials и паролем. Рабочие пути к SQLite не принимает. На каждый запуск создаёт новый private Temp-каталог `restic-fixture-<UUID>` и **новый** R2 prefix `fixture-restic-drill/<UUID>` в `agroai-backups`.

```powershell
pwsh -NoProfile -File tools/backup/Test-ResticFixtureBackup.ps1 -ResticExecutable 'FULL_PATH_TO_PINNED_RESTIC_EXE'
```

Требуется API venv с прежними dependencies/editable Pico package. Helper использует `server/site_simulator/.venv/Scripts/python.exe` и stdlib subprocess; дополнительных Python packages нет. Restic **0.19.1 Windows/amd64** скачан отдельно с официального GitHub release в approved Temp, без system install/PATH changes. Runner проверяет точный EXE SHA-256; произвольный/другой бинарник не запускается. [Версия, происхождение, hashes, точный путь и выполненная команда](../../docs/plans/current/verification-2026-10-23-restic-r2.md).

Сценарий:

1. Проверка user-only ACL обоих vault; DPAPI decrypt локально, только S3 pair и restic password. Operator API Token не читается.
2. Передача JSON через private stdin pipe Python helper. Для процессов **restic** секреты задаются через его стандартные **child-only environment variables** (`AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `RESTIC_PASSWORD`), не через argv/password files и не глобально в Windows. Parent env очищается от посторонних cloud credentials/RESTIC password commands/profiles/TLS bypass/proxy overrides. Вывод restic/provider не печатается. Полного стирания управляемой RAM и защиты от процессов того же пользователя/администратора это не обещает.
3. Новая fixture-owned acquisition/API: 12 искусственных frames с исходным UTC, error/null, raw/calibration, recovered overheat event, synthetic access. Через штатный [pair snapshot](../../server/site_simulator/BACKUP.md) формируется bundle из **ровно четырёх** файлов. Не выгружаются DPAPI vault, пароль, private keys, рабочие DB или исходный fixture directory.
4. Preflight `cat config` обязан вернуть **exit 10** (repo отсутствует), затем init format v2. Существующий prefix/repository не переиспользуется и не меняется.
5. `backup bundle` → один snapshot → `check --read-data` → отдельный запуск с неправильным паролем, который обязан вернуть **exit 12** (не просто любую сетевую ошибку) → restore конкретного snapshot с `--verify`, `--no-cache`.
6. SHA-256 **каждого** downloaded bundle file равен исходному, `verify_backup` проходит; pair restore создаёт новый root и сохраняет exact current/history/events/raw frames/ledger/receipt/cursor. Default revoke доступа, dedup и persistent push quarantine проверяются. Исходная fixture pair и bundle остаются неизменными.

Тестовый **зашифрованный репозиторий остаётся в R2**, его prefix/snapshot ID указаны в safe report; автоматического удаления/forget/prune нет. В локальной private Temp-папке остаются source fixture/bundle/download/restored pair, временные файлы restic и `result.json` **без секретов**. После ошибки/timeout возможен неполный prefix/lock; нельзя объявлять PASS или выполнять широкое удаление/unlock без отдельной проверки. При успехе `ok=true` и все validation flags подтверждены. Repository content/backup зашифрованы restic; формат/служебные метаданные репозитория не следует считать полностью скрытыми.

**Настоящий R2 cycle 23.10 — PASS.** Это только fixture acceptance, не production backup или расписание. Префикс специально тестовый; на Pi нельзя бездумно продолжать писать рабочие данные в него. [Evidence, результаты и ограничения](../../docs/plans/current/verification-2026-10-23-restic-r2.md).

## Что ещё не сделано

`SAVED` подтверждает **локальное сохранение/ACL**, не проверенные права/доступность bucket. Save-helper проверяет только структуру полей, HTTPS endpoint и его совпадение с account ID. Даже успешный отдельный S3 probe не доказывает фактический bucket scope выданного token без проверки Cloudflare policy.

Save-R2 и S3 probe не создают пароль restic. Отдельный `Save-ResticPassword.ps1` только локально сохраняет пароль, который вводит владелец. Test fixture repository init/encrypted upload/download/restore теперь проверены отдельным drill. **Production repository, реальный Pi/SSH transfer/Linux permissions, ежедневное расписание, recovery-password readback с независимого носителя и rotation ещё не выполнены.** Текущая проверка использовала пароль из локального DPAPI vault, не бумажной recovery copy. Публичный bucket моделей не используется; R2 object expiry поверх restic repository включать нельзя — retention должен выполнять restic.

## Проверки без настоящих ключей

```powershell
pwsh -NoProfile -File tools/backup/Test-SaveR2Credentials.ps1 -ScratchParent "C:\Users\vfree\AppData\Local\Temp\opencode"
pwsh -NoProfile -File tools/backup/Test-SaveResticPassword.ps1 -ScratchParent "C:\Users\vfree\AppData\Local\Temp\opencode"
python -m unittest discover -s tools/backup -p test_r2_probe.py -v
```

**26 Windows tests + 16 Python tests** используют только synthetic credentials: DPAPI encrypt/decrypt roundtrip, отсутствие plaintext в файлах/выводе, owner-only ACL, hidden prompt flow, отказ existing destination/Git/OneDrive/junction/UNC/foreign-or-insecure endpoint/bad input, optional operator token, jurisdiction endpoints, failure cleanup и executable entrypoint fail-closed. PS→Python handoff проверяется с mismatched bucket, который останавливается до HTTP. Python fake-S3 tests покрывают exact roundtrip, conditional conflict, чужой payload, lost acknowledgement, GET/DELETE/network failures, sanitized errors, SigV4 binding, TLS и redirect refusal. Никаких реальных keys, cloud или сети в этих unit-тестах. Временная синтетическая папка сохраняется для проверки, широких recursive deletes нет.

Дополнительно **11 Windows tests для restic-password helper**: exact DPAPI roundtrip (включая символы/пробелы), user-only ACL/no plaintext, refusal существующего output, длина/control characters/несовпадение, обязательная recovery attestation, cleanup после ошибки, два скрытых prompts без утечки в вывод и executable refusal до ввода. Только synthetic passwords, без настоящего пароля/restic/R2.

Для нового restic drill: `server/site_simulator/.venv/Scripts/python.exe -m unittest discover -s tools/backup -p test_restic_fixture_drill.py -v`. **11 unit/fake-runner tests + 1 opt-in real-restic LOCAL test** (полный текущий прогон: 12 passed). Для последнего задать только несекретные local paths: `AGROAI_TEST_RESTIC` — pinned restic.exe, `AGROAI_TEST_PARENT` — approved Temp parent. Без `AGROAI_TEST_RESTIC` этот один LOCAL test skipped, остальные не используют сеть. В тестах synthetic password/S3 values, fixture SQLite; локальный restic repository удаляется вместе с точной временной test-папкой, удалённых repositories там нет.
