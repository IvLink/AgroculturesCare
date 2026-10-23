# Private R2: локальные credentials и настоящий S3 roundtrip — 21.10.2026

## Итог

Владелец создал отдельный bucket **`agroai-backups`** и R2 S3 credentials. На screenshot политики были выбраны только этот bucket и Workers R2 Storage Bucket Item Read/Edit; широкие account/admin rights не требовались. Полные секреты/скриншот с секретами в чат/репозиторий не выводились.

Владелец самостоятельно запустил [Windows save-helper](../../../tools/backup/README.md) и подтвердил `SAVED` для `C:\Users\vfree\.agroai-secrets\r2-backup`. Данные сохранены с CurrentUser DPAPI и проверенными user-only ACL, отдельно S3 pair и operator API Token. Агент не открывал Screenshot_3 и не выводил содержимое credential files. После отдельного разрешения владельца сетевой helper локально расшифровал S3 document в память и использовал его **только внутри subprocess**, без argv/env/plaintext temp/logs. Operator API Token не читался для проверки R2.

**Настоящий roundtrip из Windows в R2: PASS.**

| Операция | Результат |
|---|---|
| HEAD нового уникального key до записи | 404, существующие объекты не перезаписываются |
| PUT небольшого synthetic JSON, `If-None-Match: *` | PASS, `written=true` |
| GET + точное сравнение содержимого | PASS, `read_verified=true` |
| DELETE только созданного тестового key | PASS, `deleted=true` |
| HEAD после удаления | 404, `absence_verified=true` |
| Итоговый sanitized report | `ok=true`, `error=null`, `cleanup_error=null` |

Точный тестовый key: `agroai-access-check/451c049be3864b81b16d89c56dd7d90b.json`. Это UUID namespace для теста, не credential. Он **удалён**, отсутствие подтверждено отдельным запросом. Другие объекты/buckets, public model bucket, telemetry SQLite, телефон, Pico/serial, Firebase и текущий backend/Cloudflare не затрагивались.

До успешного roundtrip две попытки остановились локально на этапе Python start: Windows возвращал несколько `python.exe` из PATH. Исправлен выбор первого Application path, затем handoff проверен на synthetic vault с заведомо чужим expected bucket **без HTTP**. В этих неудачных попытках cloud probe не запускался, удалённых объектов не создавалось. Сырые exception/provider messages и секреты не печатались.

## Повторяемый инструмент и safety

- `Save-R2Credentials.ps1`: скрытые prompts, DPAPI, private ACL до записи, exclusive new destination, fixed-name staging cleanup, отказ Git/OneDrive/junction/UNC; другие секреты владельца не меняет.
- `Test-R2Access.ps1`: read-only ACL checks/decrypt vault → anonymous stdin pipe → stdlib `r2_probe.py`. Только expected bucket, account-specific verified HTTPS, SigV4 `auto`, без redirects и cloud/admin listing.
- Уникальный key + preflight HEAD + conditional PUT. Никакого overwrite или DELETE чужого существующего key. При lost PUT response cleanup требует точного совпадения собственного nonce/payload; при неопределённости выводит failure/key, не широкое удаление.
- Вывод — allowlisted JSON флаги и несекретный object key. Vault после проверки не перезаписывается. Windows DPAPI не переносится на Pi как готовый config: нужен отдельный SSH transfer/Linux 0600 setup.

## Проверки и артефакты

- **26 synthetic Windows tests PASS**: encrypt/decrypt, ACL, скрытый prompt, no plaintext, refusal/cleanup, no-network PS→Python handoff и неизменность vault.
- **16 Python unit tests PASS**: fake S3 roundtrip/faults, conditional safety, scoped config validation, signature binding, TLS/redirect refusal и error sanitization.
- PowerShell parser, Python compileall, docs links и `git diff --check`: PASS.
- Это отдельные **42 helper tests**, не новый общий Android/server/Pico regression. Production runtime код не менялся.

Из корня репозитория:

```powershell
pwsh -NoProfile -File tools/backup/Test-SaveR2Credentials.ps1 -ScratchParent 'C:\Users\vfree\AppData\Local\Temp\opencode'
python -m unittest discover -s tools/backup -p test_r2_probe.py -v
pwsh -NoProfile -File tools/backup/Test-R2Access.ps1
```

Последняя команда выполняет настоящие remote операции, только по разрешению владельца. Sanitized successful report — `C:\Users\vfree\AppData\Local\Temp\opencode\r2_access_probe_20261021.json`, без account/access/secret/token/endpoint values. Synthetic unit artifacts остаются в отдельных `.r2-vault-*` каталогах approved Temp. Их DPAPI документы содержат только искусственные keys.

## Точка продолжения и ограничения

Исходный HEAD **`ea2e14e`** — зафиксированный предыдущий fault/soak. Новые helpers/tests/docs входят в отдельный разрешённый владельцем коммит `add secure R2 credentials and encrypted restic fixture drill`; `opencode.jsonc` не менялся агентом и в коммит не включается. Push/merge не выполнялись.

Доступ на PUT/GET/DELETE к backup bucket подтверждён с Windows. Фактические права на другие buckets не проверялись, bucket privacy/read/list/multipart/usage/cost не аудитировались. Это **не проверка restic или шифрования backup**: uploaded payload искусственный и несекретный, затем удалён. Restic repository/password/recovery copy, retention/rotation/systemd timer, автоматический upload и восстановление зашифрованного pair bundle пока **не настроены**. Следующий отдельный шаг — пароль restic/recovery вне Pi и согласованный fixture pair → encrypted R2 repository → download/restore; реальные данные автоматически не резервируются.

Аппаратная приёмка Pico/Pi/датчиков/UTC/питания/USB 7 м и настоящий DEVICE → API/FCM → Android остаётся обязательной. Скрипты доступа/backup не требуют домена или публичного API/Quick Tunnel.

**Продолжение 23.10:** владелец сохранил отдельный пароль restic и разрешил полный [encrypted fixture pair roundtrip](verification-2026-10-23-restic-r2.md). Он прошёл с настоящим R2 и неправильным паролем exit 12; это последующий самостоятельный срез, не расширение первоначального one-object probe. Production timer/rotation/Pi runtime по-прежнему не внедрялись.
