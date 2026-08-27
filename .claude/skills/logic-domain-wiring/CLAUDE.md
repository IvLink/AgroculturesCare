---
name: logic-domain-wiring
description: This skill applies when implementing Repository or NetworkSource classes, defining network endpoints and request/response models, writing remote-to-domain mapper extensions, or providing a Koin-based implementation of a *UseCases aggregate.
---

# Logic Domain Wiring

Apply these standards to the networking and dependency-wiring pieces of `:feature:domain`.

## Repository

- Keep `<Feature>Repository` a thin pass-through: each public function calls exactly one `NetworkSource`/`LocalSource` method and returns its result unchanged.
- Do not put branching, retry, caching, or business decisions in a `Repository`; that belongs in a UseCase. If a `Repository` needs such logic, that is a sign the responsibility belongs one layer up.

## NetworkSource

- Declare a `<Feature>NetworkSource` interface with one suspend function per endpoint, each returning a domain model, not a raw response type.
- Implement it in `<Feature>NetworkSourceImpl(networkClient: NetworkClient, ...)`, building each call as `NetworkRequest(endpoint = "v1/...", method = HttpMethod.X)` and passing it to `networkClient.executeRequest<XResponse>(request)`.
- Convert the typed response to a domain model immediately, in the same function, via a `.toDomain()` mapper extension; never let a `*Response` type leave the `NetworkSource`.
- Provide a `Mocked<Feature>NetworkSource` alongside the real implementation for local/preview/test builds, matching the interface exactly.

## Remote Mappers

- Put every `XResponse.toDomain()` extension in the feature's `mapper` package (per `logic-domain-structure`); keep each mapper a pure function with no I/O and no exception handling of its own.
- Name mapper files `RemoteDomainMapper.kt` (response → domain) or `DomainRemoteMapper.kt` (domain → request), not per-type files, unless the feature's mapper set is large enough to need splitting.

## UseCases Aggregate Wiring

- Implement `<Feature>UseCasesImpl : <Feature>UseCases, KoinComponent`, exposing every aggregate property with `by inject<ConcreteUseCase>()`.
- When more than one implementation of the same interface is registered in DI, disambiguate with a `named<ConcreteImpl>()` qualifier on the `inject<Interface>()` call, rather than injecting the concrete type directly.
- Keep all Koin resolution inside the `*UseCasesImpl` wiring class; never resolve a dependency by service locator from inside a UseCase, Repository, or NetworkSource body.

## Review Checklist

- `Repository` functions are one-line delegations with no embedded decisions.
- `NetworkSource` functions return domain models only, built from `NetworkRequest` + `executeRequest<Response>()` + `.toDomain()`.
- A `Mocked` NetworkSource variant exists alongside the real implementation.
- Remote mapper extensions are pure, live in `mapper/`, and follow the `RemoteDomainMapper`/`DomainRemoteMapper` naming.
- `*UseCasesImpl` is the only place that resolves dependencies via Koin, using `named<>()` when disambiguation is required.
