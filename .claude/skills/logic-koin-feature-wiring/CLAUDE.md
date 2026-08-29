---
name: logic-koin-feature-wiring
description: This skill applies when writing a feature's Koin module definitions, binding UseCase/Repository/NetworkSource implementations to their interfaces, choosing between a mocked and real implementation at DI time, or registering a feature's Koin module into the app-wide module list.
---

# Logic Koin Feature Wiring

Apply these standards to a feature's Koin `module { }` definitions and their registration into the app.

## Module Split

- Split a feature's Koin wiring into three private `Module.() -> Unit` lambdas, mirroring its submodules: `<feature>DomainModule` (use cases, exceptions mapper/resolver), `<feature>DataModule` (`NetworkSource`, `Repository`), and `<feature>UiFlowModule` (external navigator implementation, `DependenciesContainer` factory, UI mapper, and anything else the presentation layer needs).
- Compose the three into a single public `val <feature>Module = module { <feature>UiFlowModule(); <feature>DataModule(); <feature>DomainModule() }`. This is the only symbol the rest of the app references for this feature.

## Bindings

- Use `factoryOf(::Impl) bind Interface::class` when the implementation's constructor can be resolved as-is with no extra logic.
- Use `factory<Interface> { Impl(dep = get(), ...) }` when the binding needs explicit dependency resolution — passing a qualifier, transforming a shared dependency (for example configuring a formatter), or branching on `BuildConfig`.
- Register a feature's `*UseCasesImpl` aggregate (a `KoinComponent` with no constructor parameters — see `logic-domain-wiring`) the same way as any other binding: `factoryOf(::<Feature>UseCasesImpl) bind <Feature>UseCases::class`.

## Named Qualifiers

- Define a `const val` string constant in `SCREAMING_SNAKE_CASE`, prefixed with the feature name (for example `SCAN_EXCEPTIONS_RESOLVER`), for a named binding that represents this feature's own instance of an otherwise-shared, non-unique type.
- Use `named<ConcreteClass>()` type-based qualifiers instead of string constants when disambiguating between two concrete implementations of the same interface (for example `named<ScanDetailsExceptionsMapper>()`).

## Environment Branching

- Choose between a mocked and a real implementation inside the factory body, gated on `BuildConfig.IS_MOCKED`, returning `Mocked<Feature>NetworkSource()` or the real `*NetworkSourceImpl(...)`. Never branch on `BuildConfig` inside the `NetworkSource`, `Repository`, or `UseCase` implementation itself.
- `IS_MOCKED` is not something every module gets for free — it is a Gradle `buildConfigField("Boolean", "IS_MOCKED", ...)` you declare explicitly in a module's `android { buildTypes { ... } }` block. Introduce it for a feature only once that feature has a real network-backed layer (a `NetworkSource` calling an actual backend) worth mocking for dev/preview builds. A feature with no backend at all — for example an on-device-only pipeline like `feature-scan`'s camera/CV detector — has nothing to gate this way; a plain default-parameter fallback (`detector: LeafDetector = NoOpLeafDetector`) already covers the same need without introducing `BuildConfig`.

## Payload-Scoped Dependencies

- Provide a dependency that is only known at navigation time (such as an entry payload) through a parameterized Koin factory: `factory { (payload: X) -> ... }`. The caller supplies it via `parametersOf(payload)` when injecting (see `presentation-flow-navigation`).

## Registration

- `appComponent` is a plain `List<Module>` assembled in the app module, one entry per feature (for example `val appComponent = listOf(scanModule /* , otherFeatureModule, ... */)`), passed once to Koin's `startKoin { modules(appComponent) }` from the app's entry point.
- Add the feature's single exported `<feature>Module` to this app-wide `appComponent` list, keeping the list in alphabetical order per the existing `// Keep the alphabetical order` convention.
- Never call `modules(...)` or `startKoin { }` anywhere outside the single root application component; a feature module only ever produces the `module { }` value that gets appended to `appComponent`.

## Review Checklist

- The feature's Koin wiring is split into `UiFlowModule`/`DataModule`/`DomainModule` lambdas composed into one public `<feature>Module`.
- Simple bindings use `factoryOf(...) bind Interface::class`; bindings needing extra logic use `factory<Interface> { ... }`.
- Named qualifiers use a feature-prefixed string constant for "this feature's instance of a shared type," and `named<ConcreteClass>()` for disambiguating implementations.
- Mocked/real selection happens inside the Koin factory via `BuildConfig.IS_MOCKED`, never inside the implementation class — and `IS_MOCKED` was only added for features that actually have a real backend to mock, not by default.
- Payload-dependent dependencies use a parameterized `factory { (x) -> ... }`.
- The feature's module is added to `appComponent` in alphabetical order, and nowhere else calls `modules(...)`.
