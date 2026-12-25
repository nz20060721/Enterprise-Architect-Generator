<div align="center">

# Enterprise-Architect-Generator

**Agent First. From Source Code to Native Models.**

构建共享 UML 模型，在多张图中展示并增量维护，也可以让 Agent 通过 MCP 跑完整流程。

[最新发布 v0.6.0](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/tag/v0.6.0) · [成果展示](#成果展示) · [快速开始](#快速开始) · [v0.6.0 智能模型](#v060-智能模型) · [Agent CLI 和 MCP](#agent-cli-和-mcp) · [English](README.md)

[![Maven CI](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/workflows/maven.yml/badge.svg?branch=main)](https://github.com/nz20060721/Enterprise-Architect-Generator/actions/workflows/maven.yml)
[![MIT 许可证](https://img.shields.io/badge/license-MIT-267B78)](LICENSE)
[![declauded](https://raw.githubusercontent.com/delip/declauded/main/declauded.svg)](https://github.com/delip/declauded)

</div>

## v0.7.0 Code to Model（开发版）

静态分析源代码生成共享 IR v2 类图、模块/组件图，再使用自己的合法空白模板直接生成 `.eap`、`.qea`、`.qeax`，不执行被分析代码。

```sh
mvn clean verify
java -jar target/ea-generator.jar analyze examples/source/python --language python --output model.json --json
java -jar target/ea-generator.jar generate model.json --template blank.eapx --output library.eap
```

```python
from ea_generator import Engine, Project

engine = Engine(jar="/absolute/path/to/ea-generator.jar")
project = Project.from_source("./src", language="python", engine=engine)
project.generate(template="blank.eapx", output="system.eap")
```

| 语言 | 解析器 | 源码图表 |
| --- | --- | --- |
| Java | JDK javac AST（JAR） | 类图、组件图 |
| Python | CPython AST | 类图、组件图 |
| TypeScript / JavaScript | 可信固定版本 Babel + Node.js | 类图、组件图 |

无法静态确定的类型、导入和动态调用不虚构关系。SDK 优先调用已安装的 Native Image 程序，JAR 回退明确需要 JVM。实验性 Windows x64、Linux x64 和 macOS ARM64 Native Image 已通过无 Java PATH 的数据库及 SDK CI 验证，未正式发布稳定版。详见[实际验证矩阵](docs/ea070-compatibility.md)、[源码分析与增量同步](docs/code-to-model.md)、[Python SDK](docs/python-sdk.md)、[Native Image 构建](docs/native-build.md)。最新正式发布仍为 v0.6.0。

**真实客户端实测：** Python 源码生成的 EAP（EA 12.0.0.1209）、QEA 和 QEAX（EA 17.2.0.1721）均完成打开工程、激活类图和组件图、编辑中文名称及布局、保存重开验证。EA 12 的可选 PNG 导出调用曾阻塞，因此最终验收跳过该项。详见[实测记录](docs/ea070-compatibility.md#real-client-acceptance)。

## 成果展示

![在 Enterprise Architect 12 中渲染的汽车经销服务组件图，展示服务及其接口](examples/dealership-service-components.png)

*在 EA 12 中渲染的可编辑组件图。同一份[汽车经销服务 JSON](examples/dealership-service.json)包含这张组件图和另外六张图，可一次生成到同一工程。*

| 用例图 | 类图 |
| :---: | :---: |
| [![EA 12 中的汽车经销服务用例图](examples/dealership-service-use-cases.png)](examples/dealership-service-use-cases.png) | [![EA 12 中的汽车经销服务类图](examples/dealership-service-class-diagram.png)](examples/dealership-service-class-diagram.png) |
| [参与者与业务交互](examples/dealership-service-use-cases.json) | [类的属性、操作与关联](examples/dealership-service-class-diagram.json) |

### 同一套业务的四种新视图

下面四张预览都根据[同一份七图 JSON 模型](examples/dealership-service.json)绘制。点击图片可以查看原尺寸。

| 时序图 · 预约车辆服务 | 活动图 · 授权并完成维修 |
| :---: | :---: |
| [![车主发起预约，门户和服务平台查询经销系统并确认](examples/dealership-service-sequence.png)](examples/dealership-service-sequence.png) | [![服务顾问和技师在两个泳道协作，并按车主是否授权分支](examples/dealership-service-activity.png)](examples/dealership-service-activity.png) |
| 提交请求 → 预留维修工位 → 确认预约 | 接车 → 检查 → 授权或拒绝 → 交车 |

| 状态机图 · 维修工单生命周期 | 部署图 · 经销服务运行环境 |
| :---: | :---: |
| [![维修工单状态包括取消、质检和返工路径](examples/dealership-service-state-machine.png)](examples/dealership-service-state-machine.png) | [![服务 JAR 部署到 JVM，连接终端和后台服务器](examples/dealership-service-deployment.png)](examples/dealership-service-deployment.png) |
| 建单 → 授权 → 维修 → 质检，包含返工和取消路径 | 车主与顾问终端 → 经销服务 JVM → 管理和库存服务器 |

七张图分在同一原生工程的三个包中。已在 EA 12.0.1209 中逐张打开生成的 `.eap`，并用 CLI 确认生成的 `.qea` 和 `.qeax` 都包含七张图。

## 你可以用它做什么

| 我想做的事 | EA Generator 能交付什么 |
| --- | --- |
| 把需求建成 UML 模型 | 生成 `.eap`、`.qea` 或 `.qeax` 原生工程。支持七种 UML 图、IR v2 共享元素和嵌套包。 |
| 控制节点摆放 | 七种图都支持自动排布、固定坐标、自定义尺寸，以及沿用已有工程的节点位置和尺寸。 |
| 读懂一个已有 EA 工程 | 用 `inspect` 只读查看图清单和统计，用 `export` 导出可读表的原始快照，或用 `export --ir` 取得可移植的模型 JSON。 |
| 审查模型变更 | 比较两个工程、快照或模型文件。把输入 JSON 放入 Git，就能像审代码一样审模型差异。 |
| 安全地修改模型 | 对 QEA/QEAX 结构变更先预览，再带备份、修订检查和事务写入，必要时用回执撤销。 |
| 与其他工具交换结构 UML | 导入导出 XMI 2.5.1，覆盖文档定义的用例、类、组件和部署模型子集。 |
| 把建模流程交给 Agent | 用返回结构化结果和错误的 CLI，或通过本地 MCP Server 调用 12 个工具，包括模型查询和布局检查。 |

## 快速开始

1. 安装 Java 17 或更高版本，解压 [v0.6.0 可运行 ZIP](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/download/v0.6.0/EA-Generator-0.6.0-bin.zip)，在解压目录运行下面的命令。
2. 先校验内置的汽车经销服务模型。这一步只需要 Java。

   ```sh
   java -jar ea-generator.jar validate examples/dealership-service.json --json
   ```

3. 放入你自己取得、已关闭且兼容的[空白 EA 模板](docs/usage.zh-CN.md#准备空白模板)。下面以 Jet 4 模板为例。工具会生成新文件并保留原模板。

   ```sh
   java -jar ea-generator.jar generate examples/dealership-service.json --template blank.eapx --output dealership.eap
   java -jar ea-generator.jar inspect dealership.eap --json
   ```

4. 用 Enterprise Architect 打开 `dealership.eap`，在 **Service Workflow**、**Domain Model** 和 **Integration Architecture** 三个包里就能找到并编辑七张图。生成 SQLite 工程时，换成兼容的 `.qea` 或 `.qeax` 空白模板，并使用对应的 SQLite 输出扩展名。

从源码构建 v0.6.0 时，用 JDK 17 和 Maven 执行 `mvn clean verify`，并使用 `target/ea-generator.jar`。下方标注的新功能需要 v0.6.0。[示例](examples) · [JSON Schema](src/main/resources/schema/ea-generator.schema.json) · [模型格式](docs/model-format.md)

## v0.6.0 智能模型

[共享图书馆示例](examples/shared-library.json)只定义一次 Book。领域图和服务图引用同一个 EA GUID，各自管理位置和尺寸。修改 Book 的名字，两张图都会显示新名称。服务包嵌套在领域包下。

| 领域图 | 服务图 |
| :---: | :---: |
| [![EA 17 重开领域图](docs/ea060-evidence/shared-domain-ea17.png)](docs/ea060-evidence/shared-domain-ea17.png) | [![EA 17 重开跨包服务图](docs/ea060-evidence/shared-service-ea17.png)](docs/ea060-evidence/shared-service-ea17.png) |

*EA 17 在共享 Book 改名及其中一个图元位置修改后，重开工程导出的实际图。*

```sh
java -jar ea-generator.jar generate examples/shared-library.json --template blank.qea --output library.qea
java -jar ea-generator.jar query library.qea --json
java -jar ea-generator.jar check library.qea --json
```

使用 `--ir-v2` 导出共享模型 JSON，编辑后继续使用 diff、update 和 rollback 流程应用结构化补丁。[IR v2 与迁移](docs/model-intelligence.md) · [嵌套 UML 示例](examples/nested-behavior.json)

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

## 预览已有工程的修改

假设 `order.qea` 是订单工程，`desired.json` 给 Customer 元素新增备注 `Customer places an order.`。先导出当前模型，把修改后的副本另存为 `desired.json`，再比较和预览。用 Bash 或 PowerShell 7 及以上运行下面的命令，确保导出的 JSON 使用 UTF-8。

```sh
java -jar ea-generator.jar export order.qea --ir > current.json
java -jar ea-generator.jar diff order.qea desired.json --json > changes.json
java -jar ea-generator.jar update order.qea changes.json --dry-run --json
```

实测中，预览返回 `dryRun: true`，字段是 `notes`，旧值是 `null`，新值是 `Customer places an order.`。预览前后的 QEA 文件逐字节一致。确认后可以用 `--backup` 应用符合条件的补丁，并保留回执供 `rollback` 使用。提交事务前会检查工程修订和字段旧值。[更新与回滚命令](docs/agent-cli.md#transactional-update)

## Agent CLI 和 MCP

给 Agent 模型需求、空白模板和输出路径。常用调用顺序是 `capabilities` → `validate` → `generate` → `inspect`。通过 `--json`，Agent 能直接读取输出路径和图清单，校验失败时也能定位有问题的字段。[CLI 接口和错误码](docs/agent-cli.md)

在 Codex 等本地 MCP 客户端中，用绝对路径配置 JAR 和项目工作区。

```toml
[mcp_servers.ea_generator]
command = "java"
args = ["-jar", "/path/to/ea-generator.jar", "mcp", "--workspace", "/path/to/ea-workspace"]
```

生成工程时，Agent 可以调用 `ea_validate`、`ea_generate` 和 `ea_inspect`。审查已有工程时，可以用 `ea_export`、`ea_diff` 和 `ea_update` 导出、比较并预览符合条件的更新。工具只访问配置的工作区。[工具参数和配置](docs/mcp.md)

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

## 兼容性与限制

| 工程格式 | 支持的操作 | 验证情况 |
| --- | --- | --- |
| Jet 4 `.eap` | 生成、检查、导出、对比、查询、验证 | **Verified（客户端实测）**。EA 12.0.1209（32 位，Build 1209）共享元素编辑、保存和重开。 |
| SQLite `.qea` | 生成、检查、导出、对比、查询、验证、更新、回滚 | **Verified**。EA 17.2.0.1721（64 位，Build 1721）本地 QEA，包括一项增量修改场景。其余结构修改和回滚为 **Database-tested（数据库级验证）**。 |
| SQLite `.qeax` | 生成、检查、导出、对比、查询、验证、更新、回滚 | **Verified**。同一 EA 版本单独验证，包括一项增量修改场景。其余结构修改和回滚为 **Database-tested**。 |

v0.6.0 的共享模型在三种客户端与格式组合中重开后，保留了同一 GUID、中文名称和独立矩形。最终构建也在三种格式中逐一打开并保存了经销服务七张图。之前 EA 17 实测记录了保存用例图时的比例宽度调整。其他 EA 16/17 构建及网络共享 QEAX 的并发访问仍为 **Unverified（未实测）**。[以前的 EA 17 验证报告](docs/ea17-compatibility.md)

生成工程需要自行准备空白模板。v0.6.0 支持 QEA/QEAX 的 IR v2 子集结构编辑，删除操作需要明确许可。已有 Jet 工程增量写入仍未支持。[XMI 约定](docs/model-intelligence.md#xmi)覆盖结构子集。行为图及超出此子集的 EA 原生结构需要使用 EA 工程或原始快照。[v0.6.0 兼容性测试报告](docs/ea060-compatibility.md)记录操作级证据和限制。

后续计划包括时序组合片段、活动图异常处理、组件专用接口以及第三方 XMI 互换验证。[技术细节](docs/technical.zh-CN.md) · [发布说明](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/tag/v0.6.0) · [第三方授权](THIRD-PARTY-NOTICES.txt)
