# Cancellation contract: BaseUseCase и presentation — 24.10.2026

## Статус и границы

Исходный HEAD **`d97281d`** — R2/restic helpers. По запросу владельца усилен контракт отмены без нового third result state. По разрешению от 25.10 срез сохраняется отдельным коммитом `centralize coroutine cancellation boundaries`, push/merge не выполнялись. Пользовательский `opencode.jsonc` не менялся; существовавшая до задачи import-only правка `ModelDownloadManager.kt` сохранена в рабочей папке отдельно вне коммита, код этого файла дополнен, а не сброшен.

Android/Kotlin/coroutines slice: Kotlin **2.4.10**, coroutines **1.11.0**, AGP **9.3.3**, Gradle **9.7.1**. Реальные sensors/Pi/USB/FCM, рабочие API/SQLite, ключи/пароль R2/restic и телефон не используются; приложение на телефоне не переустанавливается.

## Исходная причина

Review нашёл **34 вызова `ensureActive` в 10 production Kotlin files** (без imports). Из них 17 в presentation, 6 в domain UseCases, 11 в downloader/storage. До правок адресные 124 JVM/Android-host tests прошли.

В approved Temp выполнен `EnsureActiveReviewProbe.kt` с текущим до правок `core-jvm.jar` и version-matched coroutines. Подтверждено:

1. Same-dispatcher `withContext(NonCancellable)` может вернуть результат и продолжить работу после отмены caller.
2. Старый BaseUseCase мог получить обычный поздний exception после caller cancellation, вызвать resolver и вернуть Result.failure. Ручные checks в экранах маскировали последующую публикацию.

Это не повод превращать cancellation в бизнес-ошибку. Нужен единый boundary и сохранённые low-level cooperative checkpoints.

## Изменение

- `UseCase.execute` сохраняет `Result<T>`; KDoc явно требует thrown cancellation/fatal. Нет нового `Cancelled`/`Exception` result case и миграции публичных моделей/DI.
- `core/error/runCatchingCancellable`: один caller-context boundary до/после операции и перед normal failure; cancellation/fatal rethrow до resolver/fallback.
- `core/error/handleCancellable`: protected operation + **отдельные** non-suspending success/failure callbacks. Предохраняет lazy DI и custom UseCase, возвращающий после отмены; сохраняет обработку recoverable mapper errors. Не создаёт scope/Job и не меняет dispatchers.
- Agent/History/Greenhouse/Diagnosis ViewModels и permission delegate больше не содержат ensureActive. Diagnosis step теперь generic operation/result callback: late success после Reset не записывает answer/documents до проверки. Ticker cleanup, retries/pending navigation readiness и Job ownership сохранены.
- `LoadGreenhouseUseCase`: cache/remote/weather capture через общий helper, без ручных checks. Optional ошибки не стирают пригодный response; cancellation/fatal не становятся offline fallback или weather warning, включая неправильно завёрнутый Result от custom weather UseCase.
- `ModelDownloadManager`: общий outcome boundary для final state и manifest fallback, per-file checkpoints и cancellation→Idle cleanup сохранены. `ModelDownloader.isPresent`/SHA-256 стали suspend; streaming SHA проверяет отмену на каждом chunk.
- Не менялись `AgroAgentRepositoryImpl.ask`/его structured coroutineScope, production DI lifetime/onClose, permissions host и public business result types. Application scope/GlobalScope/новые background owners не добавлялись.

Оставшиеся **14 ensureActive calls в 5 файлах**: 3 централизованных (`RunCatchingCancellable`), 5 downloader (stream/resume/hash/install), 2 manager per-file, 3 thumbnail/SQLite storage, 1 после обязательного NonCancellable push opt-out. Это не обещание атомарности cancellation/commit или остановки внутри произвольного native/blocking вызова.

## Новые регрессии

- Core boundary: exact success/failure, cancellation/fatal escape, pre-cancelled caller, late success/error после NonCancellable, fatal priority после cancellation.
- Core delivery: late success/error не вызывают mapper/error callback, ordinary success-mapper exception попадает в failure, fatal не маппится.
- BaseUseCase: late ordinary error после caller cancellation не вызывает resolver и не возвращает failure.
- Greenhouse domain: late remote success/error не запускает disk fallback/cache/weather/resolver; custom weather Result.failure с cancellation/fatal продолжает распространяться.
- Diagnosis VM: late successful answer после Reset не меняет clean input state; существующий тест late failure сохранён.
- Downloader: точный SHA-256 `abc`; deterministic in-memory stream отменяет текущую operation после первого chunk, второй read не происходит, caller закрывает stream, parent остаётся active. Реальных больших моделей/диска/сети этот тест не требует.

## Проверка

Первый integrated core run выявил тестовый assertSame на восстановленном coroutine stack-trace throwable. Исправлена проверка **класса/сообщения/origin cause**, как в существующих BaseUseCase tests; production rethrow policy не ослаблена. Последующий адресный compile/test run прошёл. Финальный полный regression/APK/lint/common metadata — **PASS** (`BUILD SUCCESSFUL`, 5m 3s).

| Проверка | Результат |
|---|---|
| JVM/Android host tests, 22 модуля | **795 passed / 1 skipped / 0 failures / 0 errors** |
| Новые регрессии контракта/late results/hash | **22 tests**, включены в общий count |
| `:androidApp:assembleDebug` | PASS, APK собран, **не установлен** |
| `:androidApp:lintDebug` | PASS: **0 fatal/errors**, 14 warnings |
| `:shared:compileCommonMainKotlinMetadata` и зависимости | PASS |
| Docs/local links, `git diff --check` | PASS |

Из 796 найденных test cases один skipped — opt-in live OpenWeather probe (`liveKtorParserReturnsCurrentConditionsAndFortyForecastPoints`), не сценарий cancellation. Core — 28, permissions domain/UI — 21/25, history domain/data/UI — 28/18/34, greenhouse domain/data/UI — 151 passed + 1 skipped / 31 / 65, Agent domain/UI — 93/13, Diagnosis domain/UI — 11/29, shared — 27; остальные core-android/UI-core/dose/web/RAG/scan/app входят в тот же count. Точные counts всех 22 модулей сохранены в `cancellation_contract_summary_20261024.json` approved Temp. Два прежних набора 124/адресный compile run не прибавляются к 795.

APK SHA-256: `85526f3a25238bf5565d0afcc0f705372abf96a1eb7dbbfc2a67e81e95521b26`. Установленный на POCO APK, его привязки/opt-in/cache не менялись. Device/instrumentation tests и ручной прогон телефона не выполнялись, iOS native runtime на Windows не запускался. Kotlin/coroutines поведение проверено на JVM/Android-host и common metadata; аппаратное поведение/часы/USB/FCM/R2 к этому срезу не относятся.

Команды полного прогона: core/history/greenhouse/permissions JVM tests и Android host tests активных features (dose/web domain — именно Android host targets), `:androidApp:assembleDebug`, `:androidApp:lintDebug`, `:shared:compileCommonMainKotlinMetadata`, последовательно с `--no-parallel --max-workers=1 -Pkotlin.incremental=false -Pkotlin.compiler.execution.strategy=in-process`. Финальный лог approved Temp: **`cancellation_contract_verified_20261024.log`**. Ранние `cancellation_contract_first_20261024.log`, `cancellation_contract_second_20261024.log`, `cancellation_contract_full_20261024.log` сохраняют промежуточный assert и исправленную ошибку выбора Gradle target (`dose/domain` и `web/domain` не имеют jvmTest); они не выдаются за финальный PASS. Deprecation warnings AGP/Gradle и `monthNumber` остаются, миграция build plugins не входит в этот срез.

Срез реализован и проверен, документация и точка продолжения обновлены, разрешение владельца на отдельный коммит получено 25.10. Оборудование и deployment остаются отдельными этапами. Не возвращаться к нулю ensureActive механическим удалением оставшихся cooperative checkpoints.
