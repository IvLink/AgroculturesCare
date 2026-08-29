---
name: logic-module-dependencies
description: This skill applies when writing or reviewing a feature's build.gradle.kts for its domain, model, or ui-flow (flow) submodules, deciding whether a project dependency should be api or implementation, or adding a feature's modules to the app module's dependency graph.
---

# Logic Module Dependencies

Apply these standards to the Gradle module graph that connects a feature's `:model`, `:domain`, and `:ui-flow` (ui-flow) submodules to each other and to the app module.

## Convention Plugins

- `convention-kotlin-library`/`convention-compose-library` are Gradle convention plugins (living in an included `build-logic` build) whose only job is to centralize the `compileSdk`/`jvmTarget`/`compose.compiler` block that would otherwise be copy-pasted into every module's `build.gradle.kts`. They pay off once there are enough modules repeating that same block — several features, each split into `:model`/`:domain`/`:ui-flow` — not for a single flat module like today's `feature-scan`.
- Once these convention plugins exist, apply `id("convention-kotlin-library")` to `:model` and `:domain` submodules; apply `id("convention-compose-library")` plus `alias(libs.plugins.compose.compiler)` and `alias(libs.plugins.kotlin.parcelize)` to the `:ui-flow` submodule, and stop configuring `compileSdk`, Kotlin options, or Compose manually per feature module. Until then, a feature module applies the plugin aliases directly, the same way `feature-scan/build.gradle.kts` and `shared/build.gradle.kts` already do.
- Set the `:ui-flow` module's Compose `namespace` to the feature's flow package (for example `link.agroculturescare.<feature>.ui-flow`) via `configure<LibraryExtension> { namespace = "..." }`.

## Dependency Direction

- `:model` depends only on other `:model` modules (`core-model`, shared feature `:model`s) via `api`; it must never declare a dependency on any feature's `:domain` or `:ui-flow` module. This is the innermost layer.
- `:domain` depends on its own `:model` via `api` (its UseCase signatures expose those types to callers), plus any shared domain-level module (`core-domain`, `network:model`) it also exposes via `api`. Use `implementation` for a model it consumes only internally and does not re-expose (for example another feature's `:model` used to build one internal request).
- `:ui-flow` depends on its own `:model` via `api`, plus any other `:model` it surfaces through its `ViewState`/UI models, and uses `implementation` for cross-cutting presentation modules.
- **`:ui-flow` never depends on its own feature's `:domain` module.** It reaches UseCase behavior only through the `*UseCases` interface declared in `:model`; the concrete `*UseCasesImpl` living in `:domain` is wired only inside the app's Koin graph (see `logic-koin-feature-wiring`) and is never referenced by type from `:ui-flow` code.

## Test Dependencies

- Add `implementation(libs.kotlin.test)` to `commonTest` for a submodule that has tests, matching the shared module's current test setup.
- Introduce a dedicated shared test-fixture/`core-testing` module only once several feature submodules need the same test doubles or fakes — don't add one speculatively for a single feature.

## App Module Registration

- When adding a new feature, add `implementation(project(":<feature>:domain"))` and `implementation(project(":<feature>:ui-flow"))` to the app module's dependency block; add `implementation(project(":<feature>:model"))` as well only if app-level wiring code (Koin modules, navigation destinations) needs to reference the feature's model types directly.
- Keep the app module's dependency list grouped and ordered alphabetically by feature path, matching the existing entries around it.

## Review Checklist

- `:model`/`:domain` use `convention-kotlin-library`; `:ui-flow` uses `convention-compose-library` with the compose compiler and parcelize plugins.
- `:model` has no dependency on any `:domain` or `:ui-flow` module.
- `:ui-flow` has no dependency on its own feature's `:domain` module.
- `api` is used only for a dependency whose types the module re-exposes; everything else is `implementation`.
- Test dependencies use `libs.kotlin.test` in `commonTest`, unless a shared test-fixture module already exists for the submodule type.
- The app module gains `:domain` and `:ui-flow` (and `:model` only if needed directly) for every new feature, inserted alphabetically.
