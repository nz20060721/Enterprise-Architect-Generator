# Code to Model

`analyze SOURCE --language LANGUAGE [--project-id ID] [--exclude GLOB] [--max-files N] [--output MODEL.json] --json` accepts a UTF-8 source file or directory. The JSON result includes `model` (IR v2), `symbols` (stable symbolic IDs, deterministic EA GUIDs, relative paths and source lines), `diagnostics`, `calls`, `files`, `parsedFiles` and `bytes`. `--output` writes only the reusable IR model, to a new file. Preserve the command response separately to retain the complete member-to-source mapping.

## Parsers and semantics

Check the [capability matrix](compatibility.md) and the active language entry before analyzing. Stable refers to the documented syntax subset. `files` includes configuration inputs. `parsedFiles` counts parsed source units. A parser failure aborts the request. The [repository benchmarks](repository-benchmarks.md) distinguish successful parsing from relationship accuracy.

Explicit Python aliases and named TypeScript re-exports can resolve to an internal declaration. Cycles, missing targets and ambiguous imports remain unresolved. Java includes type bounds and simple local argument hints. TypeScript accepts legacy decorator syntax without executing decorators. When a method has an implementation, repeated overload declarations produce `OVERLOAD_DECLARATION` diagnostics. Bare Python and JS/TS function calls do not imply a method on the current class. Dynamic bindings, wildcard imports, namespace merging and reflection require review. Diagnostics are capped at 2,000 entries plus summary notices.

| Adapter | Extracted | Runtime required |
| --- | --- | --- |
| Java | Classes, interfaces, enums, records, fields, methods, inheritance, imports and explicit signatures | JAR with JDK 17+ (javac), or Native Image with Tree-sitter Java |
| Python | Classes, nested classes, bases, annotated fields, constructor assignments and methods | CPython 3.7+ |
| TypeScript / JavaScript | Named classes, fields, methods, imports, inheritance, TypeScript interfaces and enums | Node.js 18+ and trusted Babel |
| C# | Classes, structs, interfaces, records, enums, methods and properties | Tree-sitter C# |
| C++ | Named classes, structs, enums, fields, methods and base classes | Tree-sitter C++ |
| Go | Structs, interfaces and receiver methods | Tree-sitter Go |
| Rust | Structs, traits, enums, impl methods and explicit trait implementations | Tree-sitter Rust |

Install the optional parsers in a trusted environment outside the analyzed tree. The pinned wheels target CPython 3.12. Set `EA_GENERATOR_PYTHON` to its absolute Python executable. For JS/TS, set `EA_GENERATOR_NODE` and `EA_GENERATOR_BABEL` to absolute paths to Node and Babel's entry file.

```sh
python -m pip install --only-binary=:all: -r tools/source-parsers.txt
npm install --prefix /trusted/ea-parser --ignore-scripts @babel/parser@7.29.11
java -jar target/ea-generator.jar capabilities --json
```

The CLI accepts `java`, `python`, `typescript`, `javascript`, `csharp`, `cpp`, `go` and `rust`. The native Java adapter parses syntax using the trusted Python grammar without a JVM. Check `sourceAnalysis.languages` for runtime availability. Different grammars may extract different members. Keep the same adapter for a sync baseline.

### Source diagrams

Class views share classifiers across packages. Components represent source modules. Enums use EA Enumeration with public literals. Records use Class with the `record` stereotype and explicit fields. XMI uses UML Enumeration and DataType. The source graph contains declared imports, signatures, inheritance and resolved call dependencies. `calls` records caller and callee signatures, relative path and line. The analyzer uses declared receiver types, simple local bindings and argument counts. For Java overloads it also checks literal and constructor argument types. Dynamic dispatch, reflection, indirect aliases and ambiguous overloads can leave unresolved calls.

Sequences follow statically resolved calls in evaluation order up to a branch, return, unsupported construct, recursion, eight stack levels or 40 messages. Activity views show actions, decisions, merges, loops and returns for supported bodies. Unsupported bodies and bodies over 120 events receive diagnostics. Free functions, full compiler type inference and runtime behavior are outside the classifier model.

Directory scans also read literal Maven coordinates and direct dependencies from `pom.xml`. Compose files (`compose.yaml`, `compose.yml` and their `docker-` variants) produce deployment views with services, image or build artifacts and declared `depends_on` links. These links describe declared dependencies. The parser does not resolve transitive dependencies, interpolate variables or execute builds. Compose uses PyYAML in the trusted environment. Files count toward the same scan limits.

The scope is limited to 1,000 matching files (lower via `--max-files`), 512 KiB/file, 8 MiB total source bytes, 25,000 visited entries, depth 64, 500 classifiers, 10,000 members and parameters, 4,000 graph relationships, and a 90-second external parser deadline. Hidden dependency/build directories such as `.git`, `node_modules`, `target`, `.venv` and `build` are excluded; repeat `--exclude` with filesystem glob patterns to customize. Source symlinks are not followed; MCP confines input/output paths to its workspace. Repo `.gitignore` rules are not executed or automatically interpreted.

## Examples

```sh
java -jar target/ea-generator.jar analyze examples/source/java --language java --project-id example-java --output java-model.json
java -jar target/ea-generator.jar analyze examples/source/python --language python --project-id example-python --output python-model.json
java -jar target/ea-generator.jar analyze examples/source/typescript --language typescript --project-id example-ts --output ts-model.json
java -jar target/ea-generator.jar generate python-model.json --template blank.eapx --output python.eap
java -jar target/ea-generator.jar inspect python.eap --json
```

Use the same explicit `--project-id` when reanalyzing a moved checkout. Classifier IDs derive from qualified source symbols, members from name/signature, and model GUIDs from the existing IR v2 namespace algorithm. Moving/renaming a symbol or changing an overload signature can change its ID. The previous model is the explicit provenance baseline, not a heuristic name match. Notes preserve classifier source path/line and kind; the analysis envelope contains member-level locations.

The [Java example](../examples/source/behavior/Sample.java) includes a record, enumeration, two-step call path and conditional branch. Use `analyze examples/source/behavior --language java --output behavior.json --json` to include its Maven and Compose declarations.

### Three-way source sync

Keep the previous source-generated IR (`baseline.json`) with the project. With EA closed, use:

```sh
java -jar target/ea-generator.jar sync ./src --language java --baseline baseline.json --project system.qea --dry-run --json > preview.json
java -jar target/ea-generator.jar update system.qea preview.json --dry-run --json
java -jar target/ea-generator.jar update system.qea preview.json --backup before.qea --json > receipt.json
java -jar target/ea-generator.jar rollback system.qea receipt.json --backup before-rollback.qea --json
```

The source sync command **never writes the project**. It merges source changes against the current EA graph, retaining manual rows, fields and existing rectangles, and returns the actual guarded preview plus a standard `patchVersion: 2` patch. A no-op returns `changed: false` without a patch. The existing transactional updater revalidates the revision/rows and creates a backup before applying. Retain the new `result.analysis.model` as the next baseline only after the patch succeeds. Archived source IR is not a substitute for the native backup/receipt.

### Review identity changes and conflicts

Use `--review review.json` for EAP, QEA or QEAX. Start with the current `baseRevision` from `query`. An incomplete review returns `reviewRequired` and `issues` with the baseline, project and source values. No patch is returned until decisions are complete.

```json
{
  "baseRevision": "CURRENT_REVISION",
  "renames": {"OLD_GUID": "NEW_GUID"},
  "decisions": {"/elements/OLD_GUID/name": "source", "/elements/REMOVED_GUID": "project"}
}
```

Use exact GUIDs from the model and `analysis.symbols`, and exact paths from `issues`. Map old to new identities only for confirmed renames or moves of compatible kinds. Run the preview again after entering mappings. Choose `source` to accept the source value or an explicit removal, or `project` to preserve the current value. Review dependent members, links and placements individually. The updater still checks references and requires a separate application with a new backup. For subsequent syncs save `nextBaseline` after applying and carry the same `renames` with a fresh revision and empty decisions. Do not reuse stale decisions.

Jet 4 uses a locked staging copy, verifies the new snapshot and the backup, then replaces the closed project atomically. SQLite uses a write transaction. The legacy field patch remains SQLite-only.

### Self-analysis

```sh
java -jar target/ea-generator.jar analyze src/main/java --language java --project-id ea-generator-self --output self.json --json
java -jar target/ea-generator.jar generate self.json --template blank.qea --output self.qea
```

See [verification](ea070-compatibility.md) for measured scope and client status. Generated projects containing proprietary template content must stay out of Git.
