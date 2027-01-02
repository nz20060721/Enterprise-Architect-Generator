# Agent CLI / Agent 调用

[English README](../README.md) · [简体中文 README](../README.zh-CN.md)

## Workflow / 调用顺序

Start with the commands in the [Quick start](../README.md#quick-start) or run the [standard-library Python example](../examples/agent-workflow.py).

可先执行[快速开始](../README.zh-CN.md#快速开始)中的命令，或直接运行[仅依赖标准库的 Python 示例](../examples/agent-workflow.py)。

1. Use `capabilities --json` to discover commands, diagram kinds, multi-diagram support, formats and exit codes. / 查询命令、图类型、多图工程支持、输出格式和退出码。
2. Use `capabilities --schema --json` to obtain JSON Schema in `result.schema`. Without `--json`, this command prints the schema itself. / 获取 JSON Schema，省略 `--json` 时直接输出 Schema。
3. Build a model using the [multi-diagram IR](../examples/library-project.json) or the [single component IR](../examples/component-ir.json), then run `validate ... --json`. Its `result.model` is canonical IR, including when the input uses the v0.1 structure. / 校验模型，读取 `result.model` 获取统一 IR。
4. Use a closed, blank project that you obtained locally as the template. Call `generate` and pass the returned `result.output` to `inspect`. / 使用自行取得且已关闭的空白模板，从生成结果中取输出路径并检查。

The CLI commands take arguments and file paths. The MCP server reads JSON-RPC on stdin. Missing required arguments produce `USAGE`. Capture stdout, stderr, and the exit code separately so the caller can report a JVM launch failure or another process failure that produces no JSON envelope.

For clients that launch Java on Windows with a legacy ANSI code page, `capabilities` advertises `argumentTransport: "base64-json-utf8"`. Pass `--args-base64 BASE64` as the only launcher arguments, where BASE64 encodes the UTF-8 JSON array of ordinary CLI arguments (including `--json`). This preserves non-ASCII paths without relying on the Java launcher's code-page conversion. The original CLI form remains supported. MCP can use the same envelope for `mcp --workspace DIRECTORY` without consuming its JSON-RPC stdin. The SDK negotiates this transport automatically.

CLI 命令通过参数接收文件路径。MCP 服务通过标准输入接收 JSON-RPC。缺少必填参数会返回 `USAGE`。请分别捕获标准输出、标准错误和退出码，以区分 CLI 响应与 JVM 启动失败等没有 JSON 响应的进程故障。

Use matching template storage. SQLite accepts a blank `.qea` or `.qeax` template and produces either extension. Jet accepts a blank Jet 4.0 `.eap` or `.eapx` template and produces `.eap`. The suffix of the output selects the backend. When present, `--format` must match that suffix.

SQLite 支持空白 `.qea`、`.qeax` 模板和两种输出扩展名。Jet 使用空白 Jet 4.0 `.eap`、`.eapx` 模板，输出 `.eap`。命令按输出扩展名选择后端，若使用 `--format`，两者必须一致。

Use `generate MODEL --template BASE --output NEW --layout-from PREVIOUS` to reuse saved node positions and sizes for matching diagrams of all seven kinds. Close the previous project after saving it in EA. The option reads that file and writes a new project using the blank template. Inspect the `layout` object from `capabilities --json` to discover the supported kinds. [Layout rules](model-format.md#diagram-layout)

用 `generate MODEL --template BASE --output NEW --layout-from PREVIOUS` 沿用旧工程中匹配的七类图的节点位置和尺寸。先在 EA 中保存并关闭旧工程，命令会读取该文件，再用空白模板生成新工程。通过 `capabilities --json` 的 `layout` 字段可以查询支持的图类型。

A blank template has empty element, diagram and relationship tables. SQLite accepts zero model packages or one root package. Jet requires one root package. / 空白模板的元素、图和关系表应为空。SQLite 允许没有模型包或只有一个根包，Jet 要求有一个根包。

## Input shapes / 输入结构

IR v2 introduces a global graph and diagram occurrences. See [Model Intelligence](model-intelligence.md) for the new input shape, validation rules and migration. Use `query PROJECT --json` to retrieve the graph and revision and `check PROJECT --json` to validate the supported graph and report layout quality. / IR v2 提供全局模型和图元引用，详情见[智能模型](model-intelligence.md)。使用 `query` 读取共享模型及修订，使用 `check` 检查模型与布局。

A single diagram has `irVersion: 1` and one of the supported [diagram kinds](model-format.md). Supply `model`, `packageName`, `diagram`, `elements`, and `relationships`. For a multi-diagram project, use `kind: "project"`, `model`, and a `diagrams` array. Each entry has its own `kind`, `packageName`, `diagram`, `elements`, and `relationships`. Equal package names group diagrams under one package. Diagram names must be unique within a package. Element IDs and relationship endpoints are local to each diagram.

单图模型使用 `irVersion: 1` 和受支持的[图类型](model-format.md)，并提供 `model`、`packageName`、`diagram`、`elements` 和 `relationships`。多图工程使用 `kind: "project"`、`model` 和 `diagrams`。每张图各自声明图类型、包名、图名、元素和关系。相同包名的图放入同一个包，同包内图名唯一。元素 ID 与关系端点只在所属图中解析。

- **Use case / 用例图** · `actor`, `useCase` · `association`, `include`, `extend`
- **Class / 类图** · `class` · `association` with optional `name`, `sourceMultiplicity`, `targetMultiplicity`. Classes can carry `attributes`, `operations`, and operation `parameters`. / 关联可选名称与两端多重度，类支持属性、操作和操作参数。
- **Component / 组件图** · `component`, `interface` · `dependency` between two diagram elements, `realization` from component to interface. / 依赖连接图内两个元素，实现关系从组件指向接口。

```sh
java -jar target/ea-generator.jar validate examples/component-ir.json --json
java -jar target/ea-generator.jar generate examples/component-ir.json --template blank.qea --output components.qea --json
java -jar target/ea-generator.jar inspect components.qea --json
```

## Response / 响应

With `--json`, a successful command or a handled CLI failure writes one UTF-8 JSON object to stdout. Use the top-level `apiVersion` to identify the response contract, then check `ok` and the process exit code. Branch on `error.code` when `ok` is false. `error.path`, when present, is a JSON Pointer into the input. An empty pointer means the root. Message wording can change.

使用 `--json` 时，命令成功或发生 CLI 已处理的错误，都会在标准输出返回一个 UTF-8 JSON 对象。通过顶层 `apiVersion` 识别响应契约，再按退出码和 `ok` 判断结果。`ok` 为 `false` 时可按 `error.code` 分支处理。`error.path` 如存在，是指向输入字段的 JSON Pointer，空字符串表示根。消息内容可能调整。

Successful SQLite generation on Windows, exit `0`. / 在 Windows 上成功生成 SQLite 工程，退出码为 `0`。

```json
{"apiVersion":1,"ok":true,"command":"generate","result":{"format":"qea","backend":"sqlite","output":"C:\\work\\library.qea"}}
```

To reproduce the validation failure, copy the IR example to `invalid.json`, change the first relationship’s `from` to `"missing"`, and run `java -jar target/ea-generator.jar validate invalid.json --json`. The exit code is `3`.

将 IR 示例复制为 `invalid.json`，把第一条关系的 `from` 改成 `"missing"`，再运行 `java -jar target/ea-generator.jar validate invalid.json --json`，即可复现退出码 `3` 的校验失败。

```json
{"apiVersion":1,"ok":false,"command":"validate","error":{"code":"INVALID_MODEL","message":"Source ID must identify an element in this diagram.","path":"/relationships/0/from"}}
```

Omitting `--template` in `java -jar target/ea-generator.jar generate examples/use-case-ir.json --output library.qea --json` returns exit `2`. This argument error has no `error.path`.

运行 `java -jar target/ea-generator.jar generate examples/use-case-ir.json --output library.qea --json` 时缺少 `--template`，命令以 `2` 退出。这类参数错误没有 `error.path`。

```json
{"apiVersion":1,"ok":false,"command":"generate","error":{"code":"USAGE","message":"generate requires --template and --output."}}
```

| Exit / 退出码 | Error code / 错误码 | Meaning / 含义 |
| --- | --- | --- |
| 0 | | Success / 成功 |
| 1 | `IO_ERROR` | File or other I/O error / 文件或其他读写错误 |
| 2 | `USAGE` | Invalid CLI arguments / 参数错误 |
| 3 | `INVALID_JSON`, `INVALID_MODEL`, `UNSUPPORTED_IR_VERSION` | Model needs correction / 需要修正模型 |
| 4 | `INVALID_PROJECT`, `INVALID_TEMPLATE` | Project unreadable or template unusable / 工程无法读取或模板不可用 |
| 5 | `OUTPUT_EXISTS` | Choose another destination / 输出已存在 |
| 6 | `UNSUPPORTED_FEATURE` | Outside the supported operation or model subset / 超出支持范围 |
| 7 | `CONFLICT` | Revision, expected values, or transaction conflict / 修订、字段旧值或事务冲突 |

`inspect` reads the database format, six core table counts, and a `diagrams` array with `id`, `packageId`, `name`, and `eaType`. For example, EA reports a class diagram as `Logical`. A missing model table is reported as `null`. The command checks readable database structure. Checking EA desktop behavior requires opening the project in the intended client.

`inspect` 只读返回数据库格式、六张核心表的行数和 `diagrams` 清单，包含图 ID、包 ID、图名与 EA 类型。比如类图的 EA 类型是 `Logical`，缺失的核心表以 `null` 表示。EA 桌面客户端能否打开和编辑工程，需要用目标版本实际验证。

The `modelSummary` object reports unique placed elements and how many appear in multiple diagrams, where the placement columns are available. The `capabilities` format entries include operation-specific client evidence. / `modelSummary` 增加独立图元和跨图共享图元计数（对应列可读时），`capabilities` 按操作给出客户端证据。

## Reverse reading and diff

```sh
java -jar target/ea-generator.jar export project.qea --json > snapshot.json
java -jar target/ea-generator.jar export project.qea --ir > model.json
java -jar target/ea-generator.jar diff project.qea desired.json --json > changes.json
java -jar target/ea-generator.jar diff snapshot.json project.qea --json
```

`diff` accepts EA projects, export snapshots, and IR JSON. Raw comparisons use EA GUIDs where available and compare all exported tables, including geometry. IR comparisons group by package and diagram name, match element IDs, and retain sequence message order. They compare UML content and skip authoring layout hints. A difference appears as `equal: false` inside a successful response. Read [the model format](model-format.md) for projection and identity rules.

## Transactional update

For v0.6.0 structural editing, use `export PROJECT --ir-v2` or `query`, edit the desired full model, and run `diff PROJECT desired.json --json`. The generated version-2 patch works with the same update and rollback commands below. Deletion requires explicit consent. [Structural editing and limitations](model-intelligence.md#incremental-workflow--增量编辑)

v0.6.0 结构编辑使用 IR v2 导出、修改完整目标模型并使用 diff 生成版本 2 补丁，沿用下方 update 和 rollback 命令。删除需要显式许可。

Use `update` with IR v2 patches on a local EAP/QEA/QEAX project. The legacy field patch below uses QEA/QEAX. It applies a patch for an element’s name or notes, or a diagram’s name. Export the project for `result.revision`, target GUIDs, and existing values. When only supported element fields differ, `diff PROJECT desired.json --json` generates an applicable `result.patch`. Pass the whole diff response as the patch file. Otherwise, write a patch explicitly:

```json
{
  "baseRevision": "<revision from export>",
  "edits": [
    {
      "target": "element",
      "guid": "{00000000-0000-4000-8000-000000000001}",
      "field": "notes",
      "before": null,
      "after": "Reserve stock when an order is accepted."
    }
  ]
}
```

```sh
java -jar target/ea-generator.jar update project.qea changes.json --dry-run --json
java -jar target/ea-generator.jar update project.qea changes.json --backup before.qea --json > receipt.json
java -jar target/ea-generator.jar rollback project.qea receipt.json --backup before-rollback.qea --json
```

Save each receipt. The backup path must be new. The revision and expected old values govern both preview and apply. Applying takes a SQLite write transaction, checks the exact resulting rows, runs `quick_check`, and saves a consistent pre-write backup before committing. Unknown rows and fields remain in the project. Rollback applies the inverse edits under the same checks and refuses a stale receipt. Concurrent commits after an export require a fresh export. Close the client before editing to avoid losing any unsaved client changes.

旧版字段补丁接受元素名、元素备注和图名。预览仅读取工程。应用前核对项目修订和字段旧值，在事务中写入，并先保存完整备份。撤销使用应用时生成的回执，修订不符时会拒绝执行。旧版字段补丁仅支持 SQLite。Jet 4 的 IR v2 结构补丁使用副本验证和原子替换。

## XMI and MCP

`xmi-import INPUT.xmi` prints portable IR. Use `xmi-export MODEL.json OUTPUT.xmi` or `xmi-export PROJECT OUTPUT.xmi` for the supported [structural XMI subset](model-format.md#xmi-profile). See [MCP](mcp.md) for workspace and tool configuration.

## Code to Model

`analyze SOURCE --language java|python|typescript|javascript|csharp|cpp|go|rust [--output NEW.json] --json` returns IR v2, source symbols and diagnostics. `sync SOURCE --language LANGUAGE --baseline OLD.json --project PROJECT --dry-run [--review REVIEW.json] --json` returns a guarded EAP/QEA/QEAX patch preview and never writes the project. See [source analyzer, runtime dependencies, scope and conflict rules](code-to-model.md). Use existing `update` and `rollback` for actual writes. `capabilities.sourceAnalysis` and `runtime` describe backend availability; native builds remain experimental.

## Runtime contract and integrity

The [generated matrix](compatibility.md) comes from `result.schema["x-ea-contract"]`. Read `result.contract` for the static declaration and `result.support` for effective operations. Check `sourceAnalysis.languages[language].available` and `level` before analysis. A missing parser returns `UNSUPPORTED_FEATURE` (6).

`generate` checks the template family, required tables and types, root and blank state. SQLite also runs integrity and foreign key checks. Jet checks readable model tables and uses Jackcess for the staged write. A bad template returns `INVALID_TEMPLATE` (4). An occupied output returns `OUTPUT_EXISTS` (5). The staged file is reopened before publication. Use a closed, trusted blank template.

`check` reports `status: "pass"` or `"warning"` and `warningCount` on success. Layout warnings include overlaps and approximate crossings. Broken references, duplicate GUIDs and invalid rectangles fail with `INVALID_PROJECT` (4). Errors use the existing `ok: false` envelope with `error.status: "error"` for `check`. A valid EA package and its browser object share one GUID.

## Independent rendering / 独立渲染

Run `list-diagrams INPUT --json`, then `render-check INPUT --json` and `render INPUT --diagram-id ID --output selected.svg --json`. See [options](rendering.md) and [diagnostics](rendering-diagnostics.md).
