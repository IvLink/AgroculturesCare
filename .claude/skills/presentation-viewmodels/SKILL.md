---
name: presentation-viewmodels
description: This skill applies when implementing or reviewing presentation-layer ViewModels, MutableStateFlow UI state, UI event dispatching, UseCase result handling, coroutine lifecycle behavior, or Navigator interactions.
---

# Presentation ViewModels

Apply these standards to feature- and flow-layer ViewModel implementations.

## State And Lifecycle

- Use `MutableStateFlow` for observable UI state and expose the mutable state directly from the `ViewModel`.
- Use `viewModelScope` for every coroutine whose lifetime is owned by the `ViewModel`.
- Prefer state-driven coordination over stored coroutine handles. Represent initialization readiness in `ViewState`, then gate UI content or actions until required state is available.
- Retain a coroutine handle only when cancellation, restart, or deduplication is explicit behavior.

## Dependencies And Results

- Declare ViewModel classes in a package containing `.flow`.
- Receive UseCases, Navigator, Events, and Resources through constructor parameters.
- Declare ViewModel constructor parameters as `val` properties, never `var` properties.
- Handle both `.onSuccess` and `.onFailure` from `UseCase.execute()` and map both outcomes to UI state.
- In `ViewModelScope.launch` or another ViewModel-owned scope, wrap a `getOrThrow()` use-case result in `runCatching` or `try/catch` before mapping it to UI state.
- Call an existing Navigator interface for navigation. A `ViewModel` must never access `NavController` directly.

## API And Structure

- Name public action functions with an `on` prefix, for example `onRefresh()` or `onButtonClick()`.
- Keep functions short and concise. Split complex logic into smaller private functions or presentation delegates.
- Keep each ViewModel under 500 lines. Extract section logic, complex state handling, or side effects into presentation delegates before exceeding that limit.
- Keep non-private mutable body properties limited to the shared `viewState`, a `ViewState`-typed property, or an explicit `Job`. Keep every other mutable implementation detail private.
- A delegated ViewModel may follow this form:

```kotlin
class SampleViewModel : ViewModel(), SomePartDelegate by SomePartDelegateImpl()
```

- The `ViewModel` is the only component that exposes its shared `MutableStateFlow`; presentation delegates may receive that state to emit updates.

## UI Events

- Name user-action event contracts with the `UIEvent` suffix.
- Declare each top-level `*UIEvent` contract as a `sealed interface` so dispatch is exhaustive. Nested event subgroups inside a `UIEvent` may use their enclosing sealed contract.

## Review Checklist

- UI state uses `MutableStateFlow`.
- Coroutines use `viewModelScope`.
- Every `UseCase.execute()` result handles success and failure.
- `getOrThrow()` calls in ViewModel-owned launched work are protected by `runCatching` or `try/catch`.
- Public action functions begin with `on`.
- Dependencies are constructor parameters.
- ViewModel constructor parameters are `val` properties.
- No direct `NavController` access exists.
- The ViewModel is in a `.flow` package and has no unsupported non-private mutable properties.
- Top-level UI event contracts are sealed interfaces.
- Initialization readiness is state-driven unless a stored coroutine handle has explicit cancellation, restart, or deduplication semantics.
- The ViewModel remains below 500 lines with concise functions.
