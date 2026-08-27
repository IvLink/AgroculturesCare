---
name: logic-usecases
description: Use this skill when implementing or refactoring domain UseCases, including parameter modeling, use-case composition, and execution contract rules.
---

# Logic UseCases

Apply these rules to UseCase implementation in `:feature:domain`.

## UseCase contract

- Declare UseCases in packages containing `.domain`, and keep each implementation at 300 lines or fewer.
- Implement business rules in UseCases; keep them as primary domain decision points.
- Every UseCase must extend either:
  - `BaseUseCase<Param, Return>` for suspend one-shot operations returning `Result<Return>`.
  - `BaseFlowUseCase<Param, Return>` for stream operations returning `Flow<Return>`.
- For `BaseUseCase`, implement `executeActual` only.
- For `BaseFlowUseCase`, keep flow creation in the use case and rely on mapped exception behavior.

## Composition and dependencies

- Use cases may call other use cases only through `UseCase<Params, Return>` interfaces.
- Never instantiate another use case directly inside a use case.
- Never inject a `UseCases` aggregate into a `UseCase`.
- Keep dependencies explicit as `private val` constructor properties. Allowed dependency types end with `Repository`, `UseCase`, `FlowUseCase`, `Source`, `Provider`, `Mapper`, `Events`, `Factory`, or `Id`, or are `CoroutineContext`, `ExceptionsResolver`, `Json`, or `CommonSecurity`.
- Do not name an injected use-case property with a `UseCase` or `UseCases` suffix; name it by its responsibility instead.

## UseCases Aggregates

- An interface named `*UseCases` exposes only `val` properties of type `UseCase<...>`, `FlowUseCase<...>`, a type ending in `UseCase`, or another `*UseCases` contract.
- Do not name `*UseCases` properties with a `UseCase` or `UseCases` suffix.

## Input/output modeling

- Use cases must operate on models from `:feature:model`, `:other:model`, `core`, or primitives.
- For multiple/complex inputs, use a dedicated params model.
- Prefer `data class {Responsibility}Params(...)` in the model package when params are reused across files.

## Behavioral boundaries

- Keep business validation, decision branching, and orchestration in use cases.
- Do not place I/O protocol details, serialization, or transport concerns in use cases.
- Do not place UI/presentation concerns in use cases.
