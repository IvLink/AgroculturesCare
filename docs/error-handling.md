# Ошибки: доменный контракт и UI

Исходный проверенный срез: 10.10.2026. Дополнение контракта отмены: 24.10.2026. Описывает активные features; старый `monitor` не включён в текущий app graph.

## Путь ошибки

```text
Source / Repository / executeActual: throw
    → BaseUseCase.execute
    → ExceptionsResolver
    → Result.failure(BusinessException)
    → onFailure / guarded getOrThrow в presentation
    → UIError или feature-specific blockingError / uiError
    → экран ошибки с retry либо inline-warning с сохранённым содержимым
```

`throw` внутри источника, repository или `executeActual` сам по себе не означает краш: recoverable ошибка переводится в `Result.failure` на границе use case. `getOrThrow()` повторно выбрасывает сохранённую ошибку, поэтому вызывающий presentation-код обязан защищать его `try/catch`.

Ленивое чтение `useCases.prepare/ask/...` может выбросить исключение **до** `execute()` — например, при создании модели в Koin. Это отдельная граница: Agent/Diagnosis защищают и чтение свойства, и выполнение операции, разрешая тяжёлые зависимости на `Dispatchers.Default`.

## Severity — относительно операции

| Сценарий | Классификация / UI |
|---|---|
| Подготовка обязательного справочника не завершилась | Blocking: вход в feature недоступен, повторяется подготовка |
| Начальная загрузка истории/участка не дала содержимого | Blocking: контент не заменяется ложным «список пуст», retry исходного loader |
| Обновление при уже имеющемся успешном payload | Warning: старый payload остаётся, ошибка и повтор рядом с ним |
| Ошибка анализируемого кадра (`LeafDetectionFailedException`) | Warning: preview остаётся, можно сбросить ошибку и снять ещё раз без rebind камеры |
| Не удалось открыть/bind камеру | Blocking для камеры: требуется явный повтор её привязки; навигация приложения доступна |
| Сохранение наблюдения, удаление, thumbnail | Warning/placeholder: не блокирует полученный результат или всю историю |
| Погода/геолокация недоступны | Ошибка соответствующей секции/статус; датчики и график остаются доступны |
| Ответ агента, поиск препаратов, расчёт | Warning с сохранением вопроса/предыдущих результатов; retry именно неудачного действия |

`BlockingException` не означает «приложение больше нельзя использовать» и не является фатальной ошибкой процесса. Это недоступность обязательного содержимого конкретной feature/операции.

`WarningException` не означает «не нужно обрабатывать». Требуются отдельное inline/alert-состояние и доступные действия повтора/закрытия; нельзя превращать warning в общий экран ошибки, уничтожающий пригодный результат.

## Resolver и propagation

- `DefaultExceptionsResolver`: сохраняет готовый `BusinessException`, неизвестную recoverable ошибку делает `WarningException`. Оставлен для необязательных действий.
- `BlockingExceptionsResolver`: также сохраняет готовую бизнес-ошибку; неизвестную recoverable ошибку делает `BlockingException`. Подключён к `PrepareKnowledgeUseCase`, `LoadObservationsUseCase`, `LoadGreenhouseUseCase` в production DI.
- `ScanExceptionsResolver`: неизвестная recoverable ошибка анализа → `LeafDetectionFailedException`, наследующий `WarningException`. Это правильная классификация отдельной попытки анализа; failure события получает `ScanViewModel`.
- Демо-ошибка подключения участка теперь выбрасывает `BlockingException`: нового dashboard нет. Если ранее успешно полученное содержимое остаётся пригодным, presentation явно показывает refresh failure как warning.
- `CancellationException` и `Error` не разрешаются в бизнес-ошибку. `BaseUseCase`, resolvers и presentation mapping повторно выбрасывают их через `rethrowIfUnrecoverable()`. Отмена не является отказом/ошибкой для пользователя, а фатальный сбой runtime нельзя показывать как обычную ошибку с повтором.
- `BaseFlowUseCase` в текущем репозитории отсутствует; потокового контракта здесь не меняли.

Не следует менять default resolver на «всё Blocking»: тип исходного `IOException` не определяет, можно ли продолжить пользоваться экраном. Нужны контекст операции и explicit known business errors.

### Отмена: общий контракт вместо ручных проверок в экранах

`UseCase.execute()` по-прежнему возвращает **`Result<T>`**: success либо recoverable business failure. `CancellationException` и fatal `Error` **выбрасываются**, а не возвращаются в `Result.failure` или третьем состоянии `Cancelled`. Отмена — управление lifetime текущей операции, не ошибка для UI. Сигнатуры UseCases/агрегатов и правила resolver не меняются.

`BaseUseCase.execute` использует `runCatchingCancellable` из `core/error`:

- проверка **текущего caller context** до операции;
- проверка после normal return, включая зависимость, вернувшую поздний success после отмены;
- при catch сначала rethrow cancellation/fatal, затем проверка caller перед recoverable failure;
- только активная операция отдаёт recoverable failure в feature resolver. Обычный `IOException`/другой `Exception` после cancellation больше не становится бизнес-ошибкой.

Один `catch (CancellationException)` этой гарантии не даёт: после отмены зависимость может выбросить обычное исключение. `suspend` также не означает, что в данном вызове действительно произошла приостановка. Выход из `withContext(NonCancellable)` на том же dispatcher сам по себе не запрещает последующий код.

Presentation использует `handleCancellable(operation, onSuccess, onFailure)`:

- **operation** охватывает lazy DI resolution и `execute().getOrThrow()`, но не публикацию результата;
- **onSuccess/onFailure** — несуспендирующие callbacks, меняющие UI только после общей проверки;
- recoverable ошибка success mapper сохраняет прежний путь в onFailure; cancellation/fatal не превращаются в UI error;
- helper не создаёт Job/scope и не переключает dispatcher. ViewModel lifetime, явные Job отмены/перезапуска и structured concurrency остаются прежними.

Один BaseUseCase не заменяет presentation boundary: lazy property может упасть до execute, а сторонняя/тестовая реализация интерфейса UseCase может проглотить cancellation. В Diagnosis operation/result publication разделены: поздний успешный ответ после Reset не меняет ни видимое состояние, ни documents.

Optional cache/weather fallbacks используют `runCatchingCancellable` вместо повторяемого `rethrow + ensureActive`. Полученный от стороннего weather UseCase `Result.failure(CancellationException/Error)` разворачивается и продолжает распространяться, не становится `WeatherFailure.NETWORK`.

**Не заменять этим helper низкоуровневые checkpoints.** В file/stream loops, перед установкой/удалением файлов, recovery SQLite/thumbnail и после обязательного NonCancellable push opt-out проверки сохранены. SHA-256 установленной модели/готовой `.part` теперь suspend/checkpoint-aware; `ModelDownloader.isPresent` также suspend, чтобы проверка большого файла могла прекратиться между chunks. Helper не прерывает произвольный blocking/native вызов и не откатывает уже совершённую запись. Не добавлять `NonCancellable`, GlobalScope/application scope или новый Job ради обхода отмены.

Перед добавлением ручного `ensureActive` в ViewModel выбирать общий boundary; перед удалением checkpoint в I/O определять, где операция реально проверяет отмену. Регрессии должны проверять **поздний success, поздний обычный failure, отсутствие resolver/fallback/mapper/UI после отмены, fatal propagation и сохранность файлов**, а не количество вызовов метода. [Текущий срез и verification](plans/current/verification-2026-10-24-cancellation-contract.md).

## Presentation

`ui-core/error/UIError` содержит только immutable message/id/key и две severity. Throwable, Activity и retry lambda в состоянии не сохраняются. Extensions `toUIError`, `asBlockingUIError`, `toLoadUIError` выполняют классификацию вне ViewModel; UI ветвится по UI-модели, не по domain exception.

- Agent: подготовка → `Failure(UIError.Blocking)`; неудачный optional вопрос → `Question(question, UIError.Warning)`. Повтор использует тот же вопрос, закрытие warning сохраняет его форму. Вопрос до завершения подготовки не отправляется.
- Diagnosis: подготовка → blocking; шаги → typed `uiError`, предыдущий диагноз/documents/offers сохраняются. `OnRetry` возвращается к той же операции и её параметрам. Повтор поиска/расчёта восстановленного snapshot не запускает обязательную подготовку моделей заново.
- Pending diagnosis route помечается завершённым только после настоящего успеха. Обработанная ошибка не считается успешной доставкой; retry сохраняет request ID и завершает его после успеха.
- Scan: `OnAnalysisFailed` → warning mapping; `OnCameraFailed` → blocking camera mapping. Warning сбрасывается без изменения `cameraRetryKey`; blocking retry меняет ключ и перепривязывает CameraX. Сохранение истории имеет отдельный `historySaveFailed`, не стирающий кандидата.
- History/Greenhouse: отдельные `blockingError` и warning `uiError`. У истории `hasLoaded` отличает успешно загруженный пустой список от отсутствия успешной загрузки. Смена фильтра начинает новую загрузку; failed refresh существующего payload оставляет его доступным.
- Thumbnail: guarded lazy property/execute/decode; обычная ошибка даёт placeholder, cancellation продолжает распространяться.
- `WeatherServiceException.failure` переводится в `WeatherFailure` погодной секции. Provider URL с `appid` не используется как пользовательское сообщение.
- Permission denial и camera healthy/uncertain/rejected — ожидаемые значения результата, не технические exceptions. Не нужно переводить их в `BlockingException`/`WarningException`.
- Загрузчик моделей использует собственный `ModelDownloadState.Error` с повтором; его cancellation уже распространялась корректно, ради этой проверки state machine не переписывалась.

## Поиск препаратов: сеть, сервер и стабильный scroll

- `WebSearchRepositoryImpl` делегирует `WebSearchNetworkSource`; endpoint/HTTP/decode находятся в source, response-to-domain mapper остаётся чистым.
- `WebSearchExceptionsResolver` отличает connection, timeout, HTTP 401/403, 429, 5xx и остальные отклонённые запросы. Проверяются причины обёрнутых исключений: Ktor может завернуть timeout чтения body в несколько `ClosedByteChannelException`. Обход cause chain защищён от циклов по identity.
- HTTP-статус проверяется до JSON decode. Некорректный успешный JSON, `{}` и error-only body не считаются успешным пустым поиском; поле `shopping` обязательно. Корректный `shopping: []` остаётся успешной пустой выдачей.
- Стабильные `ErrorKeys` локализуются в `UIErrorResources`: заголовок и описание различаются. Например, connection → «Ошибка подключения» + просьба проверить интернет; HTTP 5xx → «Ошибка сервиса поиска» + пояснение о временной недоступности. Отдельные тексты есть для таймаута, лимита, отказа доступа и некорректного ответа. Request URL/headers/body не показываются в этих сообщениях.
- В рекомендациях `ScrollState` сохраняется над условными ветками. Кнопки поиска/расчёта/сброса остаются в layout и отключаются во время запроса. Progress/warning добавляются после стабильного содержимого; приложение не прокручивает экран к ошибке. Пользователь может сам прокрутить к пояснению/повтору.
- Readiness публикуется после освобождения action guard: `running = null` устанавливается до `busy = null`. Успех внутри шага сохраняет busy до finally. Это устраняет найденную на телефоне гонку, когда следующий шаг игнорировался после уже показанного успешного результата.

## Проверка

Адресные host-наборы 19 модулей: **546 passed / 1 skipped / 0 failures / 0 errors**. Пропущен opt-in live OpenWeather probe. Включены core/use case/resolvers, UI mapping, scan/analyzer, greenhouse/history, Agent/Diagnosis, permissions, RAG/agent/dose domains, shared downloader и application runtime.

Регрессии проверяют propagation cancellation/fatal, отсутствие вызова resolver для них, cause/id/key preservation, обработку lazy resolution failure, blocking retry, warning dismissal, сохранение payload, точные параметры retry, pending route completion, успешно пустую историю и отсутствие лишнего camera rebind.

После доработки поиска адресный host-набор: **83 passed / 0 failures / 0 skipped** — web/domain 32, ui-core 23, diagnosis/ui-flow 28. Включены streamed-body connection/timeout, HTTP/schema errors и четыре детерминированных regression tests для немедленного следующего действия/retry при публикации readiness. Число 546 выше относится к предыдущему широкому прогону и не складывается с этим набором.

APK, lint, shared/scan/agent/diagnosis/web instrumentation APK и common metadata собраны успешно. Телефон вновь подключён; выполнены **43 device-теста / 0 failures**: shared 17, scan 22, Agent ViewModel 1, Diagnosis ViewModel 2, Web DI 1. На длинных рекомендациях проверены controlled connection и HTTP 503: scroll до запроса/во время поиска/после ошибки **7746 px**, bounds кнопки одинаковы. Проверены точные localized title/description, сохранение рекомендаций, повтор и скрытие warning. Эти сценарии используют настоящий screen/ViewModel и управляемые ошибки, без Gemma и отключения сетевых интерфейсов телефона.

Финальный обычный APK установлен через `adb install -r` с сохранением данных; холодный старт показал проверку имеющихся моделей. Новый реальный запрос без сети/живой HTTP 503 обычного приложения здесь не воспроизводились. Thumbnail composition/decode placeholder отдельно на устройстве не проверялся; iOS native runtime на Windows не запускался.
