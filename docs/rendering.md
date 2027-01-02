# Independent UML rendering · 独立 UML 渲染

Build with JDK 17 and `mvn clean verify`. Use `java -jar target/ea-generator.jar` in place of `ea-gen` below for the JAR. Rendering works offline without EA, a template, a browser or external diagram executables. Open the HTML result locally in a browser for interaction.

```sh
ea-gen list-diagrams examples/shared-library.json --json
ea-gen render examples/shared-library.json --diagram-id domain-view --output library.svg
ea-gen render examples/dealership-service.json --output diagrams/ --theme dark --json
ea-gen render examples/dealership-service.json --output preview.html
ea-gen render-check examples/order-fulfilment.json --routing orthogonal --json
ea-gen render project.qea --diagram "Orders" --layout preserve --output order.svg
java -jar target/ea-generator.jar render examples/shared-library.json --output library.pdf --page a3 --landscape --titles
java -jar target/ea-generator.jar render examples/library.json --output library.png --scale 2 --transparent
```

Input files use legacy JSON or IR v1/v2 with a `.json` extension, including `analyze --output` results. For EAP, QEA and QEAX the read-only snapshot reader checks the database digest across the read. Close active writers first. Only placed occurrences and visible links of the supported shared graph are drawn. An unsupported project construct, repeated placement, invalid rectangle, missing endpoint or unsupported diagram may reject the entire input before selection. Use raw `export` for inspection. No EA resources are redistributed.

- Choose one of `--diagram NAME`, `--diagram-id ID` or `--all` (default). Duplicate names require IDs. Database IDs are GUIDs, IR v2 uses view IDs, legacy/v1 uses one-based diagram-N.
- Supply a new file or a directory via `--output`. File extensions infer `--format svg|html|png|pdf`. An extensionless SVG or PNG destination is a directory. Directory mode writes ordinal filenames plus manifest.json. Single-file HTML and PDF collect all selected views. Files are created exclusively. Retry in a new directory after I/O interruption.
- Existing projects default to `preserve`, models with hints to `hybrid` and plain inputs to `auto`. Preserve and hybrid both pin supplied coordinates and fill gaps with the existing placement algorithm. Auto discards placement hints. `--routing straight|orthogonal|auto` selects a route policy. Geometry and EA-specific style strings are never executed. Custom bends are regenerated.
- [Themes](rendering-themes.md), [quality reports](rendering-diagnostics.md), [architecture](rendering-architecture.md), [benchmarks](rendering-benchmarks.md), [compatibility](compatibility.md).

## Python and MCP

```python
from ea_generator import Project

model = Project.from_source("examples/source/java", language="java")
model.render("source.html")
project = Project.open("existing.qea")
diagram = project.list_diagrams()["diagrams"][0]
project.render("selected.svg", diagram_id=diagram["id"])
print(project.render_check()["layout"])
```

Use [ea_render](mcp.md) with `{"input":"model.json","output":"preview.html","theme":"dark"}`. Only use files in the configured MCP workspace.

## Coverage and limits

| Diagram | Implemented subset | Boundary |
| --- | --- | --- |
| Class | Class, interface, enumeration, record, abstract class, attributes, operations, parameters, returns, notes, multiplicities, destination diamonds, realization, generalization, dependency, association | Scope, static, abstract member styling, roles and explicit association direction depend on source columns. No separate package or note objects. |
| Use case | Actors, ellipses, boundary, associations, include, extend, generalization | Nesting needs parent data. |
| Sequence | Participants, actor, lifelines, message order, synchronous, asynchronous, reply, self loop, short activation cues | No inference of activation duration, create/destroy, or combined fragments. Time spacing is regenerated. |
| Activity | Partitions, actions, objects, decisions, merge, fork/join, initial/final, guards, control and object flows | Lane layout may need manual spacing. |
| State machine | States, nested states, initial/final, transitions, events, guards, effects | No dedicated entry/exit/do compartments. |
| Component | Component glyph, interface classifiers, ports, dependency and realization | No provided/required socket inference. |
| Deployment | Nodes, devices, environments, folded artifacts, nesting, deploy and communication | Containers can intersect other groups in dense views. |

The engine preserves source text in labels or titles. Review layout diagnostics and inspect dense figures. The viewer embeds names, IDs and notes, which may themselves contain sensitive data. Review outputs before sharing. There is no source-path metadata block.

中文说明：从本分支构建后可直接渲染旧 JSON、IR v1/v2 和支持的 EA 工程。已有工程默认保留节点位置，手工连线会重算。输出目录会生成清单，同名图用 ID 区分。SVG 和 HTML 使用查看设备的字体。PNG 和 PDF 需要 JAR 及可用字体，PDF 文字为轮廓。七类图只覆盖现有模型能表达的子集。
