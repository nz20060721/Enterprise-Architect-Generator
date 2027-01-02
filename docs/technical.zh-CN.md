# 兼容性与技术说明

[项目首页](../README.zh-CN.md) · [English](technical.md)

## 源码建模与验证

当前源码支持 Jet 4 的 IR v2 副本校验、原子替换和回滚。另有 Windows 原生 Java 分析、EA 12 PNG 导出、EA 17 自分析和 Eclipse UML2 互换实测。详见[验证记录](ea070-compatibility.md)。

## v0.6.0 智能模型

IR v2 每个定义对应一个原生图元，支持嵌套包及独立图元引用。结构增量编辑使用与生成相同的映射，并在 SQLite 写事务内比较完整快照。详见[架构、迁移与限制](model-intelligence.md)和[真实客户端验证](ea060-compatibility.md)。

## EA 17 客户端实测

Enterprise Architect 17.2.0.1721（64 位，Build 1721）分别打开了独立生成的本地 QEA 和 QEAX 工程。两种格式均通过七图激活、中文示例编辑和重开检查。SQLite 事务功能的自动化覆盖见下文。[测试细节、限制与截图](ea17-compatibility.md)

## v0.5.0 布局验证

用 EA 12.0.1209 打开生成的 Jet 4 经销服务工程，逐张激活七种 UML 图。在另一份订单工作台工程中，客户端读到订单门户的固定矩形为 `(68, 70, 250, 100)`。在 EA 中移动并缩放一个组件，保存、关闭后重新打开，编辑仍然存在。用 `--layout-from` 生成新 EAP 时，沿用了编辑后的组件矩形，同时应用了 JSON 中明确指定的门户矩形。[固定布局示例](../examples/layout-pinned.json)

EAP、QEA、QEAX 的自动化回归覆盖精确定位、避让固定节点、连线模式写入和布局复用。[布局规则](model-format.md#diagram-layout) · [Sparx DiagramLink 参考](https://www.sparxsystems.com/enterprise_architect_user_guide/17.1/add-ins___scripting/diagramlinks.html)

## v0.4.0 验证

EA 12.0.1209 打开了 [订单履约示例](../examples/order-fulfilment.json) 的 Jet 4 工程。通过公开自动化接口打开时序图、活动图、状态机图和部署图，分别读到 3、10、4 和 4 个图元位置。修改四张图的名称、保存并重开后，名称、类型和图元数量保持一致。README 中还保留了先前通过 EA 12 导出的示例图。

合成回归覆盖 EAP、QEA、QEAX 的七种图、反向读取、按稳定 ID 比较、XMI 往返、MCP 标准输入输出和更新冲突。SQLite 测试核对 WAL、未知二进制列、更新前完整备份，以及数据库拒绝单项修改后整笔事务回滚。

详细的 IR、快照、XMI 范围见[模型格式](model-format.md)，更新与回滚见 [CLI 文档](agent-cli.md#transactional-update)。


## v0.3.0 工程生成

`ModelInput` 校验 IR v1 或旧版用例图 JSON，并转成统一的 `UmlModel`。两个后端共用 `EaModelWriter` 写入模型根、子包和图表。Jet 后端通过 Jackcess 写入模板副本。SQLite 后端对用户提供的空白模板创建快照，在事务中写入，并通过 `quick_check` 后输出单文件工程。两个后端均在写入完成后发布到新路径，保留源模板。

SQLite 后端沿用 Jet 版的模型字段，并参考 Sparx 公开的 EA 存储格式和模型表说明。Sparx 提供空白 SQLite 模板，并公开包和图元在数据库中的映射关系。[文件型工程](https://sparxsystems.com/enterprise_architect_user_guide/17.2/the_model_repository/createamodeloverview.html) · [Sparx 空白模板](https://sparxsystems.com/resources/repositories/) · [Package 类](https://sparxsystems.com/enterprise_architect_user_guide/17.2/add-ins___scripting/package_2.html) · [Diagram 包](https://sparxsystems.com/enterprise_architect_user_guide/17.1/add-ins___scripting/diagram.html)

[自建测试库](../src/test/resources/synthetic-ea.sql) 包含六张核心模型表、三张类成员表及一条自建参考记录。自动化测试检查 SQLite 完整性、模板参考数据、模型层级、关系端点、图元位置引用、输出冲突及写入失败后的清理。用于 EA 的项目须基于包含参考数据的完整空白模板。

**客户端验证。** 使用 Schema 1220 空白 Jet 4.0 模板生成[混合图书馆示例](../examples/library-project.json)。通过 EA 12.0.1209 的自动化接口打开后读到两个包和三张图，核对了组件关系类型、类成员和关联多重度，并确认组件名称与位置的修改在重开工程后保留。[组件图](../examples/component-ea12.png)由该客户端实际导出。

## Alpha 版范围（历史）

EA Generator 0.1.0 Alpha 使用 Java 17 和 Jackcess 5.0.0，根据 UTF-8 JSON 和兼容的空白 EABase 模板生成 Jet 4.0 `.eap`。每份输入生成一个模型根、一个包和一张 UML 用例图。该预览版本支持上述工程格式和图类型。[Alpha 发布说明](https://github.com/nz20060721/Enterprise-Architect-Generator/releases/tag/v0.1.0-alpha)

生成器在模板的临时副本上写入，成功后才将副本移到指定的输出路径。原始模板保留。生成过程无需 EA 客户端或其自动化接口。[生成器源码](../src/main/java/io/eagenerator/EapGenerator.java)

## Alpha 版客户端实测

下表记录项目作者对 Alpha 版的验证。实测使用的 EA 客户端版本为 **Enterprise Architect 12.0.1209**。

| 文件 | Jackcess 检测结果 | 实测表现 |
| --- | --- | --- |
| EA 12.0.1209 附带的 `EABase.eap` 和 `EAExample.eap` | `V1997 [VERSION_3]` | 两份文件均可读取。尝试在空白模板副本中修改根包名称时，Jackcess 拒绝写入。 |
| Alpha 版测试所用的 Schema 1220 Jet 4.0 空白模板 | `V2000 [VERSION_4]` | 能写入并重新读取，含中文名称。 |
| 用 [`examples/library.json`](../examples/library.json) 生成的图书借阅工程 | `V2000 [VERSION_4]` | 启用 Jet 4.0 后，作者在 EA 12.0.1209 中验证了打开、编辑、保存和重新打开。 |

Jackcess 对 Access 97 数据库提供只读支持。Sparx 说明了 EA 12.1 及更早版本启用 Jet 4.0 和重启客户端的步骤。[Jackcess 格式支持](https://jackcess.sourceforge.io/faq.html) · [Sparx Jet 4.0 设置](https://sparxsystems.com/support/faq/modelingfaq.html)

### 模板 SHA-256

以下是 **Alpha 版实测所用模板文件**的 SHA-256。

```text
EFD3F7EF3997DE7041CD53CDCFF69DCC91B05E6FECF752926ECCA7B0F1AFBD0F
```

其他兼容的空白模板可以有不同的哈希。获取和检查模板的步骤见[准备空白模板](usage.zh-CN.md#准备空白模板)。

## 模型表

核心写入使用六张 EA 模型表。含类成员的模型按需写入 `t_attribute`、`t_operation` 和 `t_operationparams`，所用的表须存在于模板中。在作者的对比中，六张表的列名、字段类型和自动编号设置均与本机 EA 12 模板一致。

| 表 | 完整图书借阅示例中的内容 |
| --- | --- |
| `t_package` | 根模型和子包，共 2 条记录。子包的 `Parent_ID` 指向根模型。 |
| `t_object` | 子包的对应元素、2 个参与者和 4 个用例，共 7 条记录。 |
| `t_diagram` | 1 张图，`Diagram_Type` 为 `Use Case`。 |
| `t_diagramobjects` | 6 个图元的位置。纵坐标 `RectTop` 和 `RectBottom` 按 EA 的约定存为负值。 |
| `t_connector` | 5 条连接记录，引用两端的元素。其中有 3 条关联、1 条包含和 1 条扩展。 |
| `t_diagramlinks` | 5 条图上连线记录，每条连接在图中对应一条记录。 |

作者使用 Jackcess 重新读取并检查了包层级、中文名称、图元矩形、关系两端和连线引用。此前也通过 EA 12.0.1209 的自动化接口读取了 6 个图元和 5 条连线，导出了[图书借阅用例图](../examples/library-ea12.png)，并验证了元素名称和位置的修改在重开项目后保留。EA 自动化接口仅用于这项验证。

## 第三方授权

项目自有源码使用 [MIT-NC 许可证（MITNC-1.0）](../LICENSE)。打包的 Jackcess、Jackson、SLF4J 等依赖适用各自的许可证，见[第三方声明](../THIRD-PARTY-NOTICES.txt)。

空白 EABase 模板须由用户自行获取。源码及二进制发行包提供示例 JSON，用户可使用自备模板在本地生成 EA 工程。Sparx 模板内容适用其权利人的条款，分发含有该内容的文件前，请先确认适用授权。[Sparx Enterprise Architect 许可协议](https://sparxsystems.com/products/ea/17.2/eula.html)

## 独立渲染

[渲染引擎](rendering.md)复用只读共享图。Windows JDK 17 已验证合成 Jet、SQLite 工程和之前验收的三种格式工程，每份两张图，读取前后摘要一致。没有新增 EA 客户端验收结论。
