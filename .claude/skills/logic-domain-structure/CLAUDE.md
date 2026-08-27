---
name: logic-domain-structure
description: Use this skill when deciding what belongs in feature :domain and :model modules, including package layout.
---

# Logic Domain Structure

Apply these rules when creating or refactoring files in business layers.

## Scope and boundaries

- Primary ownership is `:feature:domain` and `:feature:model` modules.
- Keep domain independent of UI, navigation, analytics, and Android framework concerns.
- Include directly required DI or integration changes in the same vertical package; hand affected test work to QA.

## Typical `:feature:domain` layout

```text
feature/
  domain/
    src/
      main/java/.../feature/
        exception/              // feature-specific exceptions + ExceptionsMapper
        mapper/                 // remote <-> domain mapping functions
        local/                  // local data source interface + implementation
        remote/
          model/                // Retrofit request/response classes
          FeatureNetworkSource.kt
          FeatureNetworkSourceImpl.kt
          MockedFeatureNetworkSource.kt
        repository/             // optional: FeatureRepository.kt
        usecase/                // one file per use case
```

## Naming conventions

| Component | Pattern | Example |
|---|---|---|
| Use case | `<Verb><Noun>UseCase` | `GetUserProfileUseCase` |
| Flow use case | `Observe<Noun>UseCase` | `ObserveTransactionsUseCase` |
| Repository | `<Feature>Repository` | `PaymentRepository` |
| Network source | `<Feature>NetworkSource` | `PaymentNetworkSource` |
| Local source | `<Feature>LocalSource` | `PaymentLocalSource` |
| Mocked impl | `Mocked<Feature><Type>` | `MockedPaymentNetworkSource` |
| Mapper file | `RemoteDomainMapper.kt` / `DomainRemoteMapper.kt` | - |
| Exceptions mapper | `<Feature>ExceptionsMapper` | `IbanPaymentExceptionsMapper` |
| Params class | inner `data class Params(...)` | `GetFeeUseCase.Params` |

## Language and type constraints

- Never use `java.util.Date` or `java.util.Calendar`; use `kotlinx.datetime` types.
- Never use `data object` for data types; use plain `object`.
