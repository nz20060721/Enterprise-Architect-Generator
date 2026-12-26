# Code to Model — verification record

## Development build, 2026-12-26

The following checks cover the source branch after v0.7.0. The historical release record follows.

| Check | Evidence |
| --- | --- |
| Maven and SDK | 90 Maven tests passed with zero skips. The installed Python wheel passed four tests each using the JAR and the Windows native executable. |
| Windows x64 Native Image | GraalVM CE 25.0.1, MSVC 19.44, Windows 11. The no-JVM smoke suite passed Java, Python and TypeScript analysis, Maven and Compose, five source diagram kinds, three database formats, update, rollback, XMI and MCP. |
| Jet 4 EAP | EA 12.0.0.1209 opened the updated Python model and exported a PNG. The [class diagram](../examples/jet-update-ea12.png) shows the renamed class and new catalog field. After rollback the project diff against the backup was empty. |
| Java self-analysis | The JAR analyzed 32 Java files, reporting 706 static calls, 1,247 elements, 1,329 relationships and 170 diagrams. The QEA passed query and check. EA 17.2.0.1721 opened the project and exported the [first class view](../examples/java-self-ea17.png). The separate [Java example](../examples/java-record-ea17.png) shows an enumeration and a record stereotype. Both images retain the trial watermark. |
| Java source example | EA 17 activated all seven diagrams from the sample. The [sequence](../examples/source-sequence-ea17.png), [activity](../examples/source-activity-ea17.png) and [deployment](../examples/source-deployment-ea17.png) views are native exports. The revised branch layout passed the layout check and was exported again. |
| Eclipse UML2 5.0 | The Python QEA was exported to XMI, loaded and saved by Eclipse UML2 using the OMG UML namespace mapping, then imported again. The resulting IR matched the original, including the two classes, two components, members, relationships and layout. |

The new adapters and sync decisions have automated coverage. The new native build was exercised on Windows x64. Linux and macOS results below apply to the release. The XMI round trip requires the structural subset and intact generator metadata. Static resolution is limited to supported syntax and declarations.

## v0.7.0 release record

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
| macOS ARM64 JAR/SDK and Native Image | Verified (runtime); Database-tested (EA files) | [Maven CI](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/runs/51748148184) and [Native CI](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/runs/51748148181) on 5fad352: macos-26 ARM64, no-JVM smoke, native SDK and platform artifact packaging passed |
| Intel Mac and other architectures | Unverified | No matching runtime execution evidence |

No previously supported IR or generated UML diagram kind was removed. Initial local Maven verification: **81 tests, 0 failures, 0 errors, 0 skipped**; a new Unicode transport regression makes the subsequent CI suite **82 tests**. The targeted source regression includes real Jet 4 (`Standard Jet DB`) and SQLite headers, native graph references, Chinese data, stable GUIDs, no-code-execution fixture, source limits, and revision/rollback checks. The full smoke suite exercised capabilities/schema, validate, generate/inspect/export/query/check/diff/update/rollback, structural XMI import/export, MCP stdio and Python/TypeScript analysis. The pure-Python wheel was built with both license notices, installed, tested (4/4) and uninstalled locally. The three independently tested CI Native Images also exercised the smoke suite and SDK; these runs do not establish real EA client compatibility.

## Real client acceptance

| Installed client / format | Result for v0.7.0 |
| --- | --- |
| EA 12.0.0.1209 (32-bit), Jet 4 EAP | **Verified** -- native client open, graph checks, diagram activation, Unicode rename, rectangle edit, save and reopen; optional PNG export skipped |
| EA 17.2.0.1721, SQLite QEA | **Verified** -- native client open, graph checks, diagram activation, Unicode rename, rectangle edit, save and reopen |
| EA 17.2.0.1721, SQLite QEAX | **Verified** -- same independently executed checks in a separate project/process |

Both installed build numbers were read from the executable metadata; 32-bit EA 12 and 64-bit EA 17 COM registrations exist. The generator successfully produced all three Python-source projects using the locally obtained Jet 4 EAPX and SQLite templates and produced a Java self-analysis QEA. The EA 12 bundled Jet 3.5 template was correctly rejected as `V1997 [VERSION_3]`; no format conversion was attempted. Native database query passed for the generated Python models.

Initial sandbox attempts with the public `EA.Repository` COM API (`tools/verify_ea_client.ps1`) failed with `HRESULT 0x80070005 (E_ACCESSDENIED)` before opening any project. On 2026-12-25, a normal Windows user-session run (`verify-ea-clients.cmd`, local evidence run `20261225-195523-420-ae1453ab`) successfully verified QEA and QEAX in separately isolated EA 17.2.0.1721 processes. Each worker recorded nine passed checks: four expected element GUIDs, exact Chinese class name, one attribute, three methods and their parameters, inheritance and dependency endpoints, two class diagrams and one component diagram, two placements and one link per diagram, Unicode rename, persisted rectangle `(68,-70,298,-194)` to `(103,-90,333,-214)`, and an unchanged second occurrence. Each exported four valid PNGs; corresponding QEA/QEAX image hashes match. The QEA PNGs were visually inspected; the displayed trial watermark belongs to the installed EA client. The original aggregate incorrectly reported failure because its PowerShell 5.1 process wrapper did not retrieve the child exit code. Both independent worker JSON results record `Verified`, and the raw results and reconciliation remain local.

An EA 12 retry in normal user session (local run `20261225-200035-199-33d36e81`) timed out after 180 seconds. The subsequent independent retry (`20261225-201611-768-e391a1da`) opened the EAP, validated the graph and activated the first diagram, but stalled at `PutDiagramImageToFile`. Because image export is optional, the final EA 12-only run (`20261225-202302-095-f3349258`, 15.6 seconds) used `verify-ea12-only.cmd` with `-SkipDiagramImages`. It completed all nine core checks against EA LibraryVersion 1209, including native activation of all three diagrams before and after reopening, the exact Unicode rename, saved rectangle `(68,-70,298,-194)` to `(103,-90,333,-214)`, unchanged second occurrence, and intact baseline SHA-256. The aggregate and worker both reported `Verified`; native PNG export is **Unverified** for this EA 12 run. Raw fixture copies, logs and generated images remain local, not in Git.

The [user-session runner](../tools/run_ea_client_acceptance.ps1) and [EA 12-only launcher](../verify-ea12-only.cmd) log COM checkpoints and require the exact pinned, locally generated fixtures in `build/client-acceptance-fixtures` (not distributed in Git or CI). Existing EA windows must be closed normally before running; a timeout stops only the owned PowerShell worker, not an EA process. No existing user projects, installations, licenses, persistent security settings or COM registrations were changed. The [prior v0.6.0 evidence](ea060-compatibility.md) remains historical and scoped to its own tests.

## Benchmark

See [raw three-run measurements](ea070-benchmark.json) and [reproduction script](../tools/benchmark_source.py). The input is the repository's `src/main/java` (27 files, 328,443 bytes), generated to a synthetic QEA template and queried to verify 87 elements, 68 relationships and 3 diagrams. 695 diagnostics mark unmodeled or unresolved syntax references and limitations. Median wall time: analyze 1.101 s, generate 0.908 s, query 0.853 s, capabilities 0.287 s. Each command started a fresh JAR process; peak process-tree RSS is sampled at 20 ms, not an exact profiler peak. JVM, OS, hardware and individual runs are recorded in the JSON. No general speedup or Native Image comparison is inferred. The user-template self-generated QEA remains local because official template content is not redistributable.

## Remaining limits

EA 12 native PNG export, external UML client interoperability and screenshots of the Java self-analysis model remain open. The real-client checks cover only the tested Python-source class/component views, not every language, diagram kind or client build. Native Java source analysis still needs the full JDK/JAR. Static call paths, control-flow/activity and deployment extraction, Maven/build configuration dependency extraction, native enum/record mapping, C#/C++/Go/Rust parsers, and completeness of language/type resolution are not implemented. Source analysis is bounded and syntax-only; source sync is conservative and intentionally blocks ambiguous removals or identity changes. v0.7.0 distributes the verified CI packages via GitHub Releases; Native Images remain experimental, and the wheel is not published to PyPI.


Release packaging uses the Maven and Native Image runs on 5c6cc57: [Maven CI](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/runs/51785116859) and [Native Image CI](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/runs/51785116921), both completed successfully on all three target platforms. SHA-256 verification is required before the release is published.
