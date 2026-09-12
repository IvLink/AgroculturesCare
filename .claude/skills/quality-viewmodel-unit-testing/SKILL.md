---
name: quality-viewmodel-unit-testing
description: Use when implementing, reviewing, or refactoring Kotlin ViewModel unit tests. Optimize for mutation-resistant tests that fail on real state, event, and navigation regressions.
---

# Scope

- ViewModel test files and test-only fixtures/helpers
- Locations: `*/src/androidHostTest/...`, `*/src/commonTest/...`, `*/src/jvmTest/...`, `*/src/test/...`, or `*/src/iosTest/...`

# Goal

Write tests that fail when user-visible ViewModel behaviour changes.

Target regressions such as:

- wrong UseCase input
- missing or wrong state update
- missing or extra analytics/event call
- wrong navigation destination or arguments
- removed or reordered loading/error/success branch

# Core Rules

- Class name: `{ViewModelName}Test`
- Test class must be `internal`
- Use only test libraries declared for the target source set. This project currently guarantees Kotlin Test; MockK and `kotlinx-coroutines-test` must not be assumed.
- Test only public ViewModel API: init, public actions, exposed state/effects
- Each test should prove one user-visible branch or side effect
- Assert exact state fields, exact events, and exact navigation calls that matter
- Use distinct fixtures so wrong mapping and swapped arguments are visible
- No `@Before`; initialize in properties
- ViewModels using `viewModelScope` require a controlled Main dispatcher. Use an existing project rule when available; if no coroutine-test infrastructure is declared, report that blocker instead of inventing unavailable helpers.
- Construct the ViewModel lazily so stubs are configured before initialization.
- Prefer small recording fakes for UseCases when no mocking library is declared. Do not reference `answerSuccess*`, `answerError*`, or `answerFlowFor*` helpers unless they exist in this repository.
- Use coroutine test utilities when declared. Never use `Thread.sleep` or real IO in unit tests.

# Minimal Template

```kotlin
internal class {ViewModel}Test {
    private val useCase = Fake{Feature}UseCase()

    private val viewModel by lazy {
        {ViewModel}(useCase)
    }
}
```

The constructor is illustrative: follow the concrete ViewModel signature. Add a Main-dispatcher rule only when the target source set provides `kotlinx-coroutines-test`.

# Strong Test Patterns

## Initialization

- stub payload and init-triggered work before first access to `viewModel`
- assert exact initial state values
- verify init events or UseCase calls only when they are part of the contract
- verify forbidden side effects did not happen when relevant

```kotlin
@Test
fun `when view model is initialized then payload data is shown in state`() {
    // given
    payload.title = "Primary card"
    payload.subtitle = "Salary account"

    // then
    assertEquals("Primary card", viewModel.viewState.title)
    assertEquals("Salary account", viewModel.viewState.subtitle)
}
```

## Public actions

- trigger the public action or `onEvent(...)`
- verify exact UseCase input when a UseCase must run
- assert exact resulting state/effect
- verify exact event or navigation call when expected
- verify zero calls when the branch should stop early

```kotlin
@Test
fun `when confirm clicked with valid input then submit use case is executed and success event is sent`() = runTest {
    // given
    val input = "411111"
    submitUseCase.result = Result.success(Unit)

    // when
    viewModel.onInputChanged(input)
    viewModel.onConfirmClicked()
    advanceUntilIdle()

    // then
    assertEquals(listOf(input), submitUseCase.inputs)
    assertEquals(listOf(FeatureEvent.SubmitSuccess), events.recorded)
}
```

## Error and async branches

- assert exact `UiError` subtype and meaningful fields
- verify success-only side effects do not happen on failure
- use `advanceTimeBy(...)` / `advanceUntilIdle()` for time-based logic
- if intermediate states matter to UI, assert them explicitly instead of only the final state

```kotlin
@Test
fun `when use case fails then alert error is shown and navigation is not triggered`() = runTest {
    // given
    submitUseCase.result = Result.failure(BusinessException.Generic())

    // when
    viewModel.onConfirmClicked()
    advanceUntilIdle()

    // then
    assertIs<UiError.Alert>(viewModel.viewState.uiError)
    assertTrue(navigator.destinations.isEmpty())
}
```

# Mutation-Resistant Checklist

1. Would fail if a public action sends wrong input to a UseCase
2. Would fail if an expected state field gets the wrong value
3. Would fail if success and error branches are swapped
4. Would fail if event/navigation calls are missing, duplicated, or use wrong arguments
5. Would fail if a guard clause is removed and a UseCase runs unexpectedly
6. Would fail if init logic reads the wrong payload field or stops reading it
7. Would fail if a required loading/error/success transition disappears

# Imports

ViewModel tests that control `viewModelScope` require `kotlinx-coroutines-test`. After that dependency and a Main-dispatcher rule exist in the target source set, typical imports are:

```kotlin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
```

# Naming

- Format: `when {condition} then {outcome}`
- Keep one scenario per test

# Anti-Patterns

- verifying only that a UseCase was called without asserting observable outcome
- asserting only `uiError != null`
- failing to assert exact captured inputs when values are known
- checking only final state when intermediate states are part of the UI contract
- testing private helpers or other implementation-only details
- referencing test helpers or libraries that are not declared in the repository
- using `Thread.sleep`, real IO, eager ViewModel construction, or unnecessary coroutine machinery
