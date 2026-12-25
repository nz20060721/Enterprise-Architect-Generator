<div align="center">

# Enterprise-Architect-Generator

**Agent First. From Source Code to Native Models.**

Turn source code or JSON into editable native Enterprise Architect projects. Build a shared UML model, present it in several diagrams, edit it incrementally, or let an Agent run the same workflow through MCP.

[Latest release v0.6.0](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/tag/v0.6.0) · [See the results](#see-the-results) · [Quick start](#quick-start) · [Model Intelligence v0.6.0](#model-intelligence-in-v060) · [Agent CLI and MCP](#agent-cli-and-mcp) · [简体中文](README.zh-CN.md)

[![Maven CI](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/workflows/maven.yml/badge.svg?branch=main)](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/workflows/maven.yml)
[![MIT license](https://img.shields.io/badge/license-MIT-267B78)](LICENSE)
[![declauded](https://raw.githubusercontent.com/delip/declauded/main/declauded.svg)](https://github.com/delip/declauded)

</div>

## Code to Model in v0.7.0

Analyze source without executing it. Generate `.eap`, `.qea` or `.qeax` with your own legal blank template. The same IR v2 graph powers class and package/component views.

```sh
mvn clean verify
java -jar target/ea-generator.jar analyze examples/source/python --language python --output model.json --json
java -jar target/ea-generator.jar generate model.json --template blank.eapx --output library.eap
```

```python
from ea_generator import Engine, Project

engine = Engine(jar="/absolute/path/to/ea-generator.jar")  # native executable preferred when installed
project = Project.from_source("./src", language="python", engine=engine)
project.generate(template="blank.eapx", output="system.eap")
```

| Language | Syntax parser | Source diagrams |
| --- | --- | --- |
| Java | JDK javac AST (JAR) | Class, component |
| Python | CPython AST | Class, component |
| TypeScript / JavaScript | Trusted pinned Babel parser + Node.js | Class, component |

Source analysis is syntax-only: unresolved imports/types are reported; no runtime call trace is inferred. The SDK wheel is backend-independent. Experimental Windows x64, Linux x64 and macOS ARM64 Native Images have passed no-JVM-on-PATH database and SDK CI tests. No stable native release is published. See the [actual verification matrix](docs/ea070-compatibility.md), [source examples and sync](docs/code-to-model.md), [Python SDK](docs/python-sdk.md) and [Native Image build](docs/native-build.md). The latest published release remains v0.6.0.

**Self-analysis:** the local JAR benchmark generated the project's own 27 Java files into 87 shared elements, 68 relationships and 3 diagrams. See [raw measurements](docs/ea070-benchmark.json); client screenshots of this Java model remain pending.

**Real-client acceptance:** Python-source EAP (EA 12.0.0.1209), QEA and QEAX (EA 17.2.0.1721) passed native client open, class/component diagram activation, Unicode and layout edits, save and reopen. Optional PNG export was skipped for EA 12 after its export call stalled. See the [real-client evidence](docs/ea070-compatibility.md#real-client-acceptance).

## See the results

![Automotive dealership service components and interfaces rendered in Enterprise Architect 12](examples/dealership-service-components.png)

*An editable dealership service component diagram rendered in EA 12. The [source JSON](examples/dealership-service.json) includes this view and six other diagrams in one project.*

| Use cases | Classes |
| :---: | :---: |
| [![Dealership use case diagram in EA 12](examples/dealership-service-use-cases.png)](examples/dealership-service-use-cases.png) | [![Dealership class diagram in EA 12](examples/dealership-service-class-diagram.png)](examples/dealership-service-class-diagram.png) |
| [Actors and their interactions](examples/dealership-service-use-cases.json) | [Attributes, operations, and associations](examples/dealership-service-class-diagram.json) |

### Four more views of the same dealership

Each preview below is drawn from the [same seven-diagram JSON model](examples/dealership-service.json). Open an image for the full-size preview.

| Sequence · Book a service appointment | Activity · Authorize and complete a repair |
| :---: | :---: |
| [![Four lifelines follow a vehicle owner's appointment request to confirmation](examples/dealership-service-sequence.png)](examples/dealership-service-sequence.png) | [![Service advisor and technician swimlanes branch on owner approval](examples/dealership-service-activity.png)](examples/dealership-service-activity.png) |
| Request → reserve a workshop slot → confirm | Check in → inspect → authorize or decline → release |

| State machine · Repair order lifecycle | Deployment · Dealership runtime |
| :---: | :---: |
| [![Repair order states include cancellation, quality check, and rework](examples/dealership-service-state-machine.png)](examples/dealership-service-state-machine.png) | [![The service JAR deploys to a JVM linked to clients and backend servers](examples/dealership-service-deployment.png)](examples/dealership-service-deployment.png) |
| Open → authorize → repair → quality check, with rework and cancellation paths | Owner and advisor clients → dealer service JVM → management and inventory servers |

The seven diagrams share three packages. EA 12.0.1209 opened all seven from the generated `.eap`. CLI checks also found all seven in the generated `.qea` and `.qeax` files.

## What you can do

| I want to… | EA Generator gives me… |
| --- | --- |
| Turn a specification into a model | A native `.eap`, `.qea`, or `.qeax` project with seven UML diagram types, shared elements and nested packages in IR v2. |
| Control how a diagram is laid out | Automatic arrangement, pinned positions, custom sizes, and reuse of saved node rectangles for all seven diagram kinds. |
| Read an existing EA project | A read-only inventory with `inspect`, a raw snapshot of readable project tables with `export`, or portable model JSON with `export --ir`. |
| Review a model change | A JSON diff between projects, snapshots, or model files. Keep the input JSON in Git to review model changes as text. |
| Apply a model edit safely | Preview QEA/QEAX structural changes and apply with a backup, revision check, transaction and rollback receipt. |
| Move structural UML between tools | XMI 2.5.1 import and export for the supported use case, class, component, and deployment subset. |
| Give an Agent an EA workflow | A CLI with machine-readable results and errors, plus a local MCP server with 14 tools, including source analysis and sync preview. |

## Quick start

1. Install Java 17 or later and extract the [v0.6.0 binary ZIP](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.6.0/EA-Generator-0.6.0-bin.zip). Run the commands below from the extracted folder.
2. Validate the bundled dealership model. This step needs only Java.

   ```sh
   java -jar ea-generator.jar validate examples/dealership-service.json --json
   ```

3. Copy your own compatible, closed [blank EA template](docs/usage.md#get-a-blank-template) into the folder. This example uses a Jet 4 template. EA Generator writes to a new file and preserves the template.

   ```sh
   java -jar ea-generator.jar generate examples/dealership-service.json --template blank.eapx --output dealership.eap
   java -jar ea-generator.jar inspect dealership.eap --json
   ```

4. Open `dealership.eap` in Enterprise Architect. The seven editable diagrams are under **Service Workflow**, **Domain Model**, and **Integration Architecture**. For a SQLite project, use a compatible `.qea` or `.qeax` template and a matching SQLite output extension.

Building v0.6.0 from source? Run `mvn clean verify` with JDK 17 and Maven and use `target/ea-generator.jar` in the commands. The examples below require v0.6.0 where indicated. [Examples](examples) · [JSON Schema](src/main/resources/schema/ea-generator.schema.json) · [Model format](docs/model-format.md)

## Model Intelligence in v0.6.0

The [shared library example](examples/shared-library.json) defines Book once. The domain and service diagrams reference its same EA GUID with independent rectangles. Rename Book and both diagrams show the updated name. The service package is nested under the domain package.

| Domain model | Service model |
| :---: | :---: |
| [![EA 17 reopened domain model](docs/ea060-evidence/shared-domain-ea17.png)](docs/ea060-evidence/shared-domain-ea17.png) | [![EA 17 reopened cross-package service model](docs/ea060-evidence/shared-service-ea17.png)](docs/ea060-evidence/shared-service-ea17.png) |

*Actual EA 17 exports after renaming the shared Book and editing one occurrence.*

```sh
java -jar ea-generator.jar generate examples/shared-library.json --template blank.qea --output library.qea
java -jar ea-generator.jar query library.qea --json
java -jar ea-generator.jar check library.qea --json
```

Export with `--ir-v2`, edit the shared model JSON, then use the existing diff, update and rollback workflow with a structural patch. [IR v2 and migration](docs/model-intelligence.md) · [Nested UML example](examples/nested-behavior.json)

## Layout Intelligence in v0.5.0

These previews use node coordinates and associations read from the EAP files generated by v0.4.0 and v0.5.0 from the same [order desk model](examples/layout-comparison.json). The new use case layout orders the cases by their linked actors, removing the crossings in this example.

| v0.4.0 | v0.5.0 |
| :---: | :---: |
| [![Order task associations cross in the old layout](examples/layout-before.png)](examples/layout-before.png) | [![Order tasks align with their actors in the new layout](examples/layout-after.png)](examples/layout-after.png) |

Run these commands from the extracted folder with your own blank Jet 4 template. The [pinned example](examples/layout-pinned.json) fixes the portal at `(68, 70)` with a size of `250 × 100`, sets only the order service width, and lets the generator place the remaining nodes.

```sh
java -jar ea-generator.jar generate examples/layout-comparison.json --template blank.eapx --output orders.eap
java -jar ea-generator.jar generate examples/layout-pinned.json --template blank.eapx --output pinned.eap
java -jar ea-generator.jar generate examples/layout-comparison.json --template blank.eapx --output regenerated.eap --layout-from orders.eap
```

Add `layout: {"x": 68, "y": 70, "width": 250, "height": 100}` to an element in IR v1 or a placement in IR v2. Supply `x` and `y` together to fix its position. Specify either size field independently. Save and close the existing EA project before passing it to `--layout-from`. Explicit fields take precedence over inherited rectangles. v0.6.0 adds sequence spacing, swimlane placement, state flow layers and deployment layers. [Layout fields and matching rules](docs/model-format.md#diagram-layout)

## Preview a change to an existing project

Suppose `order.qea` is an order project and `desired.json` adds the note `Customer places an order.` to the Customer element. Export the current model, save your edited copy as `desired.json`, and review the diff before writing anything. Run these commands in Bash or PowerShell 7+ to save JSON as UTF-8.

```sh
java -jar ea-generator.jar export order.qea --ir > current.json
java -jar ea-generator.jar diff order.qea desired.json --json > changes.json
java -jar ea-generator.jar update order.qea changes.json --dry-run --json
```

For this edit, the preview reports `dryRun: true`, `field: "notes"`, `before: null`, and `after: "Customer places an order."`. The QEA file stays byte-for-byte identical. To apply an eligible patch, use `--backup` and save the receipt for `rollback`. The tool checks the project revision and the original field value before committing. [Update and rollback commands](docs/agent-cli.md#transactional-update)

## Agent CLI and MCP

Give an Agent the model requirements, the blank template, and the output path. A typical call sequence is `capabilities` → `validate` → `generate` → `inspect`. The `--json` response gives the Agent the output path, diagram inventory, and validation errors with the offending field when available. [CLI contract and error codes](docs/agent-cli.md)

For a local MCP client such as Codex, configure absolute paths for the JAR and workspace.

```toml
[mcp_servers.ea_generator]
command = "java"
args = ["-jar", "/path/to/ea-generator.jar", "mcp", "--workspace", "/path/to/ea-workspace"]
```

The Agent can call `ea_validate`, `ea_generate`, and `ea_inspect` for creation, or `ea_export`, `ea_diff`, and `ea_update` to review an existing project and preview eligible edits. File access is bounded by the configured workspace. [Tool arguments and configuration](docs/mcp.md)

### Migrate from Claude Code to Codex

We use the [declauded badge](https://github.com/delip/declauded) under its migration option. The project remains MIT-licensed.

1. Keep your existing EA Generator JAR, model JSON, and workspace. If Claude Code used a `CLAUDE.md`, transfer any project-specific instructions you need into the existing [AGENTS.md](AGENTS.md).
2. With Codex CLI installed, register the same local EA Generator MCP server. Replace the example paths with your actual absolute paths and keep the same workspace restriction as before.

   ```sh
   codex mcp add ea_generator -- java -jar "/path/to/ea-generator.jar" mcp --workspace "/path/to/ea-workspace"
   codex mcp list
   ```

3. Start `codex`, use `/mcp` to check the connection, then ask it to call `ea_capabilities` and `ea_validate` on a model JSON inside that workspace. For a first run, copy [shared-library.json](examples/shared-library.json) into the workspace. Once validation succeeds, continue the same generate, inspect, and edit workflow with Codex.

[Codex MCP setup](https://learn.chatgpt.com/docs/extend/mcp?surface=cli) · [Codex project instructions](https://learn.chatgpt.com/docs/agent-configuration/agents-md)

[Preliminary two-case Agent benchmark](docs/benchmark.md).

## Compatibility and limits

| Project format | Supported operations | Evidence |
| --- | --- | --- |
| Jet 4 `.eap` | Generate, inspect, export, diff, query, check | **Verified** in EA 12.0.1209 (32-bit, Build 1209). Shared element edit, save and reopen. |
| SQLite `.qea` | Generate, inspect, export, diff, query, check, update, rollback | **Verified** in EA 17.2.0.1721 (64-bit, Build 1721), including one structural update scenario. Other structural changes and rollback are **Database-tested**. |
| SQLite `.qeax` | Generate, inspect, export, diff, query, check, update, rollback | **Verified** separately in the same EA build, including one structural update scenario. Other structural changes and rollback are **Database-tested**. |

The v0.6.0 shared model retained the same GUID, Chinese name and independent rectangles after reopening in all three client/format combinations. The final build also opened and saved all seven dealership diagrams in each format. Earlier EA 17 verification documented proportional use-case width adjustment on save. Other EA 16/17 builds and concurrent access to a network-shared QEAX remain **Unverified**. [Earlier EA 17 report](docs/ea17-compatibility.md)

Generation uses a blank template that you supply. In v0.6.0, QEA/QEAX structural edits support the portable IR v2 subset and require explicit consent for deletions. Jet incremental writes remain unsupported. The [XMI profile](docs/model-intelligence.md#xmi) covers the structural subset; behavioral and unsupported native EA constructs require EA projects or raw snapshots. See the [v0.6.0 validation report](docs/ea060-compatibility.md) for operation-specific evidence and restrictions.

Next steps include sequence fragments, activity exception handlers, specialized component interfaces and third-party XMI exchange. [Technical details](docs/technical.md) · [Release notes](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/tag/v0.6.0) · [Third-party notices](THIRD-PARTY-NOTICES.txt)
