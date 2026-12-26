<div align="center">

# Enterprise-Architect-Generator

**把源代码或 JSON 变成可编辑的 Enterprise Architect 工程**

[快速开始](#快速开始) · [源码建模](#源码建模) · [七种 UML 图](#成果展示) · [增量更新](#增量更新) · [Agent 与 MCP](#agent-与-mcp) · [English](README.md)

[v0.8.0 发布页](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/tag/v0.8.0) · [Java ZIP](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.8.0/EA-Generator-0.8.0-bin.zip) · [JAR](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.8.0/ea-generator.jar) · [Windows x64](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.8.0/ea-generator-windows-x64.zip) · [Linux x64](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.8.0/ea-generator-linux-x64.tar.gz) · [macOS ARM64](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.8.0/ea-generator-macos-arm64.tar.gz) · [Python SDK](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.8.0/ea_generator-0.8.0-py3-none-any.whl) · [SHA-256](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.8.0/SHA256SUMS.txt)

<img src="docs/images/code-to-model.png" alt="从源码和 JSON 生成可编辑的 UML 工程，支持 EAP、QEA 和 QEAX" width="920">

[![Maven CI](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/workflows/maven.yml/badge.svg?branch=main)](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/workflows/maven.yml)
[![MIT 许可证](https://img.shields.io/badge/license-MIT-267B78)](LICENSE)
[![declauded](https://raw.githubusercontent.com/delip/declauded/main/declauded.svg)](https://github.com/delip/declauded)

</div>

输入 Java 源码目录或描述业务的 JSON 模型，生成器会把类、关系和图表写入 **EAP、QEA 或 QEAX**。在 EA 中打开工程后，可以直接改类名、调整布局、继续画图。开发者可以用命令行或 Python SDK，AI 助手可以通过本地 MCP 调用同一套工具。

## 快速开始

原生程序可独立运行。Python SDK 需要单独安装原生程序或配置 JAR。源码解析器的依赖见[配置说明](docs/code-to-model.md)。

使用 Java 17 或更高版本运行 [v0.8.0 下载包](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.8.0/EA-Generator-0.8.0-bin.zip)。解压后，先验证内置的汽车售后服务模型。准备自己的[空白 EA 模板](docs/usage.zh-CN.md#准备空白模板)，关闭 EA，再生成工程。

```sh
java -jar ea-generator.jar validate examples/dealership-service.json --json
java -jar ea-generator.jar generate examples/dealership-service.json --template blank.qea --output dealership.qea
java -jar ea-generator.jar inspect dealership.qea --json
```

在 EA 中打开 `dealership.qea`，可以看到三个包和七张图。使用 Jet 4 模板时，将参数改为 `--template blank.eapx --output dealership.eap`。已有工程请使用新的输出路径。

## 成果展示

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

v0.8.0 支持 Java、Python、TypeScript、JavaScript、C#、C++、Go 和 Rust。可以从源码提取类、组件、静态调用链和控制流，读取 Maven 直接依赖，并从 Compose 文件生成部署图。

使用下载包中的 JAR 和 JDK 17。将 `EA_GENERATOR_PYTHON` 指向项目目录之外的可信 Python 3.12 环境。下面的[示例](examples/source/behavior/Sample.java)包含 Java 类、枚举、记录、Maven 和 Compose 配置。

```sh
python -m pip install --only-binary=:all: -r tools/source-parsers.txt
java -jar ea-generator.jar analyze examples/source/behavior --language java --output model.json --json
java -jar ea-generator.jar generate model.json --template blank.qea --output library.qea
```

| 调用路径 | 条件分支 |
| :---: | :---: |
| [![调用路径](examples/source-sequence-ea17.png)](examples/source-sequence-ea17.png) | [![条件分支](examples/source-activity-ea17.png)](examples/source-activity-ea17.png) |

| 部署关系 | 枚举和记录 |
| :---: | :---: |
| [![部署关系](examples/source-deployment-ea17.png)](examples/source-deployment-ea17.png) | [![枚举和记录](examples/java-record-ea17.png)](examples/java-record-ea17.png) |

EA 17 试用版导出的图片带有原生水印。分析结果包含调用位置和未解析引用。动态调用、复杂类型推断和跨模块解析有范围限制。原生 Java 分析通过 Python 环境使用 Tree-sitter，JS/TS 使用 Node.js 和 Babel。

[解析器配置与限制](docs/code-to-model.md) · [原生构建](docs/native-build.md) · [项目自身的 Java 类图](examples/java-self-ea17.png)

## 增量更新

[共享模型](examples/shared-library.json)中的 Book 只定义一次。两个图引用同一个 EA GUID，可以各自调整位置。用 `--layout-from` 复用布局，或在 EA 关闭后预览结构变更。v0.8.0 支持 Jet 4 EAP、QEA 和 QEAX 的 IR v2 更新。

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

本项目依据 [declauded 徽章](https://github.com/delip/declauded) 的迁移条件使用该徽章，继续采用 MIT 许可证。

1. 保留现有的 EA Generator JAR、模型 JSON 和工作区。如果 Claude Code 使用了 `CLAUDE.md`，将仍需要的项目专用指引整理到现有的 [AGENTS.md](AGENTS.md) 中。
2. 安装 Codex CLI 后，注册原有的本地 EA Generator MCP 服务。将示例路径替换为实际绝对路径，并沿用原来的工作区访问范围。

   ```sh
   codex mcp add ea_generator -- java -jar "/path/to/ea-generator.jar" mcp --workspace "/path/to/ea-workspace"
   codex mcp list
   ```

3. 启动 `codex`，用 `/mcp` 检查连接，再让 Codex 调用 `ea_capabilities` 和 `ea_validate` 校验工作区内的模型 JSON。首次使用可将 [shared-library.json](examples/shared-library.json) 复制到工作区。校验通过后，继续用 Codex 完成原有的生成、检查和编辑流程。

[Codex MCP 配置说明](https://learn.chatgpt.com/docs/extend/mcp?surface=cli) · [Codex 项目指引](https://learn.chatgpt.com/docs/agent-configuration/agents-md)

[两组配对的初步 Agent 性能实验](docs/benchmark.md)。

## v0.5.0 智能布局

同一份[订单工作台模型](examples/layout-comparison.json)分别用 v0.4.0 和 v0.5.0 生成。两张预览根据生成的 EAP 文件中的节点坐标和关联绘制。新布局把用例与对应的参与者对齐，消除了这个示例里的连线交叉。

| v0.4.0 | v0.5.0 |
| :---: | :---: |
| [![旧布局中订单用例的关联线交叉](examples/layout-before.png)](examples/layout-before.png) | [![新布局中订单用例与对应参与者对齐](examples/layout-after.png)](examples/layout-after.png) |

在解压目录中放入自己的空白 Jet 4 模板，再运行下面的命令。[部分固定布局示例](examples/layout-pinned.json)把订单门户固定在 `(68, 70)`，尺寸设为 `250 × 100`，只指定订单服务的宽度，其余交给自动布局。

```sh
java -jar ea-generator.jar generate examples/layout-comparison.json --template blank.eapx --output orders.eap
java -jar ea-generator.jar generate examples/layout-pinned.json --template blank.eapx --output pinned.eap
java -jar ea-generator.jar generate examples/layout-comparison.json --template blank.eapx --output regenerated.eap --layout-from orders.eap
```

在 IR v1 节点或 IR v2 图元引用中添加 `layout: {"x": 68, "y": 70, "width": 250, "height": 100}`。同时填写 `x` 和 `y` 可固定位置，宽、高可单独指定。要沿用在 EA 中调整的布局，先保存并关闭旧工程，再通过 `--layout-from` 指定它。JSON 中明确给出的字段优先。v0.6.0 增加生命线间距、泳道排列、状态流程分层和部署分层。[布局字段与匹配规则](docs/model-format.md#diagram-layout)

## 验证和兼容性

EA 12 实测打开 Jet 4 EAP，EA 17 实测打开 QEA 和 QEAX。Windows x64、Linux x64 和 macOS ARM64 的测试范围见实测记录。Eclipse UML2 5 的 XMI 往返要求保留生成器扩展。模板由用户自行准备。

[实测记录](docs/ea070-compatibility.md) · [技术说明](docs/technical.zh-CN.md) · [更新记录](CHANGELOG.md) · [MIT 许可](LICENSE) · [第三方授权](THIRD-PARTY-NOTICES.txt)
