<div align="center">

# Enterprise-Architect-Generator

**v0.10.0 开发版 · 原生可编辑工程 + 独立 UML 渲染**

无需安装 EA 即可从 JSON、IR 和已有工程生成 SVG，或用 `render-check --json` 检查布局。使用 [CLI、MCP 和 Python SDK](docs/rendering.md) 访问同一引擎。下方 v0.9.0 下载包不包含新命令。

<img src="docs/rendered/sequence.svg" width="680" alt="Book a service appointment">

**把源代码或 JSON 变成可编辑的 Enterprise Architect 工程**

[快速开始](#快速开始) · [源码建模](#源码建模) · [七种 UML 图](#成果展示) · [增量更新](#增量更新) · [Agent 与 MCP](#agent-与-mcp) · [English](README.md)

[v0.9.0 发布页](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/tag/v0.9.0) · [Java ZIP](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.9.0/EA-Generator-0.9.0-bin.zip) · [JAR](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.9.0/ea-generator.jar) · [Windows x64](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.9.0/ea-generator-windows-x64.zip) · [Linux x64](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.9.0/ea-generator-linux-x64.tar.gz) · [macOS ARM64](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.9.0/ea-generator-macos-arm64.tar.gz) · [Python SDK](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.9.0/ea_generator-0.9.0-py3-none-any.whl) · [SHA-256](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.9.0/SHA256SUMS.txt)

<img src="docs/images/code-to-model.png" alt="从源码和 JSON 生成可编辑的 UML 工程，支持 EAP、QEA 和 QEAX" width="920">

[![Maven CI](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/workflows/maven.yml/badge.svg?branch=main)](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/workflows/maven.yml)
[![MIT-NC 许可证](https://img.shields.io/badge/license-MIT--NC-267B78)](LICENSE)

</div>

输入 Java 源码目录或描述业务的 JSON 模型，生成器会把类、关系和图表写入 **EAP、QEA 或 QEAX**。在 EA 中打开工程后，可以直接改类名、调整布局、继续画图。开发者可以用命令行或 Python SDK，AI 助手可以通过本地 MCP 调用同一套工具。

## 快速开始

原生程序可独立运行。Python SDK 需要单独安装原生程序或配置 JAR。源码解析器的依赖见[配置说明](docs/code-to-model.md)。

使用 Java 17 或更高版本运行 [v0.9.0 下载包](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.9.0/EA-Generator-0.9.0-bin.zip)。解压后，先验证内置的汽车售后服务模型。准备自己的[空白 EA 模板](docs/usage.zh-CN.md#准备空白模板)，关闭 EA，再生成工程。

```sh
java -jar ea-generator.jar validate examples/dealership-service.json --json
java -jar ea-generator.jar generate examples/dealership-service.json --template blank.qea --output dealership.qea
java -jar ea-generator.jar inspect dealership.qea --json
```

在 EA 中打开 `dealership.qea`，可以看到三个包和七张图。使用 Jet 4 模板时，将参数改为 `--template blank.eapx --output dealership.eap`。已有工程请使用新的输出路径。

## 成果展示

### 独立渲染 · 实际 SVG 输出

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

[汽车售后服务模型](examples/dealership-service.json)用七张图描述同一套业务。点击图片查看原图。以下是 EA 12 中的实际效果。

| 用例 · 谁参与维修 | 类图 · 订单和车辆 |
| :---: | :---: |
| [![用例 · 谁参与维修](examples/dealership-service-use-cases.png)](examples/dealership-service-use-cases.png) | [![类图 · 订单和车辆](examples/dealership-service-class-diagram.png)](examples/dealership-service-class-diagram.png) |

| 时序 · 预约工位 | 活动 · 审批与维修 |
| :---: | :---: |
| [![时序 · 预约工位](examples/dealership-service-sequence.png)](examples/dealership-service-sequence.png) | [![活动 · 审批与维修](examples/dealership-service-activity.png)](examples/dealership-service-activity.png) |

| 状态机 · 维修单流转 | 部署 · 客户端与服务器 |
| :---: | :---: |
| [![状态机 · 维修单流转](examples/dealership-service-state-machine.png)](examples/dealership-service-state-machine.png) | [![部署 · 客户端与服务器](examples/dealership-service-deployment.png)](examples/dealership-service-deployment.png) |

[第七张图 · 组件与接口](examples/dealership-service-components.png) · [单图 JSON 示例](examples/dealership-service-components.json)

[![EA 12 中的组件与接口](examples/dealership-service-components.png)](examples/dealership-service-components.png)

## 源码建模

v0.9.0 优先验证 Java、Python 和 TypeScript。用 `capabilities --json` 查看当前后端和解析器的可用性。静态分析会报告无法解析的调用和类型。

使用下载包中的 JAR 和 JDK 17。将 `EA_GENERATOR_PYTHON` 指向项目目录之外的可信 Python 3.12 环境。下面的[示例](examples/source/behavior/Sample.java)包含 Java 类、枚举、记录、Maven 和 Compose 配置。

```sh
python -m pip install --only-binary=:all: -r tools/source-parsers.txt
java -jar ea-generator.jar analyze examples/source/behavior --language java --output model.json --json
java -jar ea-generator.jar generate model.json --template blank.qea --output library.qea
```

<table>
  <tr>
    <th align="center">调用路径</th>
    <th align="center">条件分支</th>
    <th align="center">枚举和记录</th>
  </tr>
  <tr>
    <td align="center"><a href="examples/source-sequence-ea17.png"><img src="examples/source-sequence-ea17.png" alt="调用路径" width="320"></a></td>
    <td align="center"><a href="examples/source-activity-ea17.png"><img src="examples/source-activity-ea17.png" alt="条件分支" width="258"></a></td>
    <td align="center" rowspan="3"><a href="examples/java-record-ea17.png"><img src="examples/java-record-ea17.png" alt="枚举和记录" width="205"></a></td>
  </tr>
  <tr>
    <th align="center" colspan="2">部署关系</th>
  </tr>
  <tr>
    <td align="center" colspan="2"><a href="examples/source-deployment-ea17.png"><img src="examples/source-deployment-ea17.png" alt="部署关系" width="578"></a></td>
  </tr>
</table>

EA 17 试用版导出的图片带有原生水印。分析结果包含调用位置和未解析引用。动态调用、复杂类型推断和跨模块解析有范围限制。原生 Java 分析通过 Python 环境使用 Tree-sitter，JS/TS 使用 Node.js 和 Babel。

[解析器配置与限制](docs/code-to-model.md) · [原生构建](docs/native-build.md) · [项目自身的 Java 类图](examples/java-self-ea17.png)

## 增量更新

[共享模型](examples/shared-library.json)中的 Book 只定义一次。两个图引用同一个 EA GUID，可以各自调整位置。用 `--layout-from` 复用布局，或在 EA 关闭后预览结构变更。v0.9.0 支持 Jet 4 EAP、QEA 和 QEAX 的 IR v2 更新。

```sh
java -jar ea-generator.jar sync examples/source/behavior --language java --baseline model.json --project library.qea --dry-run --json > preview.json
java -jar ea-generator.jar update library.qea preview.json --backup before.qea --json > receipt.json
java -jar ea-generator.jar rollback library.qea receipt.json --backup before-rollback.qea --json
```

修改示例源码后先预览。只有预览包含补丁时才执行更新。改名、移动、删除和冲突通过 `--review` 明确处理。保留备份和回执。用 Bash 或 PowerShell 7+ 保存 UTF-8 JSON。

[同步审查](docs/code-to-model.md#review-identity-changes-and-conflicts) · [EA 12 更新后的类图](examples/jet-update-ea12.png) · [IR v2 和 XMI](docs/model-intelligence.md)

## Agent 与 MCP

给助手提供模型或源码路径、空白模板和输出路径。通过 `ea_analyze`、`ea_validate`、`ea_generate` 和 `ea_inspect` 生成并检查工程。用 `ea_sync` 预览变更。以下配置使用绝对路径，文件访问限于工作区。

```toml
[mcp_servers.ea_generator]
command = "java"
args = ["-jar", "/path/to/ea-generator.jar", "mcp", "--workspace", "/path/to/ea-workspace"]
```

[MCP 工具](docs/mcp.md) · [CLI 参数](docs/agent-cli.md) · [Python SDK](docs/python-sdk.md) · [模型格式](docs/model-format.md) · [JSON Schema](src/main/resources/schema/ea-generator.schema.json)

### 从 Claude Code 迁移到 Codex

1. 保留现有的 EA Generator JAR、模型 JSON 和工作区。如果 Claude Code 使用了 `CLAUDE.md`，将仍需要的项目专用指引整理到现有的 [AGENTS.md](AGENTS.md) 中。
2. 安装 Codex CLI 后，注册原有的本地 EA Generator MCP 服务。将示例路径替换为实际绝对路径，并沿用原来的工作区访问范围。

   ```sh
   codex mcp add ea_generator -- java -jar "/path/to/ea-generator.jar" mcp --workspace "/path/to/ea-workspace"
   codex mcp list
   ```

3. 启动 `codex`，用 `/mcp` 检查连接，再让 Codex 调用 `ea_capabilities` 和 `ea_validate` 校验工作区内的模型 JSON。首次使用可将 [shared-library.json](examples/shared-library.json) 复制到工作区。校验通过后，继续用 Codex 完成原有的生成、检查和编辑流程。

[Codex MCP 配置说明](https://learn.chatgpt.com/docs/extend/mcp?surface=cli) · [Codex 项目指引](https://learn.chatgpt.com/docs/agent-configuration/agents-md)

[真实仓库基准](docs/repository-benchmarks.md) · [Agent 性能实验](docs/benchmark.md)

## 验证和兼容性

EA 12 实测打开 Jet 4 EAP，EA 17 实测打开 QEA 和 QEAX。EA 16 的 SQLite 工程仅通过数据库测试。生成前检查空白模板，写入后重新读取工程并核对模型。原生程序保留实验性标记。

[能力矩阵](docs/compatibility.md) · [实测记录](docs/ea090-compatibility.md) · [技术说明](docs/technical.zh-CN.md) · [更新记录](CHANGELOG.md) · [MIT-NC 许可](LICENSE) · [第三方授权](THIRD-PARTY-NOTICES.txt)

## 许可证

EA Generator 采用 [MIT-NC（MIT + No Claude，MITNC-1.0）](LICENSE)。v0.9.0 及更早版本仍按 [MIT](https://github.com/nz20060721/Enterprise-Architect-Generator/blob/v0.9.0/LICENSE) 授权。

- **一般授权**：允许使用、修改、分发和商用。分发时须保留版权声明、许可声明和第 2 条限制，衍生作品也须遵守该限制。
- **Anthropic 除外**：不向 Anthropic, PBC、其关联方及代表其行事的人员等授予许可。不得向被排除方提供本项目或转授许可。限制涵盖 Claude、Claude Code、ClaudeBot 以及相关训练和评测系统，并明确保留文本与数据挖掘权利。
- **第三方依赖**：各自的许可证继续有效，详见[第三方声明](THIRD-PARTY-NOTICES.txt)。

完整条款见 [LICENSE](LICENSE)，协议原文见 [MITNC-1.0](https://github.com/the-shop/mitnc/blob/main/versions/MITNC-1.0/LICENSE)。
