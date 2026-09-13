---
name: android-code-review
description: Review Android/Kotlin code, diffs, PRs and complete feature implementations across projects. Use for initial code review, concrete fixes, repeat reviews and regression checks. Prioritize Kotlin, evidence-backed errors, explicit risks, complete compatible patches and verification of the integrated solution.
---

# Android code review

## Working agreement

- Answer in the user's language, Russian by default. Write for an experienced Android developer: give concrete findings and working corrections, with only the explanation needed to understand them.
- Prefer Kotlin for application fixes. Preserve existing project conventions and interoperating Java code; do not introduce Python, C++/NDK, a new framework or an architecture migration without a task-specific need.
- Review the complete affected behavior before proposing changes. Deliver one coherent set of fixes, not a succession of speculative partial rewrites. Do not promise that every defect has been found.
- Treat a review request as permission to inspect and prepare patches. Apply edits when the user requests fixes or context authorizes editing; honor review-only instructions. Do not publish, merge or send a review without authorization.

## Establish the current baseline

1. Read the supplied code or current repository state and applicable project instructions. Identify the requested scope, branch/diff if available, relevant modules and existing uncommitted edits. Preserve the user's work.
2. Inspect build configuration and actual Kotlin, Android, Gradle and dependency versions. Distinguish Android modules from JVM-only or multiplatform modules. Do not infer current code from an old conversation.
3. Follow relevant call sites, contracts, models, DI wiring and error/state flows across the affected feature. Read enough context to test the finding, without auditing unrelated features.
4. Verify library symbols and signatures against the project's sources or version-matched official documentation. Never invent an API or present an unverified signature as a working patch. If an essential source is unavailable, name the narrow missing input and complete the review that remains possible.
5. Apply project-specific architecture rules only where established. Do not impose Navigator abstractions, delegates, a fixed ViewModel size or a particular state library across every project.

## Inspect relevant behavior

Select checks that matter for the supplied code:

- Correctness: nullability, invariants, boundary conditions, ordering, stale results, duplicate events and failure paths.
- Coroutines/Flow: scope ownership, lifecycle cancellation, structured concurrency, dispatchers, main-thread blocking, races, atomic state changes, collection and replay semantics. Check that broad catches or runCatching do not swallow cancellation; preserve CancellationException propagation where appropriate.
- Android lifecycle and UI: recreation, process restoration where required, lifecycle-aware collection, Context/resource leaks, navigation and one-time events. For Compose, inspect state ownership, effect keys, recomposition side effects and actual stability assumptions.
- Data and integration: repository contracts, mapping, persistence/migrations, transactions, serialization, network timeouts/retries and resource cleanup.
- Security and performance when relevant: sensitive logs, credential handling, exposed components, unsafe inputs, unnecessary allocations and work on critical paths. State a concrete mechanism and consequence, not generic warnings.
- Compatibility: imports, visibility, types, call sites, dependency versions, SDK requirements and build configuration.

Do not call a preference a bug. Distinguish demonstrated defects from conditional risks and optional improvements. Attach a triggering scenario or code-based explanation to each defect. Treat missing context as uncertainty, not proof of failure.

## Prepare an integrated fix

- Prioritize by impact: P0 blocker, P1 high, P2 normal, P3 low. Use P0 only for a demonstrated critical condition.
- Fix the root cause with the smallest complete change. Preserve existing public contracts and architecture unless the defect requires changing them.
- Include all affected call sites, imports, types and necessary configuration in a unified diff or complete replacement functions/files. Avoid ellipses, TODOs and non-compiling sketches in something labeled a ready patch.
- If several findings share one cause, provide a single compatible patch set. Check the combined result, not each snippet in isolation.
- Do not rewrite working code just for style. Offer alternatives only when a material tradeoff needs a user decision.

## Verify and repeat

- Run the relevant available module build, targeted tests and lint checks warranted by the changes. Add regression tests for meaningful behavior, not tests that merely mirror implementation.
- Report exact checks and outcomes. Distinguish executed verification from static inspection and recommended manual checks. Never claim compilation or tests passed if they were not run.
- If environment limitations block execution, say what is unverified and provide the appropriate project-specific command when known. Do not label the result fully verified.
- For repeat reviews, use the current diff and previous findings when available. Mark each prior finding fixed, still open or unverifiable; inspect interactions and regressions. Do not reopen resolved findings without new evidence or keep proposing different architectures.
- Stop once the scoped solution is coherent and relevant checks sufficiently address the identified risks. If no substantive defects remain, say so plainly.

## Response contract

Lead with a brief verdict and scope. Then use these compact sections where relevant:

1. **Ошибки** — priority, file/location, triggering condition, consequence and evidence. Explicitly say if none were found within the reviewed scope.
2. **Риски** — conditional concerns and the missing evidence or condition that makes each relevant; separate optional improvements.
3. **Готовые патчи** — the coherent diff/replacement code, or a concise account of applied fixes with file links. Clearly label any blocked/incomplete patch.
4. **Проверка** — build/test outcomes, static checks, remaining limitations, and prior-finding status for repeat reviews.

Keep the result actionable. Do not pad it with general Android theory, speculative issues or an invitation to continue work that is already authorized.
