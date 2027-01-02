# Compatibility and internals

[Project home](../README.md) · [简体中文](technical.zh-CN.md)

## v0.6.0 model intelligence

IR v2 introduces one native object per definition, nested packages, and independent diagram occurrences. Shared structural edits derive native row changes from the same writer used for generation and compare complete snapshots inside a SQLite write transaction. Read [architecture, migration and limits](model-intelligence.md), and [client verification](ea060-compatibility.md).

## EA 17 client verification

Enterprise Architect 17.2.0.1721 (64-bit, Build 1721) opened separately generated local QEA and QEAX projects. Each extension passed the seven-diagram activation check and the Chinese example edit and reopen check. SQLite transaction tests and the client verification cover different workflows. [Test report, limitations, and screenshots](ea17-compatibility.md)

## v0.5.0 layout verification

In EA 12.0.1209, the generated Jet 4 dealership project opened and all seven diagrams could be activated. In a separate order desk project, the client read the pinned portal rectangle as `(68, 70, 250, 100)`. A component moved and resized through EA persisted after saving and reopening. A new EAP generated with `--layout-from` reused the edited rectangle while applying the explicit portal rectangle. [Pinned layout example](../examples/layout-pinned.json)

Automated tests check exact placement, avoidance of fixed rectangles, connector mode storage, and layout reuse across EAP, QEA, and QEAX. [Layout rules](model-format.md#diagram-layout) · [Sparx DiagramLink reference](https://www.sparxsystems.com/enterprise_architect_user_guide/17.1/add-ins___scripting/diagramlinks.html)

## v0.4.0 verification

EA 12.0.1209 opened the Jet 4 [order fulfilment example](../examples/order-fulfilment.json). The public automation interface opened its Sequence, Activity, Statechart, and Deployment diagrams, read 3, 10, 4, and 4 placements respectively, and confirmed all four saved diagram names after closing and reopening the project. Earlier EA 12 screenshots are available in the README gallery.

Synthetic regressions cover all seven diagram kinds in each of EAP, QEA and QEAX, reverse reading, stable-ID diff, XMI round-trip, the MCP stdio protocol, and transaction conflicts. The SQLite tests include a live WAL, an unrecognized binary column, complete backup verification, and a database-rejected edit that rolls back the entire patch.

Sequence connectors use native message coordinates and sequence order. Activity partitions use native partition elements with local placement and parent references. State-machine guards and actions use transition fields. The mappings follow the [EA Diagram class](https://sparxsystems.com/enterprise_architect_user_guide/17.2/add-ins___scripting/diagram2.html), [EA Connector class](https://sparxsystems.com/enterprise_architect_user_guide/17.2/add-ins___scripting/connector2_2.html), and [EA Activity Partition](https://sparxsystems.com/enterprise_architect_user_guide/17.2/modeling_languages/activitypartition.html). The supported XMI profile follows the [OMG XMI 2.5.1](https://www.omg.org/spec/XMI/2.5.1/) and [UML 2.5.1](https://www.omg.org/spec/UML/2.5.1/) namespaces.


## v0.3.0 repository generation

`ModelInput` validates IR v1 or legacy use case JSON and normalizes the input into `UmlModel`. `EaModelWriter` writes a root model, child packages, and their diagrams through a shared interface. `EapGenerator` writes a Jet 4.0 copy using Jackcess. `SqliteRepository` takes a snapshot of a user-supplied blank SQLite project, writes in one transaction, and runs SQLite `quick_check` before publishing a standalone file. Both adapters publish the completed project to a new filename and keep the source template intact.

The SQLite mapping uses the existing Jet model fields and the public EA repository structure. Sparx documents the SQLite format, publishes a blank base project, and describes how packages and diagram placements map to repository tables. [File based projects](https://sparxsystems.com/enterprise_architect_user_guide/17.2/the_model_repository/createamodeloverview.html) · [Sparx base repositories](https://sparxsystems.com/resources/repositories/) · [Package class](https://sparxsystems.com/enterprise_architect_user_guide/17.2/add-ins___scripting/package_2.html) · [Diagram package](https://sparxsystems.com/enterprise_architect_user_guide/17.1/add-ins___scripting/diagram.html)

The [hand-written test fixture](../src/test/resources/synthetic-ea.sql) covers six core model tables, three class member tables, and a synthetic reference row. Automated tests check SQLite integrity, reference data, hierarchy, relationship endpoints, diagram placement references, output conflicts, and cleanup after a failed write. The fixture is designed for database tests. To generate a project for EA, supply a full blank EA template with its reference data.

**Client verification.** EA 12.0.1209 opened the [mixed library example](../examples/library-project.json) from a Schema 1220 blank Jet 4.0 template. The EA automation interface read two packages and three diagrams, checked component connector types, class members and association multiplicity, and confirmed that an edited component name and position persisted after reopening. The [component image](../examples/component-ea12.png) was exported from that client.

## Historical Alpha scope

EA Generator 0.1.0 Alpha uses Java 17 and Jackcess 5.0.0 to write a Jet 4.0 `.eap` file from UTF-8 JSON and a compatible blank EABase template. Each input produces one root model, one package, and one UML use case diagram. QEA/QEAX and other UML diagram types are outside this version’s supported formats and features. This is an early preview for evaluation. [Published Alpha release notes](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/tag/v0.1.0-alpha)

Generation writes to a temporary copy of the template and moves it to the requested output path only after the write succeeds. The template is kept intact. Generation runs without the EA client or its automation interface. [Generator implementation](../src/main/java/io/eagenerator/EapGenerator.java)

## Alpha client compatibility tests

These results are from the project author’s Alpha validation. The EA client tested was **Enterprise Architect 12.0.1209**.

| File | Jackcess detection | Observed result |
| --- | --- | --- |
| `EABase.eap` and `EAExample.eap` supplied with EA 12.0.1209 | `V1997 [VERSION_3]` | Both were readable. Jackcess refused to write when the author tried to rename the root package in a copy of the blank template. |
| Blank Schema 1220 Jet 4.0 template used for the Alpha tests | `V2000 [VERSION_4]` | The template could be written and read back, including Chinese names. |
| Library project generated from [`examples/library.json`](../examples/library.json) | `V2000 [VERSION_4]` | With Jet 4.0 enabled, the author opened, edited, saved, and reopened the project in EA 12.0.1209. |

Jackcess supports Access 97 databases in read-only mode. For EA 12.1 and earlier, Sparx documents how to enable Jet 4.0 and restart the client. [Jackcess format support](https://jackcess.sourceforge.io/faq.html) · [Sparx Jet 4.0 setup](https://sparxsystems.com/support/faq/modelingfaq.html)

### Template SHA-256

SHA-256 of the **specific template file used in the Alpha tests**:

```text
EFD3F7EF3997DE7041CD53CDCFF69DCC91B05E6FECF752926ECCA7B0F1AFBD0F
```

Compatible blank templates can have a different hash. For acquisition and validation steps, see [Get a blank template](usage.md#get-a-blank-template).

## Model tables

The core writer uses six EA model tables. Classes with members also write to `t_attribute`, `t_operation`, and `t_operationparams` as needed. The corresponding tables must be available in the template. In the author’s comparison, their column names, field types, and AutoNumber settings matched the local EA 12 template.

| Table | Contents in the full library example |
| --- | --- |
| `t_package` | Two rows for the root model and its child package. The child package’s `Parent_ID` points to the root. |
| `t_object` | Seven rows for the child package’s corresponding object, two actors, and four use cases. |
| `t_diagram` | One diagram with `Diagram_Type` set to `Use Case`. |
| `t_diagramobjects` | Six element placements. EA stores `RectTop` and `RectBottom` as negative coordinates. |
| `t_connector` | Five connectors with references to the related objects: three associations, one include, and one extend. |
| `t_diagramlinks` | Five diagram links, one for each connector on the diagram. |

Jackcess readback checked the package hierarchy, Chinese names, element rectangles, relationship endpoints, and diagram link references. In an earlier validation run, the author used the EA 12.0.1209 automation interface to read six diagram elements and five connectors and export the [library diagram image](../examples/library-ea12.png). The author also checked that edits to element names and positions persisted after the project was reopened. The EA automation interface was used only for that validation.

## Third-party terms

The [MIT-NC License (MITNC-1.0)](../LICENSE) covers the project’s own source. Jackcess, SQLite JDBC, Jackson, and SLF4J follow their respective licenses. [Third-party notices](../THIRD-PARTY-NOTICES.txt)

Obtain the blank EABase template yourself. The source and binary distributions provide sample JSON so you can generate an EA project locally using your own template. Sparx template content is subject to its rights holder’s terms. Check the applicable permissions before distributing files that contain it. [Sparx Enterprise Architect EULA](https://sparxsystems.com/products/ea/17.2/eula.html)

## Source and native evidence

See [Code to Model verification](ea070-compatibility.md) for per-platform, database and real-client status distinct from historical IR generation and editing tests. See [Native Image](native-build.md) for experimental independent builds.

## Rendering evidence

[Rendering](rendering.md) reuses the read-only shared graph. Windows JDK 17 tests include synthetic Jet and SQLite round trips plus local v0.9 acceptance projects in EAP, QEA and QEAX with two views each and identical before/after hashes. This is database evidence only. No new client acceptance is claimed.
