# MCP server

Start the server with the shaded Java 17 JAR. It uses UTF-8 JSON-RPC over standard input and output. The workspace bounds all tool paths. Put the files to work with in that directory, then grant access through your MCP client.

```toml
[mcp_servers.ea_generator]
command = "java"
args = ["-jar", "/path/to/ea-generator.jar", "mcp", "--workspace", "/path/to/ea-workspace"]
```

Use absolute paths for the JAR and workspace in the client configuration. Tool arguments can use workspace-relative paths. Prepare a dedicated workspace with the projects, inputs, and templates intended for the agent.

| Tools | Arguments |
| --- | --- |
| `ea_capabilities` | Empty object |
| `ea_validate` | `model` |
| `ea_analyze` | `source`, `language`, optional `projectId`, optional `output` (new IR JSON file) |
| `ea_sync` | `source`, `language`, `baseline` (previous source IR), `project` (EAP/QEA/QEAX), optional `review` (JSON path); preview only |
| `ea_generate` | `model`, `template`, `output`, and optional `layoutFrom` to read previously saved node positions and sizes |
| `ea_inspect`, `ea_export`, `ea_query`, `ea_check` | `project` |
| `ea_diff` | `before`, `after` |
| `ea_update` | `project`, `patch`; optional `backup` switches preview to apply |
| `ea_rollback` | `project`, `receipt`, `backup` |
| `ea_xmi_import` | `xmi` |
| `ea_xmi_export` | `model`, `output` |

Responses contain the JSON CLI envelope in a text content item. Paths that leave the workspace through traversal or symlinks are rejected. Use update tools with the same backup and revision rules as the [CLI](agent-cli.md#transactional-update).

`ea_query` reads the IR v2 graph and revision; `ea_check` reports portable graph and approximate layout quality. The existing diff, update and rollback tools accept v2 structural patches. [Model Intelligence](model-intelligence.md)

The source tools never execute project code, build scripts, imports or plugins. Source paths must remain inside the workspace; analyzer recursion rejects symlinks and enforces limits. `ea_sync` requires a prior source IR and emits a revision-bound preview, not a write. Save its `result.patch` and use `ea_update` with a new backup only after review. Configure trusted parser runtimes in the MCP process environment, as documented in [Code to Model](code-to-model.md).

## Capability negotiation

Call `ea_capabilities` after initialization. Parse the JSON envelope in `content[0].text` and inspect `result.support` and `result.sourceAnalysis.languages` on this server. The language enum describes accepted input values. Runtime probes decide availability. Missing parsers return `isError: true` with `UNSUPPORTED_FEATURE`. Use `ea_check` to distinguish pass and layout warnings. See the [matrix](compatibility.md) and [CLI contract](agent-cli.md).

## Read-only diagrams

Use `ea_list_diagrams` with `{"input":"project.qea"}`, `ea_render_check` with the same input, or `ea_render` with `{"input":"project.qea","output":"views.html","theme":"modern"}`. Optional string selectors are diagram and diagramId. Other options include layout, routing, theme and format. Paths are workspace bounded. Responses include structuredContent and text, with paths and counts instead of inline files. Use the [manifest](rendering.md) for large results.
