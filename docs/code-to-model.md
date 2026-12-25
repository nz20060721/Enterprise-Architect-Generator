# Code to Model — v0.7.0

`analyze SOURCE --language LANGUAGE [--project-id ID] [--exclude GLOB] [--max-files N] [--output MODEL.json] --json` accepts a UTF-8 source file or directory. The JSON result includes `model` (IR v2), `symbols` (stable symbolic IDs, deterministic EA GUIDs, relative paths and source lines), `diagnostics`, `files` and `bytes`. `--output` writes only the reusable IR model, to a new file. Preserve the command response separately to retain the complete member-to-source mapping.

## Parsers and semantics

| Adapter | Extracted | Runtime required |
| --- | --- | --- |
| Java | Named top-level and member classes, interfaces, enums and records, declared members, signatures, extends/implements, explicit imports and named signature types | JAR + full JDK 17+; javac parse only, Java 17 syntax |
| Python | Named classes, nested classes, bases, annotated class fields, direct constructor assignments, methods and annotations | CPython 3.7+ (use a recent interpreter for newer syntax) |
| TypeScript | Named classes, interfaces, enums, declared fields, constructor parameter properties, methods, extends/implements, named imports and explicit signature types | Node.js 18+ and trusted `@babel/parser` |
| JavaScript | Named class declarations, class fields, methods, ES module imports and extends | Same Babel runtime |

Configure `EA_GENERATOR_PYTHON` and `EA_GENERATOR_NODE` as absolute interpreter paths (otherwise absolute PATH entries are searched). Install Babel outside the repository being analyzed, e.g. `npm install --prefix /trusted/ea-parser --ignore-scripts @babel/parser@7.29.11` and set `EA_GENERATOR_BABEL` to `/trusted/ea-parser/node_modules/@babel/parser/lib/index.js`. On Windows use the corresponding absolute Windows paths. Do not configure a parser from an untrusted repository. Native execution still needs these external language parsers, not a JVM. Java analysis needs the JDK/JAR backend; it is not advertised as native-image capable.

The common graph contains component definitions for source modules/packages and shared class/interface definitions with references in multiple class diagrams. Views group each module's classifiers into chunks and include bounded direct neighbors. Enums/records map to native `Class` with source kind in notes, not native Enumeration stereotypes. Python ABC classes map to abstract classes, explicit `typing.Protocol` declarations to interfaces. No visibility inference is provided (existing writer defaults apply). Source imports and declared type references produce dependencies only when a matching internal target can be identified. Unmapped references and imports are emitted as diagnostics, not invented external placeholders.

This is **syntax analysis, not a complete compiler/typechecker**: no transitive build dependency resolution, runtime injection, annotation processing, implicit wildcard imports, dynamic imports, inferred types, alias re-exports, conditional definitions, function-level call graph, control flow, deployment extraction or source-generated sequence/activity diagrams. Existing authored seven-diagram support is unchanged. Source signatures identify overloads; duplicate/ambiguous symbols fail closed. No code, repo-local executable, project build script, plugin, comment or string is executed or treated as an instruction.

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

### Three-way source sync

Keep the previous source-generated IR (`baseline.json`) with the project. With EA closed, use:

```sh
java -jar target/ea-generator.jar sync ./src --language java --baseline baseline.json --project system.qea --dry-run --json > preview.json
java -jar target/ea-generator.jar update system.qea preview.json --dry-run --json
java -jar target/ea-generator.jar update system.qea preview.json --backup before.qea --json > receipt.json
java -jar target/ea-generator.jar rollback system.qea receipt.json --backup before-rollback.qea --json
```

The source sync command **never writes the project**. It merges source changes against the current EA graph, retaining manual rows, fields and existing rectangles, and returns the actual guarded preview plus a standard `patchVersion: 2` patch. A no-op returns `changed: false` without a patch. The existing transactional updater revalidates the revision/rows and creates a backup before applying. Retain the new `result.analysis.model` as the next baseline only after the patch succeeds. Archived source IR is not a substitute for the native backup/receipt.

A missing previous identity, rename/move/delete, removal of source-derived relationships or placements, two-sided conflicting edits, or identity collision fails closed. Review these manually through the existing explicit structural edit workflow. No `allowDelete` switch is provided by source sync. Jet EAP supports reanalysis, diff and a new output with `--layout-from`, not in-place sync. Large source projects may require selecting a subset for legible diagrams.

### Self-analysis

```sh
java -jar target/ea-generator.jar analyze src/main/java --language java --project-id ea-generator-self --output self.json --json
java -jar target/ea-generator.jar generate self.json --template blank.qea --output self.qea
```

See [verification](ea070-compatibility.md) for measured scope and client status. Generated projects containing proprietary template content must stay out of Git.
