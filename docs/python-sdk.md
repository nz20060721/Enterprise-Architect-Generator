# Enterprise-Architect-Generator Python SDK

The 0.10 SDK is a typed, pure-Python wrapper around the project's machine-readable CLI. No Java APIs, native database substitutes, EA installation or unverified binary downloads are hidden in the package. Native executables are separate platform-specific artifacts; this wheel does not bundle them. Python 3.7+ is supported by the SDK; newer source syntax requires a corresponding CPython parser.

```sh
python -m pip wheel --no-deps -w dist .
python -m pip install dist/ea_generator-0.10.0-py3-none-any.whl
```

Install a verified platform binary separately, or configure your built JAR. The SDK searches absolute PATH entries for `ea-gen`/`ea-generator` (with `.exe` on Windows) or uses the explicitly configured `EA_GENERATOR_NATIVE`. Set `EA_GENERATOR_JAR` to an absolute JAR path for fallback; `EA_GENERATOR_JAVA` or `JAVA_HOME` identifies the JVM. A JAR fallback emits a warning. A configured broken native executable raises an error rather than silently switching to another backend. Capability negotiation checks API, version and runtime kind. No execution of a binary from an analyzed directory is intended; only use trusted executable paths.

```python
from ea_generator import Engine, Project, EngineError

# Explicit JAR fallback, useful until a matching verified native binary is installed.
engine = Engine(jar="/absolute/path/ea-generator.jar")
project = Project.from_source("./src", language="python", engine=engine,
                              project_id="my-application")
print(project.analysis["diagnostics"])
project.validate()
project.save("source-baseline.json")
project.generate(template="blank.eapx", output="system.eap")
print(engine.query("system.eap"))
```

Use `Project.from_json(path_or_mapping, engine=engine)` for IR v1, v2 or legacy JSON. The public `project.model` dictionary is editable; `validate()` verifies the model. `generate(..., layout_from="prior.qea")` reuses saved positions in a new output file. Select matching legal templates for Jet 4 or SQLite; a renamed SQLite file is not an EAP. EA 12/17 client compatibility evidence is separate from database tests.

`Engine.inspect`, `query`, `check`, `export`, `diff`, `update`, `rollback`, and `run` expose the structured CLI. `Engine.update(project, patch)` defaults to dry-run; supplying a new `backup` path explicitly applies a transaction. `Project.sync_preview(source, language, project, review="review.json")` uses the prior IR and an optional review file to preview EAP, QEA or QEAX changes. It returns issues or a patch without applying it. Persist the patch/receipt JSON as needed.

```python
try:
    engine.update("system.qea", "changes.json")  # read-only preview
except EngineError as exc:
    print(exc.code, exc.exit_code, exc.path, str(exc))
```

See [source language requirements and limits](code-to-model.md), [native build](native-build.md), and [actual compatibility](ea070-compatibility.md). For uninstall: `python -m pip uninstall ea-generator`. No PyPI publication is implied by building this wheel.

## Runtime support

`Engine.capabilities()` returns the current CLI result. The 0.9 wrapper accepts 0.8 and 0.9 engines. For the older engine use the original fields. With 0.9, read `support` and `sourceAnalysis.languages` before selecting a backend. `Engine.check(path)` returns pass or warning on success. Catch `EngineError` and inspect `code` and `exit_code` for failures. See the [capability matrix](compatibility.md).

## Rendering

[Runnable examples](rendering.md#python-and-mcp) cover Project.from_source and Project.open. Use Project.from_json for files or mappings. Call list_diagrams(), render_check() or render(output, diagram_id=…). Project.open exports IR v2 and reopens the source for each render. The engine must advertise rendering. Select Engine(jar=absolute_path, prefer_native=False) for PDF and PNG.
