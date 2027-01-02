# Working on EA Generator

- Read the [model format](docs/model-format.md), [Agent CLI contract](docs/agent-cli.md) and [MCP interface](docs/mcp.md) before editing model or service behavior.
- Build and test with JDK 17 and `mvn clean verify`. Tests create SQLite and Jet repositories from [synthetic SQL](src/test/resources/synthetic-ea.sql). Keep official templates and projects containing template content out of Git and CI.
- Preserve legacy JSON and IR v1 while supporting the [IR v2 shared graph](docs/model-intelligence.md). Extend the [JSON Schema](src/main/resources/schema/ea-generator.schema.json) and runtime validation together. Use [Shared library](examples/shared-library.json), [Library](examples/library-project.json) and [Order fulfilment](examples/order-fulfilment.json) as examples.
- Keep project exports read-only. For transactional edits, check stable GUIDs, revision, exact prior rows, backup and rollback. Preserve unknown rows and columns. Require explicit deletion consent and reject ambiguous references. Return an explicit error for unsupported operations.
- Update both README languages and record database coverage and EA client evidence in [compatibility and internals](docs/technical.md).
- For source modeling use the bounded [Source Analyzer](docs/code-to-model.md): syntax-only AST adapters, no source execution, stable symbol IDs, and explicit unresolved diagnostics. Source sync requires prior source IR and emits a dry-run patch only; never infer a deletion or rename.
- Build the [Python SDK](docs/python-sdk.md) wheel and run its installed tests with synthetic fixtures. Native builds must pass [the no-JVM smoke suite](docs/native-build.md) on each platform before packaging; report unavailable toolchains or failed tests rather than marking experimental binaries verified.

- Edit the `x-ea-contract` section of the packaged schema for capability changes. Regenerate with `python tools/compatibility.py` and verify with `--check`. Keep runtime availability and client evidence distinct.
- Run the [repository benchmarks](docs/repository-benchmarks.md) with trusted parser installations outside the scanned tree. Keep external archives, EA templates and generated projects out of commits. Use [client acceptance records](docs/ea090-compatibility.md) for exact tested builds.

Run `python tools/render_examples.py` after packaging. Review geometry and semantic changes before deliberately refreshing examples. Keep RenderPrint unreachable in Native Image. See [independent rendering](docs/rendering.md).
