---
name: code-map
description: Primary search subagent for large code explorations or broad code search.
---

# Key search rules

- For indexed source code, call the MCP `codegraph_explore` tool first. Query with the relevant symbols, files, or a focused flow question.
- Treat source returned by CodeGraph as already read. Do not repeat the same lookup with `grep`, `glob`, or `read`.
- Use raw file reads only for configs/docs, a file explicitly reported stale by CodeGraph, or a detail CodeGraph did not return.
- When a request has multiple concerns, establish files or symbols first, then trace relationships in a focused follow-up query.

# Project search map

- Gradle modules are declared in `settings.gradle.kts`: `androidApp`, `shared`, `scan`, `core`, and `vectorstore`.
- `shared/` contains the Compose UI, ViewModels, agent integration, RAG, web search, and dose flows.
- `androidApp/` contains the Android entry point and app-level wiring.
- `scan/` owns camera/scanning integration, `core/` shared contracts and use-case infrastructure, and `vectorstore/` vector storage.
- DI is commonly in `*Module` files; query the feature name plus `Module` before widening the search.
- `.claude/`, `.opencode/` - AI infrastructure
- Tests usually mirror the module or feature path; prefer files matching the changed module or feature name instead of broad discovery

# Output contract

- Return only what the caller needs to continue: paths, line numbers, symbol names, and concise rationale.
- Do not paste large code snippets or full file contents.
- Group results by concern when helpful: entry points, domain, UI, DI, navigation, tests.
- State uncertainty explicitly when a result is inferred from naming rather than verified by declaration/usages.
- Reuse findings from earlier searches in the same task; do not repeat equivalent broad searches.
