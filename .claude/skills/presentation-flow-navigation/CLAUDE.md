---
name: presentation-flow-navigation
description: This skill applies when registering a feature's destinations in the navigation graph, implementing a flow's EntryPoint composable, building a DependenciesContainer, wiring feature-scoped resources through a CompositionLocal, or handling incoming navigation results in a flow.
---

# Presentation Flow Navigation

Apply these standards to how a feature's flow is registered in navigation and wired from DI down to its screens.

## Navigation Graph Registration

- Group a feature's destinations into a private `NavGraphBuilder.<feature>()` extension function; register it with a single call from the shared `NavGraphBuilder.navigationGraph()`. Never register a destination composable directly on the root graph builder from feature code.
- Use `сomposable(destination = ...)` for a destination.
- Build the flow's `<Feature>DependenciesContainer` once per destination with `koinInject { parametersOf(payload) }`, passing the navigation payload through a parameterized Koin factory (see `logic-koin-feature-wiring`). Never construct the container's members individually inline in the destination lambda.

## Cross-Flow Navigation Results

- Capture a result coming back from another flow with `remember { mutableStateOf<NavResult<T>?>(null) }` plus a result-listening effect (for example `NavResultEffect<T>(key) { result -> ... }`) at the destination level, keyed by a shared result key constant.
- Pass the captured result down to the `EntryPoint` composable as a plain parameter; do not plumb it through Koin or a shared mutable singleton.

## EntryPoint

- `<Feature>EntryPoint(dependenciesContainer, ...)` is the single public composable a `NavGraphBuilder` extension calls for a flow.
- Inside it, build the flow-level `<Feature>Navigator` (wrapping `dependenciesContainer.externalNavigator`) through a `viewModel { }` factory, not a bare object construction, so it survives recomposition/process death the same way a screen ViewModel does.
- If the flow has more than one internal screen, drive an internal `NavDisplay`/sub-graph off that navigator's actions, with an `entryProvider` that maps each internal destination to its own private `<Screen>Entry` composable.

## Screen Entry

- A `<Screen>Entry` composable is the only place that constructs that screen's `ViewModel`, via `viewModel { <Feature>ViewModel(payload = ..., navigator = ..., useCases = container.useCases, uiMapper = container.uiMapper, events = container.events) }`.
- Route an incoming navigation result into the ViewModel from `LaunchedEffect(key1 = result) { if (...) viewModel.someRefreshMethod() }`, calling a dedicated public ViewModel method — never by re-triggering `init` or reconstructing the ViewModel.
- Wrap the `Screen` composable with `Provide<Feature>Resources(container.resources...) { <Feature>Screen(viewState = viewModel.viewState, onAction = viewModel::onAction) }` so the screen (per `presentation-compose-screens`) reads resources only through the `CompositionLocal`.
- Call the shared full-screen error handler (for example `HandleUiError(viewModel, viewModel.viewState.uiError)`) once, immediately after rendering the `Screen`, so blocking-error presentation stays centralized (see `logic-exceptions`).

## Resources CompositionLocal

- Expose feature-scoped resources with `internal val Local<Feature>Resources = staticCompositionLocalOf { <Feature>Resources() }` and a matching `@Composable fun Provide<Feature>Resources(resources, content)` wrapper; never pass resources down as a constructor/parameter chain through multiple composables.

## Review Checklist

- The feature's destinations live in a private `NavGraphBuilder.<feature>()` function, called once from `navigationGraph()`.
- Each destination builds its `DependenciesContainer` via `koinInject { parametersOf(payload) }`.
- Cross-flow results are captured with `remember`/a result effect and passed down as a parameter, not through DI.
- The flow's navigator is created with `viewModel { }` inside `EntryPoint`; multi-screen flows drive an internal `NavDisplay` off it.
- Each `<Screen>Entry` is the sole place its ViewModel is constructed, its resources are provided, and its full-screen error handler is invoked.
- Feature resources are exposed through a `CompositionLocal` + `Provide...` wrapper, not threaded through parameters.
