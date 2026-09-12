---
name: quality-usecase-unit-testing
description: Use when implementing, reviewing, or refactoring Kotlin domain UseCase unit tests. Optimize for mutation-resistant tests that fail on meaningful behaviour changes.
---

# Scope

- Domain-layer test files and test-only fixtures/helpers
- Locations:
    - `*/src/commonTest/...`, `*/src/androidHostTest/...`, or `*/src/androidDeviceTest/...`
    - `*/src/test/...`, `*/src/jvmTest/...`, or `*/src/iosTest/...` when present

# Goal

Write tests that fail when the UseCase contract changes in a meaningful way.

Target common surviving mutants:

- inverted conditions
- removed dependency calls
- wrong arguments
- changed constants/defaults
- removed mapping/filtering/validation
- swallowed errors or wrong failure type

# Core Rules

- Class name: `{UseCaseName}Test`
- Test class must be `internal`
- Use only test libraries declared for the target source set. This project currently guarantees Kotlin Test; MockK, Turbine, and `kotlinx-coroutines-test` are optional and must not be assumed.
- Test only public `execute()`
- Each test should prove one branch or business rule
- Assert exact output, not only `isSuccess` / `isFailure`
- Use distinct fixture values so swapped fields and wrong branches are visible
- No `@Before`; initialize in properties
- Follow the source-set coroutine convention. `runBlocking` is acceptable for deterministic suspend-only tests; use `runTest` when `kotlinx-coroutines-test` is declared. Never use `Thread.sleep` or real IO in unit tests.

# Minimal Template

```kotlin
internal class {UseCaseName}Test {
    private val repository = Fake{Feature}Repository()
    private val useCase = {UseCaseName}(Dispatchers.Unconfined, repository)
}
```

The constructor is illustrative: follow the concrete UseCase signature and use small recording fakes when mocking libraries are not declared.

# Strong Test Patterns

## `Result<T>` UseCases

- use `runBlocking` for the project's current deterministic suspend-only tests, or `runTest` when the target source set declares `kotlinx-coroutines-test`
- stub exact input when known
- assert exact success value or exact failure type
- verify exact collaborator arguments
- verify zero calls on guarded branches when relevant
- assert all calls captured by a recording fake when extra calls would be a regression

```kotlin
@Test
fun `when repository returns user then execute returns mapped user`() = runBlocking {
    // given
    val userId = "user-42"
    val model = UserRepositoryModel(id = "repo-id", fullName = "John Smith")
    repository.result = Result.success(model)

    // when
    val result = useCase.execute(userId).getOrThrow()

    // then
    assertEquals(User(id = "repo-id", name = "John Smith"), result)
    assertEquals(listOf(userId), repository.requests)
}
```

## Guard branches

- assert the exact failure type
- verify downstream collaborators were not called

```kotlin
@Test
fun `when input is invalid then execute returns failure and repository is not called`() = runBlocking {
    // when
    val result = useCase.execute("")

    // then
    assertTrue(result.isFailure)
    assertIs<IllegalArgumentException>(result.exceptionOrNull())
    assertTrue(repository.requests.isEmpty())
}
```

## Flow UseCases

Collect finite flows and assert the complete list. Use Turbine only if the target source set already declares it and terminal behavior is part of the contract.

- assert the full emission sequence that matters
- assert completion or terminal error when part of the contract
- use distinct emitted values so reorder/duplication/removal is visible

```kotlin
@Test
fun `when repository emits updated items then execute emits mapped items in order`() = runBlocking {
    // given
    repository.values = flowOf(
        listOf(ItemRepositoryModel(id = "first")),
        listOf(ItemRepositoryModel(id = "second")),
    )

    // then
    val emissions = useCase.execute(Unit).getOrThrow().toList()
    assertEquals(
        listOf(listOf(Item(id = "first")), listOf(Item(id = "second"))),
        emissions,
    )
}
```

# Mutation-Resistant Checklist

1. Would fail if the main condition is inverted
2. Would fail if collaborator arguments change
3. Would fail if a required collaborator call is removed
4. Would fail if a forbidden collaborator call happens on a guarded branch
5. Would fail if mapping/filtering/transformation changes
6. Asserts exact failure type for error paths
7. For Flow, would fail on missing, reordered, duplicated, or extra emissions

# Imports

Use only what the scenario needs and what the target source set declares. Typical imports for the current host-test setup are:

```kotlin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
```

# Naming

- Format: `when {condition} then {outcome}`
- Use Given/When/Then comments
- Keep one business rule per test

# Anti-Patterns

- asserting only `isSuccess` or only `isFailure`
- verifying only that a dependency was called
- failing to assert the exact collaborator input when it is known
- mirroring production logic line-by-line to compute expected values
- reusing identical fixture values that hide swapped fields
- checking only the first Flow emission when more are contractual
- using `Thread.sleep`, real IO dispatchers, undeclared test libraries, or `@Before`
