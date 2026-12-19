# v0.6.0 Model Intelligence compatibility / 兼容性验证

2026-12-19 · Windows · Enterprise Architect **12.0.1209 (32-bit, Build 1209)** and **17.2.0.1721 (64-bit, Build 1721)**.

## Evidence levels / 证据等级

- **Verified** 通过指定 EA 客户端实际打开、激活图、编辑或重新打开对应样本。The recorded operation was exercised in the specified EA desktop client.
- **Database-tested** 使用合成数据库或基于本地模板生成的测试副本，执行自动化数据库验证。The operation was exercised through storage adapters or project database tests.
- **Unverified** 对应客户端、操作或环境尚未实测。The indicated client, operation or environment has yet to be exercised.

The public EA Repository automation interface was used in separate installed client processes. The executable file versions and LibraryVersion values confirmed Build 1209 and 1721. The inputs were independently generated from local blank Jet 4 and SQLite templates. Client edits and CLI updates were performed on separate copies; templates and original generated projects were kept outside the repository.

通过真实 EA 客户端的公开 Repository 自动化接口测试，使用独立安装的进程，读取可执行文件版本及 LibraryVersion 确认 Build 1209 和 1721。由本地空白 Jet 4 和 SQLite 模板独立生成测试工程，客户端编辑和 CLI 增量操作使用各自的副本，模板及生成工程均保留在仓库外。

## Shared library / 共享图书馆

The [shared-library example](../examples/shared-library.json) creates two nested packages, four elements, two relationships, two class diagrams, and five placements. One Book element has two occurrences in different diagrams and packages.

| Test / 验证项目 | EA 12 EAP | EA 17 QEA | EA 17 QEAX |
| --- | --- | --- | --- |
| Open independently generated project and activate both diagrams / 生成、打开及激活两图 | Verified | Verified | Verified |
| Nested packages, shared element ID, class attributes and methods, Chinese names / 嵌套包、共享 ID、类成员、中文 | Verified | Verified | Verified |
| Rename Book in one diagram and read the same name in the other / 单图改名、跨图同步 | Verified | Verified | Verified |
| Move and resize one occurrence, preserve the other, close and reopen / 独立矩形修改、关闭重开 | Verified | Verified | Verified |
| Post-client inspect and portable graph check / 客户端编辑后检查 | Database-tested | Database-tested | Database-tested |
| CLI structural update of shared name, one attribute and one rectangle, open, save and reopen / CLI 增量改名、属性、矩形及客户端重开 | Unsupported | Verified | Verified |
| Add and remove elements, relationships, packages, diagrams and members; move between packages; guarded rollback / 其余结构操作及回滚 | Unsupported for editing | Database-tested | Database-tested |

The shared Book GUID in all three separately generated projects was `{B0B2F2FB-4127-35BE-A624-18AE0587E08B}`, with native element ID 3. Its domain diagram rectangle changed from `(60, 70, 250, 150)` to `(100, 100, 300, 170)`. The service diagram stayed at `(420, 80, 280, 180)`. The Chinese name `客户端编辑图书` was visible from both occurrences after reopening. On separate QEA and QEAX copies, a CLI structural patch changed the name to `增量更新图书`, the attribute name to `identifier`, and the first rectangle to the same edited values. Each change was read from EA again after saving and restarting the client. The rectangle order is x, y, width, height.

三个独立工程中的 Book 共用同一 GUID，与两图读取到的 ElementID 一致。领域图矩形由 `(60, 70, 250, 150)` 改为 `(100, 100, 300, 170)`，服务图仍为 `(420, 80, 280, 180)`。改名为「客户端编辑图书」后重开，两图都显示新名。对独立 QEA/QEAX 副本应用结构补丁，将名称改为「增量更新图书」、属性改为 identifier，并调整第一张图矩形，客户端保存重启后重新读取得到相同结果。

These images were exported from the reopened QEA by EA 17 itself. The client trial watermark appears in the original exports. / 下图为 EA 17 重开 QEA 后的真实客户端导出图，保留客户端自身试用版水印。

| Domain model / 领域图 | Service model / 服务图 |
| --- | --- |
| [![Domain model in EA 17](ea060-evidence/shared-domain-ea17.png)](ea060-evidence/shared-domain-ea17.png) | [![Service model in EA 17](ea060-evidence/shared-service-ea17.png)](ea060-evidence/shared-service-ea17.png) |

## Seven-diagram regression / 七图回归

The final v0.6.0 build generated the [seven-diagram dealership example](../examples/dealership-service.json) separately for EAP, QEA and QEAX. All three client/format combinations opened and activated each diagram, checked every expected element name and placement count, and saved it.

最终 v0.6.0 构建分别生成汽车经销服务 EAP、QEA 和 QEAX，三种客户端与格式组合逐图激活，核对全部预期元素名称、数量并保存。

| Diagram / 图 | EA 12 EAP | EA 17 QEA | EA 17 QEAX |
| --- | ---: | ---: | ---: |
| Use case | 15 | 15 | 15 |
| Class | 7 | 7 | 7 |
| Component | 9 | 9 | 9 |
| Sequence | 4 | 4 | 4 |
| Activity | 13 | 13 | 13 |
| State machine | 8 | 8 | 8 |
| Deployment | 6 | 6 | 6 |

After saving, `inspect` and `check` succeeded for all three project copies with 62 elements, 60 model relationships, and seven diagrams. SQLite passed `quick_check` and `foreign_key_check`. The quality check reported eight potential straight-center line intersections in each project, with no detected rectangle overlaps. Actual EA routes can differ from this approximation.

保存后，三种工程均通过 `inspect` 和 `check`，保留 62 个元素、60 条模型关系和七张图。SQLite 完整性及外键检查通过。布局质量检查每个工程报告 8 处潜在的直线连接交叉，未检测到矩形重叠；交叉数为直线近似，EA 实际绘制的路径可能不同。

## Automated verification / 自动化验证

The final local JDK 17 Maven `clean verify` completed successfully, with 67 tests, zero failures, zero errors and zero skipped. Synthetic EAP, QEA and QEAX fixtures exercise backward compatibility, shared identity/visibility, native members/containment, layout reuse, structural updates, deletion conflicts, XMI, MCP and exact rollback. On independently generated real-template QEA and QEAX copies, a structural update followed by rollback also produced an empty raw diff and the original snapshot revision.

最终本地 JDK 17 Maven 构建通过，67 项测试均通过，无失败、错误或跳过。其中涵盖旧版兼容、共享标识及可见性、原生成员和嵌套、布局复用、结构更新、删除冲突、XMI、MCP 与精确回滚。使用真实模板独立生成的 QEA 和 QEAX 副本执行结构化更新并回滚后，原始快照修订相同且差异为空。

The JSON Schema passed Draft 2020-12 schema validation and all 14 JSON examples validated against it. The project CI matrix includes Windows and Ubuntu with JDK 17 and the same Maven verification lifecycle. / JSON Schema 自身通过 Draft 2020-12 校验，14 份 JSON 示例均符合 Schema。项目 CI 矩阵包含 Windows、Ubuntu，并使用 JDK 17 执行相同 Maven 验证流程。

## Limits / 限制

- EA 12 initially edited, saved and reopened the EAP and the readback passed. Optional diagram-image export during the reopen phase hung, and the isolated test process was ended after recording the data. No EA 12 image is claimed. / EA 12 编辑保存、重开和回读通过，重开后的可选图片导出挂起，在记录数据后结束隔离测试进程。未提供 EA 12 图片。
- Jet 4 supports generation and read operations; existing Jet incremental writes are unsupported. / Jet 4 支持生成及读取，暂不支持现有工程增量写入。
- The v2 structural subset and deletion guards apply to closed local QEA/QEAX projects. Concurrent shared-network QEAX, other client builds, arbitrary plugin records and third-party XMI exchange remain Unverified. / IR v2 增量操作适用于已关闭的本地 QEA/QEAX。其他客户端构建、网络共享 QEAX 并发、任意插件记录及第三方 XMI 交换仍未验证。
- Combined sequence fragments, activity exception handlers and explicit provided/required interface nodes remain unsupported. / 时序组合片段、活动异常处理与专用提供/需求接口节点暂未支持。

[Previous seven-diagram verification in EA 17](ea17-compatibility.md) · [Model Intelligence](model-intelligence.md) · [Technical documentation](technical.md)
