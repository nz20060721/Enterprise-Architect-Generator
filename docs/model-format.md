# Project IR

[JSON Schema](../src/main/resources/schema/ea-generator.schema.json) · [CLI](agent-cli.md) · [Compatibility](technical.md)

For the v0.6.0 shared graph and structural editing format, see [IR v2](model-intelligence.md). The following describes IR v1 and legacy input.

The loader accepts legacy use-case JSON, single-diagram IR, and project IR. A project has `irVersion: 1`, `kind: "project"`, a `model` name, and one or more `diagrams`. Each diagram has a `kind`, `packageName`, `diagram` name, `elements`, and `relationships`. Elements have `id`, `kind`, and `name`; `notes` are optional. Relationship endpoints refer to IDs local to that diagram. Package and diagram names together identify a diagram within input JSON.

| Kind | Elements | Relationships and fields |
| --- | --- | --- |
| `use-case` | `actor`, `useCase`, `boundary` | `association`, `include`, `extend`, `generalization` |
| `class` | `class`, `interface`, optional members | `association`, `generalization`, `aggregation`, `composition`, `dependency`, `realization` |
| `component` | `component`, `interface`, `port` | `dependency`, `realization` |
| `sequence` | `lifeline`, `actor` | `message`, `asyncMessage`, `reply`; array order defines message order |
| `activity` | `action`, `initial`, `final`, `decision`, `merge`, `fork`, `join`, `partition`, `object` | `controlFlow`, `objectFlow` with optional `guard`; a node’s optional `lane` refers to a local partition |
| `state-machine` | `state`, `initial`, `final` | `transition` with optional `event`, `guard`, `effect` |
| `deployment` | `node`, `device`, `executionEnvironment`, `artifact` | `deploy` from an artifact to a target; `communicationPath` between targets |

[Three-diagram library example](../examples/library-project.json) · [Four-diagram order example](../examples/order-fulfilment.json)

Activity forks require one input and at least two outputs. Joins require at least two inputs and one output. Subgraphs such as combined sequence fragments, hierarchical state regions, and nested deployment containers are outside IR v1. Run `validate --json` for constraints involving references, graph degree, or UTF-16 string length.

## Diagram layout

The optional `"layout": {"x": 68, "y": 70, "width": 250, "height": 100}` is available on all seven diagram kinds, including legacy use-case JSON and IR v2 placements. Coordinates use EA diagram units and refer to the rectangle's top left, with positive `y` downward. Use signed integers for coordinates and positive integers for sizes. Supply `x` and `y` together. Width and height may be specified independently. The right and bottom edges must fit the EA coordinate range.

| Input | Placement |
| --- | --- |
| No positions or previous layout | All nodes are placed automatically using any specified sizes. |
| Some positions or matching rectangles | Fixed rectangles are placed first. Automatic nodes avoid fixed and already placed rectangles. |
| Every node has coordinates | Every position is used exactly, including overlaps specified by the author. |

Use case layouts separate actors and use cases and align the two groups by their connections. Class layouts place connected classes in rows by distance from their most-connected class. Component layouts place consumers, providers, and interfaces in dependency order, including providers inferred from interface realizations. Cycles have a stable starting point. The generator orders neighbors to reduce crossing lines and uses EA Auto Routing for links whose direct path conflicts with another node or line. Dense layouts and overlapping pinned nodes can still produce crossings.

With `generate --layout-from PREVIOUS`, the generator reads the saved rectangles of matching diagrams in a Jet 4 EAP/EAPX or SQLite QEA/QEAX project. It matches the package name, diagram name, and diagram kind, then matches a node's stable input ID or an exported EA element GUID with the expected element type. Keep IDs stable when renaming nodes. Ambiguous matches are skipped. Explicit input fields override matched rectangle fields independently. New nodes are placed around matched rectangles. Connectors are routed again. Use a blank template and a new output path.

[Automatic layout comparison](../examples/layout-comparison.json) · [Pinned positions and sizes](../examples/layout-pinned.json)

## Project snapshots and portable IR

`export PROJECT --json` returns a versioned snapshot of accessible repository tables, preserving column definitions, values, EA GUIDs, geometry, classes, members, and unrecognized model records. Column and table names use lowercase. Rows are canonicalized for comparison. Tagged JSON values represent binary and temporal values. The SHA-256 `revision` covers the exported representation. The EA file remains the source for DB indexes, system data, and file recovery.

`export PROJECT --ir` projects supported diagrams and relationships into authoring JSON, selecting IR v2 when shared or nested model structure requires it. Use `--ir-v2` explicitly for global GUIDs, occurrences, geometry and nested packages. EA extensions and unsupported features may require the full raw snapshot. Unsupported features return an explicit error.

Within a generated diagram, a local input element ID maps to a reproducible EA GUID under that diagram’s GUID. A generated project keeps its own GUID namespace. Updates use existing EA GUIDs and preserve local row IDs and GUIDs.

## XMI profile

XMI models use UML classifiers, dependencies, associations, interface realizations, include and extend links, communication paths, and deployments. Each source diagram is represented by a UML package. A namespaced XMI extension preserves the source package name, diagram kind, and element IDs on round-trip. The subset covers use case, class, component, and deployment diagrams, local end references, comments, primitive member type names, operation parameters and return types, and numeric or unlimited multiplicity. Import accepts the documented subset and rejects unsupported constructs. EA’s native extensions, UMLDI, behavior diagrams, and external references are outside this profile.

```sh
java -jar target/ea-generator.jar xmi-export examples/library-project.json library.xmi
java -jar target/ea-generator.jar xmi-import library.xmi > library-imported.json
java -jar target/ea-generator.jar diff examples/library-project.json library-imported.json --json
```
