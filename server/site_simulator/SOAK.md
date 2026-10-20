# Изолированный multiprocess fault/soak

`tests/fault_soak.py` — **тестовый стенд**, не сервис и не генератор рабочей истории. Он создаёт только новую fixture-owned пару SQLite вне Git и не принимает пути к рабочим DB. Нет serial/HTTP/FCM imports, credentials, телефона или автоматического запуска backend/туннеля. Пороги и значения искусственные, не агрономические рекомендации. Подключать эти файлы к рабочему API нельзя.

## Запуск

Из `server/site_simulator` с установленными dev requirements и editable `server/pico_receiver`:

```powershell
& .venv/Scripts/python.exe tests/fault_soak.py --output 'C:\private-test-data\soak-NEW-RUN' --seconds 600 --seed 20261020
```

Родитель output должен существовать и быть приватным, сам output — **новый**. Существующая папка и Git checkout отвергаются; тест никогда не очищает чужие каталоги. На POSIX root создаётся 0700; на Windows заранее проверьте ACL родителя. После завершения остаются SQLite, fixture marker, policy и отдельные numbered bundle/restore copies. Они содержат **синтетические** данные. Удалять конкретный каталог завершённого теста — отдельное решение оператора, cleanup широких путей не выполняется.

По умолчанию 600 **реальных** секунд; `--seconds` допускает 1–86400. `--rounds 13 --seconds 120` — быстрый smoke, а не десятиминутный soak. Seed задаёт порядок сбоев/значений; длительность и число rounds зависят от скорости машины. Это не побайтовое воспроизведение UUID bundle и не фиксированная нагрузка в Hz. Child timeouts 20/30 s, kill/reap — 10 s. При остановке harness/OS по результатам незавершённого каталога нельзя объявлять PASS.

## Что проверяется

В каждом перемешанном цикле выполняются 13 действий:

- новые кадры, небольшой backlog (2–8 кадров), повтор уже committed кадра и новый boot/sequence=0;
- искусственный разрыв UTC без новых данных; last value/исходное время не подменяются временем импорта;
- повреждённый payload только в fixture acquisition: API должен отказать без продвижения cursor или изменения measurements/current, затем payload восстанавливается и catch-up повторяется;
- **принудительный kill настоящего дочернего Python-процесса** после SQL insert frame, update ledger, insert current reading либо update API cursor, но **до commit**. Контроллер получает handshake из точной точки внутри production `save`/`ingest_device`, вызывает `Popen.kill`, ждёт завершения и проверяет полный logical dump; незавершённая транзакция не должна оставлять половину кадра/истории/события/cursor;
- commit acquisition выполнен, но процесс убит до подтверждения: повтор должен вернуть `False`, не создать второй кадр;
- backup с неимпортированным suffix → verify → restore → catch-up без replay → отказ approval без нового post-restore кадра → новый кадр **только в восстановленной копии** → approve. Исходный bundle сверяется SHA-256 до/после;
- WAL checkpoint и чередование API journal modes DELETE/WAL между циклами; acquisition остаётся WAL.

Каждый worker заново открывает fixture store/archive/API. Между workers контроллер сверяет **каждый raw payload, значение, unit, quality, raw/calibration, timestamp**, точные history/current rows, receipt/cursor и boot ledger с независимым списком принятых тестовых кадров. Ожидаемый результат не строится вызовом API importer. Проверяются SQLite integrity/foreign keys и пустой push outbox: fixture не имеет права отправлять FCM. Отдельные unit-тесты намеренно ломают values/history/current/receipt/cursor/ledger и подтверждают, что oracle действительно падает, а не проверяет лишь counts.

`result.json` с `ok=true` записывается **только после финальной проверки**: wall time, seed, actions/rounds, количество subprocess/forced kills/backup cycles/frames. При ошибке остаётся `failure.json` с типом ошибки и counters, без payload/ключей. Exit code ненулевой; не считать частичный прогон успешным. Причина assertion видна в stderr, реальные приватные файлы стенду не передаются.

## Границы

- UTC **синтетический**, начинается 01.01.2026 и движется шагами 5 s плюс gaps. Он не доказывает точность часов Pi и не заменяет реальные host receipts USB. Wall duration измеряется отдельно monotonic clock.
- Workers последовательно управляются контроллером; это повторные процессы/транзакционные сбои, **не непрерывная конкурентная нагрузка HTTP/USB/FCM**. Конкурентные writers при backup отдельно покрыты unit/regression tests.
- `kill` пользовательского процесса — не потеря питания SSD/SD, не native Pico WDT/reset и не системная перезагрузка. На Windows `Popen.kill` — TerminateProcess; Linux/Pi ещё не проверены этим прогоном.
- Здесь нет REST/Android cache/lifecycle, реальной FID rotation, доставки push, сетевых туннелей или недельного физического накопления. Fixture-правила вычисляются, но DEVICE push-path проверяется отдельными unit-тестами, не этим soak.
- Результат короткого software stress не является обещанием 24/7 надёжности. Hardware acceptance, длительный Pi runtime/SD power loss, реальные опоры/датчики/USB 7 м обязательны после покупки.

[Текущий результат и точка продолжения](../../docs/plans/current/verification-2026-10-20-fault-soak.md), [backup/restore operator guide](BACKUP.md), [Pi templates](../../deploy/raspberry-pi/README.md).
