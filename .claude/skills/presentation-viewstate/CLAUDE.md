---
name: presentation-viewstate
description: This skill applies when creating or reviewing presentation ViewState data classes, immutable UI properties, derived state, UI error representation, or collections exposed to Compose UI.
---

# Presentation ViewState

Apply these standards to feature- and flow-layer ViewState models.

## Model Contract

- Declare `ViewState` in a package containing `.flow` or `.ui`, and keep it at 250 lines or fewer.
- Represent `ViewState` as a `data class` annotated with `@Immutable`.
- Include all state required to render the UI.
- Declare properties with `val`; never use `var`.
- Use `ImmutableCollection<T>` instead of `List<T>` for collections held by `ViewState`.
- Represent "no internet connection" and "technical error" with a nullable `UIError`; `null` means there is no such error.

## Derived State

- Use computed `val` properties for simple derived state, for example:

```kotlin
val hasError: Boolean
    get() = uiError != null
```

- Extension functions on the `ViewState` may provide derived state or state transformations.
- Keep `ViewState` a pure data holder. Move complex decisions and side effects out of it.

## Related UI Models

- A top-level type named `*UiModel` must be a `data class`, `sealed class`, or `enum class`; an interface is also valid for a sealed hierarchy.
- Keep `UiModel` immutable and use it only for presentation-layer shapes.

## Review Checklist

- The type is an `@Immutable` data class.
- The `ViewState` is in a `.flow` or `.ui` package and does not exceed 250 lines.
- Every property is a `val`.
- UI errors use nullable `UIError` where applicable.
- Collections use `ImmutableCollection<T>`.
- Derived values are simple computed properties or extensions.
- No complex logic or side effects are embedded in the state model.
- Top-level `UiModel` types use an immutable data, sealed, enum, or interface shape.
