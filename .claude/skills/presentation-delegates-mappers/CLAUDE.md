---
name: presentation-delegates-mappers
description: This skill applies when extracting ViewModel logic into presentation delegates, sharing MutableStateFlow with flow-layer collaborators, mapping UseCase domain models to UI models, or forwarding UI actions to navigators, events, and resources.
---

# Presentation Delegates And Mappers

Apply these standards to feature- and flow-layer presentation delegates and UI-only mappers.

## Presentation Delegates

- Extract a delegate for a distinct UI section, complex state mapping, or related side effects.
- Give each delegate one clear responsibility.
- Define the delegate contract as an interface and implement it with a function that returns an object expression:

```kotlin
fun SampleDelegate() = object : SampleDelegate {
    // Implementation
}
```

- Pass the `ViewModel`'s shared `MutableStateFlow` as a function argument when the delegate must emit state changes. The delegate must not expose that flow directly.
- Pass UseCases, Navigator, Events, or Resources as function parameters when required.
- Do not give a delegate a direct reference to its `ViewModel` or to another delegate.
- Keep action forwarding explicit: delegates may map state and route UI actions through existing Navigator, Events, or Resources dependencies.
- In launched delegate work, wrap a `getOrThrow()` use-case result in `runCatching` or `try/catch` before mapping it to state.

## UI Mappers

- A `ViewModel` receives domain models from UseCases.
- When a domain model shape differs from the UI shape, map it before the UI consumes it.
- Put the conversion in the flow layer as a top-level extension function named and organized as a `UiMapper`.
- Do not embed domain-to-UI model conversion directly in the `ViewModel`.

## Review Checklist

- Each delegate has one clear responsibility and an interface contract.
- Delegate implementations use the function-plus-object-expression form.
- Shared state is passed in only when updates are required and is never exposed by the delegate.
- Delegates depend on explicit parameters, not a `ViewModel` or another delegate.
- `getOrThrow()` calls in delegate-launched work are protected by `runCatching` or `try/catch`.
- Domain-to-UI shape conversion is a top-level flow-layer mapper rather than inline `ViewModel` logic.
