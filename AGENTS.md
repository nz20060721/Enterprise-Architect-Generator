# Working on EA Generator

- Read the [model format](docs/model-format.md), [Agent CLI contract](docs/agent-cli.md) and [MCP interface](docs/mcp.md) before editing model or service behavior.
- Build and test with JDK 17 and `mvn clean verify`. Tests create SQLite and Jet repositories from [synthetic SQL](src/test/resources/synthetic-ea.sql). Keep official templates and projects containing template content out of Git and CI.
- Preserve legacy JSON and IR v1 while supporting the [IR v2 shared graph](docs/model-intelligence.md). Extend the [JSON Schema](src/main/resources/schema/ea-generator.schema.json) and runtime validation together. Use [Shared library](examples/shared-library.json), [Library](examples/library-project.json) and [Order fulfilment](examples/order-fulfilment.json) as examples.
- Keep project exports read-only. For transactional edits, check stable GUIDs, revision, exact prior rows, backup and rollback. Preserve unknown rows and columns. Require explicit deletion consent and reject ambiguous references. Return an explicit error for unsupported operations.
- Update both README languages and record database coverage and EA client evidence in [compatibility and internals](docs/technical.md).
