# Code to Model v0.7.0 — verification record

Date: 2026-12-25. This record distinguishes the new source workflow from the existing v0.6.0 client evidence. **Verified** means the specified actual client/runtime was exercised; **Database-tested** means automated/native-format database checks only; **Unverified** means the corresponding run has not passed. Do not treat historical v0.6.0 client screenshots as verification of new source-generated models.

## Source and runtime matrix

| Operation / environment | Status | Evidence and limits |
| --- | --- | --- |
| Java → IR v2 → EAP/QEA on Windows x64, JDK 17.0.6 | Database-tested | javac syntax tree, class and module/package views; Java 17 grammar; native Java parser unsupported |
| Python → IR v2 → EAP/QEA/QEAX on Windows x64 | Database-tested | CPython 3.12 AST, Chinese classifier, stable IDs, headers and native query/check |
| TypeScript → IR v2 → EAP/QEA/QEAX on Windows x64 | Database-tested | Node 24.22.3, Babel 7.29.11; interfaces, member declarations, realization, imported module dependency |
| JavaScript → IR v2 → QEA on Windows x64 | Database-tested | Same Babel adapter, ES class inheritance and import dependency |
| QEA source sync and rollback | Database-tested | Revision-bound preview, existing rectangle preservation, native apply and restoration; removals/renames fail closed |
| Python SDK JAR backend on Windows x64 | Verified | Wheel built offline, installed into isolated CPython 3.12 venv, four integration tests including all three formats, uninstalled; JAR warning verified |
| Native Image, Windows x64 | Verified (runtime); Database-tested (EA files) | [CI on 16d6d7a](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/runs/51747179583): GraalVM 25.0.1, no JVM discoverable on PATH, CLI/database/MCP smoke, native-backed SDK and packaging passed |
| Native Image, Linux x64 | Verified (runtime); Database-tested (EA files) | [Same CI run](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/runs/51747179583): Ubuntu 24.04, same coverage and checksum-bearing package |
| Windows x64 and Linux x64 JAR/SDK | Verified (runtime); Database-tested (EA files) | [Maven and installed wheel CI](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/runs/51747179590), 82 Maven tests and four SDK tests per platform |
| macOS ARM64 JVM/native; Intel Mac and other architectures | Unverified | macOS standard runner queue; no native smoke pass claimed until it runs |

No previously supported IR or generated UML diagram kind was removed. Initial local Maven verification: **81 tests, 0 failures, 0 errors, 0 skipped**; a new Unicode transport regression makes the subsequent CI suite **82 tests**. The targeted source regression includes real Jet 4 (`Standard Jet DB`) and SQLite headers, native graph references, Chinese data, stable GUIDs, no-code-execution fixture, source limits, and revision/rollback checks. The full smoke suite exercised capabilities/schema, validate, generate/inspect/export/query/check/diff/update/rollback, structural XMI import/export, MCP stdio and Python/TypeScript analysis. The pure-Python wheel was built with both license notices, installed, tested (4/4) and uninstalled locally. The two independently tested CI Native Images also exercised the smoke suite and SDK; these runs do not establish real EA client compatibility.

## Real client acceptance

| Installed client / format | Result for v0.7.0 |
| --- | --- |
| EA 12.0.1209, Jet 4 EAP | Database-tested; client open/edit/save/reopen **Unverified** |
| EA 17.2.0.1721, SQLite QEA | Database-tested; client open/edit/save/reopen **Unverified** |
| EA 17.2.0.1721, SQLite QEAX | Database-tested; client open/edit/save/reopen **Unverified** |

Both installed build numbers were read from the executable metadata; 32-bit EA 12 and 64-bit EA 17 COM registrations exist. The generator successfully produced all three Python-source projects using the locally obtained Jet 4 EAPX and SQLite templates and produced a Java self-analysis QEA. The EA 12 bundled Jet 3.5 template was correctly rejected as `V1997 [VERSION_3]`; no format conversion was attempted. Native database query passed for the generated Python models.

Real-client acceptance was attempted for each format with the public `EA.Repository` COM API (`tools/verify_ea_client.ps1`), using only disposable generated projects, separate 32/64-bit PowerShell processes, and an isolated expected EA process check before any edit. All three activation calls failed with `HRESULT 0x80070005 (E_ACCESSDENIED)` before opening any project. No user projects, installations, licenses, security settings, or COM registrations were changed. No new EA screenshot or client success is claimed. The [prior v0.6.0 evidence](ea060-compatibility.md) remains historical and scoped to its own tests.

## Benchmark

See [raw three-run measurements](ea070-benchmark.json) and [reproduction script](../tools/benchmark_source.py). The input is the repository's `src/main/java` (27 files, 328,443 bytes), generated to a synthetic QEA template and queried to verify 87 elements, 68 relationships and 3 diagrams. 695 diagnostics mark unmodeled or unresolved syntax references and limitations. Median wall time: analyze 1.101 s, generate 0.908 s, query 0.853 s, capabilities 0.287 s. Each command started a fresh JAR process; peak process-tree RSS is sampled at 20 ms, not an exact profiler peak. JVM, OS, hardware and individual runs are recorded in the JSON. No general speedup or Native Image comparison is inferred. The user-template self-generated QEA remains local because official template content is not redistributable.

## Remaining limits

macOS target execution, new EA client acceptance, external UML client interoperability and screenshots of source-generated models remain open. Native Java source analysis still needs the full JDK/JAR. Static call paths, control-flow/activity and deployment extraction, Maven/build configuration dependency extraction, native enum/record mapping, C#/C++/Go/Rust parsers, and completeness of language/type resolution are not implemented. Source analysis is bounded and syntax-only; source sync is conservative and intentionally blocks ambiguous removals or identity changes. The version is a development branch, not an official Release or PyPI publication.
