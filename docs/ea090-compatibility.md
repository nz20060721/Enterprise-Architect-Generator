# EA client acceptance / 客户端验收

**2026-12-27 · Windows 11 x64 (10.0.26200) · JAR 0.9.0 · OpenJDK 17.0.21.1**

The [capability matrix](compatibility.md) describes format coverage. These runs used the repository's original [shared library](../examples/shared-library.json), with two class diagrams, four classifiers, two connectors, one shared Book and Chinese names. Each test used a fresh project and a separate EA process. The public automation API returned the client build and the active diagram ID.

| Client | Project | Template | Open / activate / export | Result |
| --- | --- | --- | --- | --- |
| EA 12.0.0.1209, 32-bit | Jet 4 EAP | EABase.eapx | 2 of 2 diagrams, 2 PNGs | Client-Verified |
| EA 17.2.0.1721, 64-bit | SQLite QEA | EABase.qea | 2 of 2 diagrams, 2 PNGs | Client-Verified |
| EA 17.2.0.1721, 64-bit | SQLite QEAX | EABase.qea | 2 of 2 diagrams, 2 PNGs | Client-Verified |
| EA 16 | QEA / QEAX | Synthetic SQLite | Database tests only | Database-Tested |

For every successful client run, Domain model had two placements and one link. 服务模型 had three placements and one link. The two views share the Book definition. The test verified activation and image export, with no client-side edits in this run. Other builds, EA 17 EAP, EA 16 EAP and native client operation remain unverified for this version. See [earlier edit and reopen tests](ea070-compatibility.md).

## Provenance / 构建来源

Base SHA `2dfe2c898cff9ed52530485daa51e310943268c3`. The tested source commit is the commit adding this record. Resolve its full SHA in a complete clone with `git log -1 --diff-filter=A --format=%H -- docs/ea090-compatibility.md`. The pull request records the same SHA. The [benchmark report](ea090-benchmark.json) uses the same source.

Measured JAR SHA-256 `26678305fa2f038aa1efe6ce43b896f79d384dbfee255f98a434d4a3ad694dd4`. Build timestamps can change the digest. The Git tree IDs below identify the tested inputs independently of the packaged bytes.

Git tree SHA for `src/` is `96d2a20fbbafcead027bf451fe1fca8e2fd87a27` and for `tools/` is `63707be0414826105150f80d038e47ad5f5c542c`. Verify with `git rev-parse HEAD:src HEAD:tools` at the acceptance commit.

Local template SHA-256 values identify these inputs. Use your own licensed blank templates. The files and generated databases stay local.

- EABase.eapx `c6953124fd8335138e50478d4de31d2642330176022f57ce1109d2df13274b33`
- EABase.qea `c067c0232fc7be4dd63ff1d8a374ac4aa45bdb61ae44cb37d460a947742f654d`

## Reproduction / 复现

Close EA, use a fresh working directory for outputs and set the template paths to the local installations.

```powershell
mvn -Dea.native.fixtures=target/native-fixtures clean verify
foreach ($ext in 'eap','qea','qeax') {
    $template = if ($ext -eq 'eap') { 'D:/ea/EABase.eapx' } else { 'D:/ea/EABase.qea' }
    java -jar target/ea-generator.jar generate examples/shared-library.json $template "accept.$ext" --json
    java -jar target/ea-generator.jar check "accept.$ext" --json
    java -jar target/ea-generator.jar query "accept.$ext" --json
}
```

Use the matching EA installation and automation registration. Open each disposable file with `EA.Repository.OpenFile`, verify `LibraryVersion`, enumerate packages and diagrams, and call `OpenDiagram`. Compare `GetCurrentDiagram().DiagramID` with the requested ID. Count `DiagramObjects` and `DiagramLinks`. Export each diagram with `GetProjectInterface().PutDiagramImageToFile`, confirm the PNG exists, then close the project and exit the test instance.

中文验收范围为实际客户端打开、激活两张图、核对图元与连接数及导出图片。EA 16 本机没有可用客户端。模板与工程均保留在本地。
