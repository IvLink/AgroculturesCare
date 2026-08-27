---
name: logic-exceptions
description: This skill applies when modeling domain/business exceptions, implementing an ExceptionsResolver, or mapping a caught exception to presentation-layer UI error state.
---

# Logic Exceptions

Apply these standards to business-exception modeling in `:feature:domain` and to its presentation-layer mapping.

## Exception Hierarchy

- Model recoverable business failures as a `sealed class BusinessException(cause, id, key, message) : ApplicationException(...)`; do not throw or catch plain `Exception`/`RuntimeException` across a UseCase boundary.
- Carry an optional `id` and `key` on every `BusinessException` so a specific backend-driven error can be identified and localized downstream, in addition to a human-readable `message`.
- Provide exactly two severities unless a new UI treatment justifies a third: `BlockingException` for failures that prevent the feature from rendering its content, and `WarningException` for failures the user can dismiss and retry inline without losing the screen.

## Resolver Contract

- Expose a single-purpose `ExceptionsResolver.resolveException(exception: Throwable): BusinessException`, implemented per feature (or shared where identical), so every UseCase converts arbitrary throwables into a known `BusinessException`.
- Never resolve or classify exceptions manually inside `executeActual`; rely on the shared `BaseUseCase.execute()` contract to call the resolver for every thrown exception before wrapping it in `Result.failure`.

## Mapping To UI

- On `.onFailure`, convert the resolved `BusinessException` to UI state through a small extension (for example `Throwable.asFullScreen(onTopBarLeadingClick, onPrimaryButtonClick)`); never branch on exception type with `is`/`when` inline in the ViewModel body.
- Wire a full-screen error's primary-button retry back to the same function that produced the failing state (for example `onPrimaryButtonClick = ::loadDetails`), so every blocking failure stays recoverable.
- Keep `WarningException` handling out of the full-screen error path; surface it as inline/alert-level feedback instead, driven by its own `ViewState` field.

## Review Checklist

- Business failures are modeled as a sealed `BusinessException` hierarchy carrying `id`/`key`/`message`.
- Every failure is either `BlockingException` or `WarningException`, matching the UI treatment it receives.
- A dedicated `ExceptionsResolver` converts throwables to `BusinessException`; UseCases never classify exceptions themselves.
- ViewModel failure handling maps through a UI extension, not inline type checks.
- Full-screen (blocking) errors always wire a retry back to the original loader.
