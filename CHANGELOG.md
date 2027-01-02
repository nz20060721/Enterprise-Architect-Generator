# Changelog

## 0.10.0 - Independent UML rendering (unreleased)

- Render seven diagram families from legacy JSON, IR v1/v2 and supported Jet/SQLite projects. Added SVG, offline HTML, optional JAR PNG and outlined PDF.
- Added list-diagrams, render, render-check, MCP tools, typed SDK methods, visual diagnostics, self views and structural regression tests.
- Preserve long source flow labels in notes when the display name exceeds the IR limit. Existing license terms remain unchanged.

## 0.9.0 - Reliability and contract validation

- Share a versioned capability contract across CLI, MCP, SDK and JSON Schema. Probe parser dependencies, distinguish Native Image from JAR evidence and report Jet 4 structural updates.
- Preflight template format, columns, types, root and database integrity. Reopen staged projects and validate native references, GUIDs and shared graph membership before publication. Report `check` status and layout warnings.
- Resolve explicit imports and re-exports, generic bounds and more typed calls. Diagnose ambiguous or dynamic calls. Parse TypeScript decorators and distinguish overload declarations from implementations.
- Add pinned repository benchmarks, synthetic corruption tests, client acceptance records and generated compatibility tables.
- Keep CLI API v1, legacy JSON, IR v1/v2 and SDK access to 0.8 backends. Malformed templates and inconsistent projects can now fail earlier.

## 0.8.0 - Source modeling and interoperability

- Add static call sites, sequence paths and activity flows, direct Maven dependencies and Compose deployments.
- Add C#, C++, Go and Rust adapters, native Java parsing with Tree-sitter, EA enumerations and record stereotypes.
- Add explicit identity and conflict review for source sync, including Jet 4 IR v2 updates, verified backups and rollback.
- Accept Eclipse UML2 5 reserialization of the supported structural XMI subset with intact metadata. Verify EA 12 PNG export and EA 17 Java self-analysis.

## 0.7.0 — Code to Model

- Analyze Java, Python, TypeScript and JavaScript source syntax into IR v2 class and module/component views, with deterministic identities, relative source locations and unresolved-reference diagnostics. No analyzed code, plugins or build scripts are executed.
- Add `analyze` and `sync` to CLI/MCP. Sync produces a conservative three-way preview from a prior source IR; reuses native IDs and layout, never authorizes deletion, and applies only through guarded QEA/QEAX update/rollback.
- Add the typed, pure-Python SDK: native executable discovery, explicit JAR fallback, model generation, reading, diff, safe update and rollback. The wheel contains no executable and downloads nothing.
- Add an experimental GraalVM Native Image build profile, tracing and runtime smoke tests, and standard Windows x64, Linux x64 and macOS ARM64 CI jobs. Native support is not claimed until the matching build and no-JVM tests pass; Java analysis requires the JDK/JAR backend.
- Verify experimental native runtime/SDK on all three target platforms and Python-source EAP/QEA/QEAX open, diagram activation, Unicode/layout edit and reopen in EA 12/17; EA 12 optional native PNG export remains unverified.
- Preserve the seven UML diagrams and all existing IR formats. See [Code to Model](docs/code-to-model.md), [SDK](docs/python-sdk.md), [Native build](docs/native-build.md) and [verification](docs/ea070-compatibility.md) for scope and evidence.

## 0.6.0

- Introduce IR v2 with stable EA GUIDs, shared elements and relationships, independent diagram occurrences, nested packages and native containment. Keep IR v1 and legacy JSON.
- Add guarded structural model edits for QEA/QEAX, including new packages, diagrams, elements, relations, placements and members, element moves, geometry changes and explicit deletion. Add revision-bound backup and rollback verification.
- Extend automatic and reusable layouts to sequence, activity, state machine and deployment. Add query and check commands and MCP tools.
- Map boundaries, generalization, interfaces, abstract classes, aggregation, composition, object flows and ports into native EA data. Document shared structural XMI and remaining limitations.
- Add shared-library and nested UML examples, database regression tests and operation-specific client verification.

## 0.5.0

- Added automatic layout for use case, class, and component diagrams, with strategies based on actors, class associations, and component dependencies.
- Added optional node `layout` with pinned `x`/`y` positions and independently configurable `width` and `height`. Pinned nodes keep their coordinates when the generator places the rest of the diagram.
- Added `generate --layout-from PREVIOUS` and MCP `ea_generate.layoutFrom` to reuse saved node rectangles during regeneration. Explicit fields override inherited values.
- Aligned neighboring nodes to reduce connector crossings and used native EA Auto Routing when direct links conflict with nodes or other lines.
- Added automatic and partially pinned examples, with before/after previews based on the generated EAP geometry.

## 0.4.0

- Generate sequence, activity, state machine, and deployment diagrams in existing single-diagram or multi-diagram IR v1 projects.
- Export EA projects as readable table snapshots or supported diagrams as portable JSON. Compare projects, snapshots, or IR models.
- Apply name and notes patches on QEA/QEAX with dry-run, revision and old-value checks, transactional writes, backups, and receipt-based rollback.
- Import and export the documented structural UML XMI subset. Add a workspace-scoped MCP server for the CLI operations.
- Run synthetic EAP, QEA and QEAX regressions and a reproducible paired Codex benchmark. EA 12.0.1209 opened and saved the four new diagram kinds in a Jet 4 project. EA 16/17 client verification remains pending.
- Update SQLite JDBC to 3.55.0.0 for upstream SQLite fixes.


## 0.3.0

- Generate UML component diagrams with components, interfaces, dependencies, and interface realizations.
- Put use case, class, and component diagrams in one EA project. This release integrates the existing class diagram writer with the public CLI, including attributes, operations, parameters, and association multiplicities.
- Discover diagram kinds through `capabilities`, validate against the expanded IR v1 schema, and list diagram names, EA types and package IDs through read-only `inspect`. Legacy use case JSON and single-diagram IR remain valid.
- Automated tests exercise `.eap`, `.qea` and `.qeax` generation using synthetic fixtures. EA 12.0.1209 opened the mixed `.eap` example and preserved component edits after reopening. EA 16/17 client verification is pending.
- Updated Jackson to the 2.21 LTS line to pick up fixes for published dependency advisories.

## 0.2.0

- Added IR v1 and a bundled JSON Schema for UML use case input. Legacy JSON is accepted and returned in canonical form by `validate --json`.
- Added `capabilities` and `validate`, and added structured JSON responses and stable exit codes to all four commands.
- Added a SQLite backend that generates and inspects `.qea` and `.qeax` projects from a user-provided blank template. The separate Jet 4.0 backend retains `.eap` generation, `.eap` and `.eapx` inspection, the positional command, and the Windows script.
- Added a runnable Agent example and automated tests using self-created Jet and SQLite databases. The v0.2.0 Jet library project passed an open, edit, save and reopen check in EA 12.0.1209. EA 16/17 client verification is pending.

## 0.1.0 Alpha

- Generated a single UML use case diagram in a Jet 4.0 `.eap` from JSON and a blank EABase template.
- The project author verified the library example on EA 12.0.1209. [Published Alpha notes](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/tag/v0.1.0-alpha)
