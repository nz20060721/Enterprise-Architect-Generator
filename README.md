<div align="center">

# Enterprise-Architect-Generator

**v0.10.0 development · Editable projects and independent UML rendering**

Render JSON, IR or existing projects without EA. Agents can inspect geometry with `render-check --json`. [CLI, MCP and Python SDK](docs/rendering.md) use the same engine. The v0.9.0 downloads below predate these commands.

<img src="docs/rendered/sequence.svg" width="680" alt="Book a service appointment">

**Turn source code or JSON into editable Enterprise Architect projects**

[Quick start](#quick-start) · [Code to Model](#code-to-model) · [Seven UML diagrams](#see-the-results) · [Update a project](#update-a-project) · [Agent and MCP](#agent-and-mcp) · [简体中文](README.zh-CN.md)

[v0.9.0 release](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/tag/v0.9.0) · [Java ZIP](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.9.0/EA-Generator-0.9.0-bin.zip) · [JAR](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.9.0/ea-generator.jar) · [Windows x64](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.9.0/ea-generator-windows-x64.zip) · [Linux x64](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.9.0/ea-generator-linux-x64.tar.gz) · [macOS ARM64](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.9.0/ea-generator-macos-arm64.tar.gz) · [Python SDK](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.9.0/ea_generator-0.9.0-py3-none-any.whl) · [SHA-256](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.9.0/SHA256SUMS.txt)

<img src="docs/images/code-to-model.png" alt="Code and JSON to editable UML in EAP, QEA and QEAX" width="920">

[![Maven CI](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/workflows/maven.yml/badge.svg?branch=main)](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/workflows/maven.yml)
[![MIT-NC license](https://img.shields.io/badge/license-MIT--NC-267B78)](LICENSE)

</div>

Start with a Java source directory or a JSON description of a business system. The generator writes classes, relationships and diagrams into **EAP, QEA or QEAX**. Open the project in EA to rename classes, move shapes and keep modeling. Use the CLI or Python SDK, or connect an AI assistant through local MCP.

## Quick start

The native executables run independently. The Python SDK uses a separately installed executable or a configured JAR. See [parser setup](docs/code-to-model.md) for source analysis dependencies.

Download [v0.9.0](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.9.0/EA-Generator-0.9.0-bin.zip), unpack it and run the commands below with Java 17 or later. Validate the bundled dealership model first. Close your own [blank EA template](docs/usage.md#get-a-blank-template) before generating a project.

```sh
java -jar ea-generator.jar validate examples/dealership-service.json --json
java -jar ea-generator.jar generate examples/dealership-service.json --template blank.qea --output dealership.qea
java -jar ea-generator.jar inspect dealership.qea --json
```

Open `dealership.qea` in EA to see three packages and seven diagrams. For a Jet 4 template use `--template blank.eapx --output dealership.eap`. Choose a new output path for each generation.

## See the results

### Independent renderer · actual SVG output

<details><summary>class</summary>

![class](docs/rendered/class.svg)

</details>

<details><summary>use-case</summary>

![use-case](docs/rendered/use-case.svg)

</details>

<details><summary>component</summary>

![component](docs/rendered/component.svg)

</details>

<details><summary>sequence</summary>

![sequence](docs/rendered/sequence.svg)

</details>

<details><summary>activity</summary>

![activity](docs/rendered/activity.svg)

</details>

<details><summary>state-machine</summary>

![state-machine](docs/rendered/state-machine.svg)

</details>

<details><summary>deployment</summary>

![deployment](docs/rendered/deployment.svg)

</details>

[EA Generator · self views](docs/rendering-architecture.md)

The [dealership model](examples/dealership-service.json) describes one service workflow in seven views. These EA 12 previews link to the full-size images.

| Use case · Participants | Class · Orders and vehicles |
| :---: | :---: |
| [![Use case · Participants](examples/dealership-service-use-cases.png)](examples/dealership-service-use-cases.png) | [![Class · Orders and vehicles](examples/dealership-service-class-diagram.png)](examples/dealership-service-class-diagram.png) |

| Sequence · Booking a slot | Activity · Approval and repair |
| :---: | :---: |
| [![Sequence · Booking a slot](examples/dealership-service-sequence.png)](examples/dealership-service-sequence.png) | [![Activity · Approval and repair](examples/dealership-service-activity.png)](examples/dealership-service-activity.png) |

| State machine · Repair lifecycle | Deployment · Clients and servers |
| :---: | :---: |
| [![State machine · Repair lifecycle](examples/dealership-service-state-machine.png)](examples/dealership-service-state-machine.png) | [![Deployment · Clients and servers](examples/dealership-service-deployment.png)](examples/dealership-service-deployment.png) |

[Seventh view · Components and interfaces](examples/dealership-service-components.png) · [Single-view JSON](examples/dealership-service-components.json)

[![Component interfaces in EA 12](examples/dealership-service-components.png)](examples/dealership-service-components.png)

## Code to Model

v0.9.0 focuses on Java, Python and TypeScript. Run `capabilities --json` to check the active backend and parsers. Static analysis reports unresolved calls and types.

Use the downloaded JAR with JDK 17. Point `EA_GENERATOR_PYTHON` to a trusted Python 3.12 environment outside the source tree. The [example](examples/source/behavior/Sample.java) includes Java classes, an enum, a record, Maven and Compose.

```sh
python -m pip install --only-binary=:all: -r tools/source-parsers.txt
java -jar ea-generator.jar analyze examples/source/behavior --language java --output model.json --json
java -jar ea-generator.jar generate model.json --template blank.qea --output library.qea
```

<table>
  <tr>
    <th align="center">Call path</th>
    <th align="center">Conditional branch</th>
    <th align="center">Enum and record</th>
  </tr>
  <tr>
    <td align="center"><a href="examples/source-sequence-ea17.png"><img src="examples/source-sequence-ea17.png" alt="Call path" width="320"></a></td>
    <td align="center"><a href="examples/source-activity-ea17.png"><img src="examples/source-activity-ea17.png" alt="Conditional branch" width="258"></a></td>
    <td align="center" rowspan="3"><a href="examples/java-record-ea17.png"><img src="examples/java-record-ea17.png" alt="Enum and record" width="205"></a></td>
  </tr>
  <tr>
    <th align="center" colspan="2">Deployment</th>
  </tr>
  <tr>
    <td align="center" colspan="2"><a href="examples/source-deployment-ea17.png"><img src="examples/source-deployment-ea17.png" alt="Deployment" width="578"></a></td>
  </tr>
</table>

These EA 17 trial exports retain their original watermarks. Analysis reports call sites and unresolved references. Dynamic calls, type inference and cross-module resolution are limited. Native Java uses Tree-sitter through Python. JS/TS use Node.js and Babel.

[Parsers and limitations](docs/code-to-model.md) · [Native builds](docs/native-build.md) · [The project's own Java class diagram](examples/java-self-ea17.png)

## Update a project

In the [shared model](examples/shared-library.json), Book has one EA GUID and independent positions in two views. Reuse layout with `--layout-from`, or close EA and preview structural edits. v0.9.0 supports IR v2 updates for Jet 4 EAP, QEA and QEAX.

```sh
java -jar ea-generator.jar sync examples/source/behavior --language java --baseline model.json --project library.qea --dry-run --json > preview.json
java -jar ea-generator.jar update library.qea preview.json --backup before.qea --json > receipt.json
java -jar ea-generator.jar rollback library.qea receipt.json --backup before-rollback.qea --json
```

Change the example source first. Run the update only if the preview contains a patch you have reviewed. Use `--review` for explicit rename, move, deletion and conflict decisions. Keep the backup and receipt. Use Bash or PowerShell 7+ to save UTF-8 JSON.

[Sync review](docs/code-to-model.md#review-identity-changes-and-conflicts) · [Updated EA 12 class](examples/jet-update-ea12.png) · [IR v2 and XMI](docs/model-intelligence.md)

## Agent and MCP

Give the assistant a model or source path, a blank template and an output path. Use `ea_analyze`, `ea_validate`, `ea_generate` and `ea_inspect` to generate and inspect a project. Preview changes with `ea_sync`. Use absolute paths. File access is scoped to the workspace.

```toml
[mcp_servers.ea_generator]
command = "java"
args = ["-jar", "/path/to/ea-generator.jar", "mcp", "--workspace", "/path/to/ea-workspace"]
```

[MCP tools](docs/mcp.md) · [CLI reference](docs/agent-cli.md) · [Python SDK](docs/python-sdk.md) · [Model format](docs/model-format.md) · [JSON Schema](src/main/resources/schema/ea-generator.schema.json)

### Migrate from Claude Code to Codex

1. Keep your existing EA Generator JAR, model JSON, and workspace. If Claude Code used a `CLAUDE.md`, transfer any project-specific instructions you need into the existing [AGENTS.md](AGENTS.md).
2. With Codex CLI installed, register the same local EA Generator MCP server. Replace the example paths with your actual absolute paths and keep the same workspace restriction as before.

   ```sh
   codex mcp add ea_generator -- java -jar "/path/to/ea-generator.jar" mcp --workspace "/path/to/ea-workspace"
   codex mcp list
   ```

3. Start `codex`, use `/mcp` to check the connection, then ask it to call `ea_capabilities` and `ea_validate` on a model JSON inside that workspace. For a first run, copy [shared-library.json](examples/shared-library.json) into the workspace. Once validation succeeds, continue the same generate, inspect, and edit workflow with Codex.

[Codex MCP setup](https://learn.chatgpt.com/docs/extend/mcp?surface=cli) · [Codex project instructions](https://learn.chatgpt.com/docs/agent-configuration/agents-md)

[Repository benchmarks](docs/repository-benchmarks.md) · [Agent performance experiments](docs/benchmark.md)

## Verification and compatibility

EA 12 opened Jet 4 EAP. EA 17 opened QEA and QEAX. EA 16 has database evidence only for SQLite. Generation checks the blank template and reads back the project before publication. Native builds remain experimental.

[Capability matrix](docs/compatibility.md) · [Client results](docs/ea090-compatibility.md) · [Technical details](docs/technical.md) · [Changelog](CHANGELOG.md) · [MIT-NC license](LICENSE) · [Third-party notices](THIRD-PARTY-NOTICES.txt)

## License

EA Generator uses [MIT-NC (MIT + No Claude, MITNC-1.0)](LICENSE). Releases through v0.9.0 remain available under [MIT](https://github.com/nz20060721/Enterprise-Architect-Generator/blob/v0.9.0/LICENSE).

- **Permissions** include use, modification, distribution and commercial use. Retain the copyright and permission notices and Section 2 when redistributing. Section 2 also applies to derivative works.
- **Anthropic exclusion** grants no rights to Anthropic, PBC, its affiliates or those acting on its behalf. Do not supply or sublicense the work to excluded parties. The exclusion covers Claude, Claude Code, ClaudeBot and related training and evaluation systems. Text and data mining rights are expressly reserved.
- **Third-party dependencies** retain their own licenses. See [third-party notices](THIRD-PARTY-NOTICES.txt).

See [LICENSE](LICENSE) for the full terms and [MITNC-1.0](https://github.com/the-shop/mitnc/blob/main/versions/MITNC-1.0/LICENSE) for the original text.
