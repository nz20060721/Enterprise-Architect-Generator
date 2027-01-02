# Native Image: experimental build and verification

The target is a standalone per-platform executable retaining the existing database and CLI methods. This is **not** a promise that a native binary is available yet. Check [actual evidence](ea070-compatibility.md). The normal Java 17+ shaded JAR remains supported. The native Java adapter uses Tree-sitter through a trusted Python interpreter. JS/TS use Node and Babel.

The [native CI workflow](../.github/workflows/native.yml) uses standard public-repository runners `windows-2025` (x64), `ubuntu-24.04` (x64), `macos-26` (ARM64) and GraalVM Community JDK 25.0.1. The macOS label was changed from `macos-15` after the standard runners remained queued. Windows needs the MSVC C/C++ tools; Linux needs the compiler/zlib development tools; macOS needs the Xcode command-line tools. No paid or cross-compilation runners are requested. See [GraalVM setup](https://github.com/graalvm/setup-graalvm) and [runner reference](https://docs.github.com/en/actions/reference/runners/github-hosted-runners).

With the GraalVM distribution (including `native-image` and tracing agent), Maven, Python and configured Babel installed outside the analyzed source scope:

```sh
python -m pip install --only-binary=:all: -r tools/source-parsers.txt
mvn -Dea.native.fixtures=target/native-fixtures clean verify
python tools/native_smoke.py --trace
mvn -Pnative -DskipTests package
python tools/native_smoke.py --native target/ea-gen
```

On Windows use `target/ea-gen.exe`. The trace invokes real CLI operations covering Jackson records, Jackcess, SQLite JDBC JNI/native resource loading, XML/XMI, service discovery, source parser resources, and MCP. The metadata directory is generated in `target/native-metadata`, consumed by `--no-fallback` native-image. Metadata is workload-specific, not a guarantee of complete reachability; failures must be diagnosed, not suppressed. A native build that fails a database or CLI smoke test cannot be packaged as a verified artifact. `tools/native_smoke.py --native` removes Java-discoverable PATH entries, clears Java environment variables, checks reported native runtime, and runs tests with synthetic Jet/SQLite fixtures.

Repeated `package` builds recreate the thin JAR before shading so the native profile never shades an already shaded artifact. Native smoke and SDK tests preserve their Unicode paths using the lossless encoded CLI argument transport, including on Windows runners with a non-Unicode launcher code page.

The platform packaging script creates ZIP (Windows) or tar.gz (Linux/macOS) with license notices and SHA-256. CI uploads artifacts only after successful tests and does not create releases. The JAR and wheel remain separate. The experimental images are unsigned/not Apple-notarized. Check download hash and provenance and use your OS's supported per-file approval procedure if needed; do not disable system security globally. Source parser dependencies are separately installed. No native binary from Linux or Windows is distributed as a macOS executable.

If the toolchain or metadata is unavailable, use the JAR; do not disable functionality or safety checks to get a native build. A synthetic database pass is **Database-tested**, not a real EA desktop validation. Wine/CrossOver client behavior is a separate scope.

## Rendering reachability

The native build initializes RenderCommand at build time to exclude the JDK font and image backend. The same smoke script traces and verifies JSON, IR, HTML, diagnostics and synthetic EAP/QEA/QEAX rendering. SVG uses only geometry and viewer fonts. PNG, PDF and font files require the JAR. A successful trace alone does not verify the image.
