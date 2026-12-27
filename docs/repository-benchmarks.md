# Source repository benchmarks / 真实仓库基准

The [runner](../tools/benchmark_repositories.py) selects source files from three pinned GitHub archives. It verifies the archive prefix and license digest, rejects unsafe paths and reads source as data in a temporary directory. No project code, configuration scripts or builds run. The archives and generated projects stay outside Git.

| Project | License | Source root | Reference files |
| --- | --- | --- | --- |
| [Gson](https://github.com/google/gson/tree/e44a74aa314719656369f5f6773fe0d358f8a8cd) | Apache-2.0 | `gson/src/main/java/com/google/gson` | JsonArray, JsonElement, JsonObject |
| [Requests](https://github.com/psf/requests/tree/411597aec6a58dd07c89e27edfd3c092fc5a9cb8) | Apache-2.0 | `src/requests` | models.py, sessions.py |
| [TSyringe](https://github.com/microsoft/tsyringe/tree/78222334f49265ea2874fac2c73284345c1124d9) | MIT | `src` including test sources | registry.ts, registry-base.ts, interceptors.ts |

## Reproduce / 复现

Use JDK 17, Python 3.12 and [trusted parser dependencies](code-to-model.md). Run from the project root. The Maven fixture is synthetic.

```sh
mvn -Dea.native.fixtures=target/native-fixtures clean verify
python -m pip install --only-binary=:all: psutil==7.2.2
python tools/benchmark_repositories.py --light
python tools/benchmark_repositories.py --output target/full.json
```

Linux Maven CI runs the eight reference files. Manually dispatch Maven CI with `full_benchmark` to include all sources. Use `--cache` with a trusted directory of `java.zip`, `python.zip` and `typescript.zip` to repeat offline. The report records the full SHAs, license hashes, settings and observations.

## Results / 结果

See the [full run](ea090-benchmark.json) for the Windows 11 JAR measurement. Each run starts fresh processes. Time includes CLI startup and JSON output. Peak RSS sums the process tree at 20 ms intervals and can miss short peaks. Code lines are approximate nonblank physical lines after comment removal. Python docstrings count as code. A parser error aborts analysis. The parse rate counts returned source units against selected files. Repetition compares the IR bytes and complete decoded analysis response.

| Project | Files | Lines | Symbols | Edges | Calls | Unresolved labels | IR bytes | Analyze (s) | Peak MiB | QEA warnings |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| gson | 86 | 10928 | 2185 | 3080 | 747 | 677 | 2204577 | 4.25 | 305.7 | 15504 |
| requests | 19 | 4751 | 555 | 600 | 40 | 412 | 442213 | 2.234 | 177.8 | 98 |
| tsyringe | 60 | 3011 | 210 | 229 | 30 | 66 | 146006 | 2.845 | 128.5 | 2127 |

All 165 source units parsed. Each of the three synthetic QEA projects passed structural checks with layout warnings. All three repeated analyses matched. The reference scores were 2/2, 4/4 and 3/3 with zero false positives. Precision, recall and F1 were 1.0 within these sets. The timing samples include concurrent local verification workloads.

未解析统计按诊断条目和不同消息文本分别计数，包含外部引用、调用和歧义。不同文本可能指向同一个符号。布局警告包括矩形重叠和按中心直线估计的交叉。工程通过数据库及模型校验时仍可能有警告。

## Reference accuracy / 人工核对

The reference set covers directed inheritance among the named classifiers only. Inspect the declarations in the pinned files above. The runner resolves the observed IDs through the symbol table and compares all generalization or realization edges whose endpoints fall within each set. Precision is TP / (TP + FP), recall is TP / (TP + FN), and F1 is 2TP / (2TP + FP + FN).

- Gson. JsonArray and JsonObject each extend JsonElement.
- Requests. Request and PreparedRequest inherit RequestHooksMixin. PreparedRequest also inherits RequestEncodingMixin. Session inherits SessionRedirectMixin.
- TSyringe. Registry, PreResolutionInterceptors and PostResolutionInterceptors extend RegistryBase.

The nine labels test direction and target resolution. They do not measure all project relationships, call accuracy, runtime behavior or layout quality. The [engineering notes](reliability.md) describe the limits and follow-up work.
