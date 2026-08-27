---
name: presentation-compose-screens
description: This skill applies when implementing or reviewing Compose UI screens, screen-level composables, UI action dispatch, design-system component usage, localized string resources, loading skeletons, or alert/error presentation in the ui-flow layer.
---

# Presentation Compose Screens

Apply these standards to feature- and flow-layer `@Composable` screens and their private sub-composables.

## Screen Contract

- Declare one top-level `@Composable internal fun <Feature>Screen(viewState: <Feature>ViewState, onAction: (<Feature>UiAction) -> Unit)` per screen.
- A Screen composable reads only `ViewState` and emits `UiAction`; it must never call a UseCase, Navigator, or Events directly, and must never hold a reference to the `ViewModel`.
- Build the screen from a design-system scaffold component that exposes `topBar`, `content`, and `footer` slots; do not hand-roll layout scaffolding.

## Loading, Content, And Skeletons

- Switch between loading and loaded content with `AnimatedContent` keyed on a single boolean/state field from `ViewState`, using a named `label` and an explicit transition (for example `fadeIn() togetherWith fadeOut()`).
- Provide a skeleton composable for every section that has a loading representation (for example `<Section>Skeleton()`, `ButtonSkeleton()`); never leave a section blank while `isLoading` is true.
- Guard content sections that depend on nullable `ViewState` data with `?.let { }` rather than force-unwrapping.

## Decomposition

- Extract each visually or logically distinct section into its own private `@Composable` (for example `<Feature>Content`, `<Section>Field`) that takes narrowly-scoped UI models plus an action callback, instead of growing one large composable.
- Extract sticky or conditional footer/header content into a small private composable/factory function returning the scaffold's slot type when that content needs its own `CompositionLocal` access or loading/loaded branching.

## Actions

- Every interactive element dispatches through `onAction(<Feature>UiAction.OnXxx(...))`; a composable never mutates state or triggers navigation itself.
- Use `combinedClickable` with `onLongClick` plus `LocalHapticFeedback.current.performHapticFeedback(...)` for press-and-hold actions (such as copy), firing the haptic before dispatching the action.

## Resources And Localization

- Access every string, icon, and other localized asset through a screen-scoped `CompositionLocal` (`Local<Feature>Resources.current`); never inline a hardcoded string or call `stringResource` directly inside a screen composable.
- Call `.getString()` for static labels and `.getString(arg1, arg2, ...)` for parameterized ones; keep any trimming/formatting of the built string in the caller, not the resource.
- Resolve display text for an enum or sealed value with a small `@Composable` extension function (for example `fun <Enum>.someText(): String`) that only dispatches on the value; keep it side-effect free.

## Feedback And Accessibility

- Drive transient feedback (success/info banners, snackbars) from a single nullable field on `ViewState`; route both explicit dismissal and any auto-dismiss/timeout callback through the same `onAction(OnHideAlert)`-style action.
- Merge descendant semantics (`Modifier.semantics(mergeDescendants = true)`) on grouped text elements (heading + caption, label + value) so assistive tech announces them as one node.

## Review Checklist

- The screen composable's only inputs are `ViewState` and `onAction`.
- Loading/loaded switching uses `AnimatedContent` with a label and explicit transition, backed by matching skeleton composables.
- Large sections are extracted into small, private, narrowly-scoped composables.
- Every interactive element dispatches a `UiAction`; no business logic lives in the composable.
- All strings/icons come from a `CompositionLocal` resources object, never hardcoded or `stringResource`.
- Transient feedback state is a single nullable `ViewState` field, dismissed through an action.
- Grouped text elements merge semantics for accessibility.
