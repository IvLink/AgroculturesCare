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
- Define the UI mapper as an interface (`<Feature>UiMapper`) with a concrete `<Feature>UiMapperImpl`, and register it in the feature's Koin module (see `logic-koin-feature-wiring`). A UI mapper is **always** interface + Impl + Koin — never a top-level extension function or free function, even for a mapping simple enough to need no injected dependency. This keeps every UI mapper swappable and testable the same way, regardless of whether a given one happens to need a formatter today.
- This is deliberately different from a **remote mapper** (`XResponse.toDomain()`), which stays a plain top-level extension function in the domain module's `mapper` package (see `logic-module-structure` and `logic-domain-wiring`). Remote-to-domain mapping happens once, right at the network boundary, is pure, and never needs DI — domain-to-UI mapping is the one that goes through an injected interface.
- Do not embed domain-to-UI model conversion directly in the `ViewModel`; inject the `<Feature>UiMapper` interface as a constructor dependency and call it from the ViewModel or a delegate instead.

## Review Checklist

- Each delegate has one clear responsibility and an interface contract.
- Delegate implementations use the function-plus-object-expression form.
- Shared state is passed in only when updates are required and is never exposed by the delegate.
- Delegates depend on explicit parameters, not a `ViewModel` or another delegate.
- `getOrThrow()` calls in delegate-launched work are protected by `runCatching` or `try/catch`.
- Domain-to-UI shape conversion goes through an injected `<Feature>UiMapper` interface + Impl registered via Koin — never a top-level extension function, and never inline in the `ViewModel`.
- Remote-to-domain (`toDomain()`) mapping stays a plain extension function in `:domain`'s `mapper` package; only the domain-to-UI mapper is interface-based.
