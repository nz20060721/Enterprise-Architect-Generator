# Model Intelligence / 智能模型 (IR v2)

[Schema](../src/main/resources/schema/ea-generator.schema.json) · [CLI](agent-cli.md) · [MCP](mcp.md)

## Model definition / 模型定义

IR v2 separates the model graph from diagram occurrences. IDs are globally unique (case-insensitive), and references use the exact supplied ID. A stable `projectId` namespaces authored IDs into deterministic EA GUIDs. Existing EA GUIDs in braces are accepted directly. Packages may be nested; elements can belong to a different package than their diagrams.

IR v2 将模型与图元引用分离。ID 全局唯一（不区分大小写），引用需要与定义的 ID 完全一致。固定的 `projectId` 和作者 ID 一起决定稳定 EA GUID，已有的带花括号 EA GUID 可以直接使用。包可以嵌套，元素可以被其他包的图引用。

| Field / 字段 | Contents / 内容 |
| --- | --- |
| `packages` | `id`, `name`, optional `parent` package ID |
| `elements` | `id`, `packageId`, `kind`, `name`, optional `notes`, `parent`, `attributes`, `operations`, `isAbstract` |
| `relationships` | global `id`, `type`, `from`, `to`, optional UML fields |
| `diagrams` | `id`, `packageId`, `kind`, `name`, `placements`, `relationships` (ID array) |
| `placements` | `element` ID, optional `layout`, optional EA `style` string (DUID is reserved) |

Class members, including parameters, have individual IDs. A structural connector is stored once; diagram links control visibility. Sequence messages belong to one diagram and their order governs vertical spacing. Containment uses the native parent ID. A contained element requires its parent in a view.

类成员和参数拥有独立 ID。结构关系保存一次，图链接控制可见性。时序消息归属于一张图，顺序决定纵向间距。嵌套使用 EA 父元素 ID，展示子元素时应同时展示父元素。

[Shared library example / 跨图共享图书馆](../examples/shared-library.json) · [Nested UML example / 嵌套 UML](../examples/nested-behavior.json) · [Class relationships / 类关系示例](../examples/class-extensions.json)

## Migration / 迁移

Legacy use-case JSON and IR v1 remain valid. To migrate authored JSON, define packages, move local element and relationship definitions to global arrays, assign stable global IDs, and replace each diagram's local arrays with placement and relationship references. Merge definitions when they represent the same semantic entity. For an existing project, `export PROJECT --ir-v2` outputs supported model content with EA GUIDs and saved layout. Retain GUIDs when editing. Raw export preserves the full readable table data.

旧版用例 JSON 和 IR v1 继续支持。迁移时，将包、元素和关系提取为全局数组，每张图使用图元和关系引用，确认语义相同后再合并定义。已有工程可通过 `export PROJECT --ir-v2` 导出受支持的模型、EA GUID 和存储布局，编辑时保留 GUID。原始快照保存完整可读表数据。

## Incremental workflow / 增量编辑

```sh
java -jar target/ea-generator.jar export library.qea --ir-v2 > current.json
# Copy current.json to desired.json and edit the desired model.
java -jar target/ea-generator.jar diff library.qea desired.json --json > changes.json
java -jar target/ea-generator.jar update library.qea changes.json --dry-run --json
java -jar target/ea-generator.jar update library.qea changes.json --backup before.qea --json > receipt.json
java -jar target/ea-generator.jar rollback library.qea receipt.json --backup before-rollback.qea --json
```

The v2 patch has `patchVersion: 2`, `baseRevision`, a complete desired `model`, and `allowDelete: false`. Add packages, diagrams, elements, links, placements and members, move elements between packages, change names, notes, members and rectangles. Preview lists native row changes without writing. Its `afterRevision` remains null because new rows may receive database defaults and timestamps during application. The receipt contains actual before/after rows and a revision-bound inverse. Unknown fields in retained rows are preserved, and unexpected table changes cause the transaction to fail.

New IDs respect SQLite's stored high-water marks. Existing diagram-link geometry and custom routing styles are preserved during structural edits. / 新增 ID 遵循 SQLite 已记录的自增上限，增量编辑保留已有连线的几何和自定义路由样式。

生成的 v2 补丁包含补丁版本、基础修订、完整目标模型和默认关闭的删除许可。可新增包、图、元素、关系、图元及类成员，移动元素到其他包，更新名称、备注、成员和几何位置。预览列出原始行变更且不写工程，新增行的默认值和时间戳在应用时产生，故预览的 `afterRevision` 为 null。回执记录实际前后行和基于修订的逆操作。保留行的未知字段会保留，异常表变更会导致事务失败。

Deletion requires a complete desired graph with dependent placements, links and members removed and explicit `allowDelete: true`. External GUID references, ambiguous identities and detectable dependent records block deletion. Close EA before writing. Review the preview and provide an unused backup path. Jet 4 v2 edits use a verified copy and atomic replacement.

删除需要目标模型明确移除关联图元、关系和成员，并设置 `allowDelete: true`。检测到外部 GUID 引用、不明确的标识或其他可能依赖记录时拒绝删除。写入前关闭 EA，审查预览并提供新备份路径。Jet 4 的 v2 编辑通过副本校验和原子替换完成。

## UML and layout / UML 与布局

| Diagram | v0.6.0 additions / 新增能力 |
| --- | --- |
| Use case | Boundary, actor/use-case generalization |
| Class | Interfaces, abstract classes (v2), generalization, aggregation, composition, dependency, realization |
| Sequence | Lifeline spacing, ordered messages, explicit and inherited rectangles |
| Activity | Object nodes and object flows, swimlane placement |
| State machine | Native state containment in v2, graph layers and cycle-safe traversal |
| Component | Native port and parent component in v2 |
| Deployment | Nested targets and execution environments in v2, layered layout |

Explicit positions take precedence. `check` validates the portable graph and reports rectangle overlaps and potential straight-line crossings, approximating EA routing. Containment overlaps are excluded. Dense diagrams may require manual layout adjustment. Combined sequence fragments, exception handlers and explicit provided/required interface nodes remain unsupported.

固定坐标优先。`check` 检查可移植模型和矩形重叠、潜在直线交叉（实际 EA 路径的近似），排除合法包含重叠。密集图可能需要手工调整。时序组合片段、活动异常处理及专用提供/需求接口节点暂不支持。

## XMI

The IR v2 structural subset exports classifiers and relationships once in the model and package hierarchy. An EA Generator extension preserves IDs and diagram references with layouts. Import checks that the extension and UML content match. Eclipse UML2 5 can round-trip the supported subset with the extension intact. Other external v2 XMI, native EA extensions, nested element XMI, ports, boundaries and behavioral XMI are unsupported.

IR v2 结构子集在 UML 模型和包树中只导出一次每个分类器及关系，扩展保存 ID、图引用和布局。读入时校验扩展与 UML 内容相符。Eclipse UML2 5 可读写保留扩展的结构子集。其他外部 v2 XMI、EA 原生扩展、嵌套元素 XMI、端口、边界及行为 XMI 暂不支持。
