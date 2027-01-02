"""No downloads, shell execution, EA client or Java API bindings are used."""
import base64
import json
import os
import platform
import subprocess
import sys
import tempfile
import warnings
from pathlib import Path
from typing import Any, Dict, Iterable, List, Mapping, Optional, Union

PathLike = Union[str, os.PathLike]
Result = Dict[str, Any]


class EngineError(RuntimeError):
    """CLI or launch failure; code and exit status are machine readable."""

    def __init__(self, code: str, message: str, exit_code: Optional[int] = None,
                 path: Optional[str] = None, stderr: str = "") -> None:
        super().__init__(message)
        self.code, self.exit_code, self.path, self.stderr = code, exit_code, path, stderr


def _trusted_path(value: PathLike) -> Path:
    path = Path(value).expanduser()
    if not path.is_absolute() or not path.is_file():
        raise EngineError("BACKEND_NOT_FOUND", "Backend must be an existing absolute file: {}".format(path))
    return path.resolve()


def _find_executable(names: Iterable[str]) -> Optional[Path]:
    # Avoid Windows' implicit current-directory search and relative PATH entries.
    for directory in os.environ.get("PATH", "").split(os.pathsep):
        if not directory or not Path(directory).is_absolute():
            continue
        for name in names:
            path = Path(directory) / (name + ".exe" if sys.platform == "win32" else name)
            if path.is_file() and os.access(str(path), os.X_OK):
                return path.resolve()
    return None


class Engine:
    """Select an installed native executable first, or a configured JAR with an explicit JVM warning.

    Explicit paths and environment variables are trusted local configuration, not supplied by source projects.
    Backend binaries are never downloaded automatically.
    """

    def __init__(self, executable: Optional[PathLike] = None, jar: Optional[PathLike] = None,
                 java: Optional[PathLike] = None, timeout: float = 180.0,
                 prefer_native: bool = True) -> None:
        if timeout <= 0:
            raise ValueError("timeout must be positive")
        self.timeout = timeout
        native = executable or (os.environ.get("EA_GENERATOR_NATIVE") if prefer_native else None)
        binary = _trusted_path(native) if native else (_find_executable(("ea-gen", "ea-generator")) if prefer_native else None)
        if binary is not None and (prefer_native or executable is not None):
            self.command = [str(binary)]
            self.backend = "native"
        else:
            selected = jar or os.environ.get("EA_GENERATOR_JAR")
            if not selected:
                raise EngineError("BACKEND_NOT_FOUND", "Install the appropriate native executable or configure EA_GENERATOR_JAR (requires a JVM).")
            jar_path = _trusted_path(selected)
            selected_java = java or os.environ.get("EA_GENERATOR_JAVA")
            if not selected_java and os.environ.get("JAVA_HOME"):
                selected_java = str(Path(os.environ["JAVA_HOME"]) / "bin" / ("java.exe" if sys.platform == "win32" else "java"))
            java_path = _trusted_path(selected_java) if selected_java else _find_executable(("java",))
            if java_path is None:
                raise EngineError("BACKEND_NOT_FOUND", "JAR backend requires a compatible Java runtime.")
            self.command = [str(java_path), "-jar", str(jar_path)]
            self.backend = "jar"
            warnings.warn("Using EA Generator JAR backend; a JVM is required (JDK for Java analysis).", RuntimeWarning, stacklevel=2)
        self.platform = platform.system().lower()
        self.architecture = platform.machine().lower()
        self._capabilities = self.run("capabilities")
        if self._capabilities.get("irVersion") != 2 or not str(self._capabilities.get("version", "")).startswith(("0.8.", "0.9.", "0.10.")):
            raise EngineError("INCOMPATIBLE_BACKEND", "SDK 0.10 requires an EA Generator 0.8 to 0.10 backend with IR v2.")
        expected = "native-image" if self.backend == "native" else "jvm"
        if self._capabilities.get("runtime", {}).get("kind") != expected:
            raise EngineError("INCOMPATIBLE_BACKEND", "Backend did not report the expected runtime: " + expected)

    def run(self, command: str, *args: PathLike) -> Result:
        """Execute a structured CLI command, preserving nonzero exit codes and error paths."""
        try:
            environment = dict(os.environ)
            environment.setdefault("EA_GENERATOR_PYTHON", str(Path(sys.executable).resolve()))
            words = [command] + [os.fspath(x) for x in args] + ["--json"]
            if getattr(self, "_capabilities", {}).get("argumentTransport") == "base64-json-utf8":
                # The ASCII launcher envelope avoids Windows Java argv code-page loss.
                words = ["--args-base64", base64.b64encode(json.dumps(words, ensure_ascii=False).encode("utf-8")).decode("ascii")]
            completed = subprocess.run(self.command + words,
                                       stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                       timeout=self.timeout, check=False, env=environment)
        except subprocess.TimeoutExpired as exc:
            raise EngineError("TIMEOUT", "EA Generator execution timed out.") from exc
        except OSError as exc:
            raise EngineError("BACKEND_LAUNCH_FAILED", str(exc)) from exc
        stderr = completed.stderr.decode("utf-8", errors="replace")
        try:
            envelope = json.loads(completed.stdout.decode("utf-8"))
            if not isinstance(envelope, dict) or envelope.get("apiVersion") != 1 or envelope.get("command") != command:
                raise ValueError("invalid CLI envelope")
        except (UnicodeError, ValueError) as exc:
            raise EngineError("BACKEND_PROTOCOL_ERROR", "Backend returned no valid JSON response.", completed.returncode, stderr=stderr) from exc
        if completed.returncode or envelope.get("ok") is not True:
            error = envelope.get("error", {})
            raise EngineError(error.get("code", "BACKEND_FAILURE"), error.get("message", "Backend failed."), completed.returncode,
                              error.get("path"), stderr)
        result = envelope.get("result")
        if not isinstance(result, dict):
            raise EngineError("BACKEND_PROTOCOL_ERROR", "Expected a structured object result.")
        return result

    def capabilities(self) -> Result:
        return self.run("capabilities")

    def inspect(self, project: PathLike) -> Result:
        return self.run("inspect", project)

    def query(self, project: PathLike) -> Result:
        return self.run("query", project)

    def check(self, project: PathLike) -> Result:
        return self.run("check", project)

    def export(self, project: PathLike, ir_v2: bool = True) -> Result:
        return self.run("export", project, *(["--ir-v2"] if ir_v2 else []))

    def diff(self, before: PathLike, after: PathLike) -> Result:
        return self.run("diff", before, after)

    def update(self, project: PathLike, patch: PathLike, backup: Optional[PathLike] = None) -> Result:
        return self.run("update", project, patch, *(["--dry-run"] if backup is None else ["--backup", backup]))

    def rollback(self, project: PathLike, receipt: PathLike, backup: PathLike) -> Result:
        return self.run("rollback", project, receipt, "--backup", backup)


class Project:
    """An editable IR model with its selected engine and optional source analysis metadata."""

    def __init__(self, model: Mapping[str, Any], engine: Optional[Engine] = None,
                 analysis: Optional[Result] = None) -> None:
        self.model = dict(model)
        self.engine = engine if engine is not None else Engine()
        self.analysis = analysis
        self._project_path: Optional[Path] = None

    @classmethod
    def open(cls, path: PathLike, engine: Optional[Engine] = None) -> "Project":
        """Snapshot the shared model and render from the original read-only project."""
        selected = engine if engine is not None else Engine()
        source = Path(path).resolve()
        project = cls(selected.export(source), selected)
        project._project_path = source
        return project

    def _render(self, command: str, *args: PathLike) -> Result:
        if not self.engine.capabilities().get("rendering"):
            raise EngineError("UNSUPPORTED_FEATURE", "Rendering requires an EA Generator 0.10 backend.")
        if self._project_path is not None:
            return self.engine.run(command, self._project_path, *args)
        with tempfile.TemporaryDirectory(prefix="ea-render-") as directory:
            path = Path(directory) / "model.json"
            self.save(path)
            return self.engine.run(command, path, *args)

    def list_diagrams(self) -> Result:
        return self._render("list-diagrams")

    def render(self, output: PathLike, *, diagram: Optional[str] = None,
               diagram_id: Optional[str] = None, theme: str = "modern",
               layout: Optional[str] = None, routing: str = "auto", strict: bool = False,
               format: Optional[str] = None, scale: int = 1, transparent: bool = False,
               font: Optional[PathLike] = None) -> Result:
        args: List[PathLike] = ["--output", output, "--theme", theme, "--routing", routing, "--scale", str(scale)]
        for option, value in (("--diagram", diagram), ("--diagram-id", diagram_id), ("--layout", layout),
                              ("--format", format), ("--font", font)):
            if value is not None:
                args.extend([option, value])
        if strict:
            args.append("--strict")
        if transparent:
            args.append("--transparent")
        return self._render("render", *args)

    def render_check(self, *, diagram: Optional[str] = None, diagram_id: Optional[str] = None,
                     layout: Optional[str] = None, routing: str = "auto", strict: bool = False) -> Result:
        args: List[PathLike] = ["--routing", routing]
        for key, value in (("--diagram", diagram), ("--diagram-id", diagram_id), ("--layout", layout)):
            if value is not None:
                args.extend([key, value])
        if strict:
            args.append("--strict")
        return self._render("render-check", *args)

    @classmethod
    def from_source(cls, source: PathLike, language: str, engine: Optional[Engine] = None,
                    project_id: Optional[str] = None, exclude: Iterable[str] = (), max_files: int = 1000) -> "Project":
        engine = engine if engine is not None else Engine()
        args = _source_args(language, project_id, exclude, max_files)
        analysis = engine.run("analyze", source, *args)
        return cls(analysis["model"], engine, analysis)

    @classmethod
    def from_json(cls, source: Union[PathLike, Mapping[str, Any]], engine: Optional[Engine] = None) -> "Project":
        if isinstance(source, Mapping):
            return cls(source, engine)
        with open(source, encoding="utf-8-sig") as stream:
            return cls(json.load(stream), engine)

    def save(self, output: PathLike) -> None:
        """Save model JSON without clobbering an existing file."""
        with open(output, "x", encoding="utf-8") as stream:
            json.dump(self.model, stream, ensure_ascii=False, indent=2)

    def validate(self) -> Result:
        with tempfile.TemporaryDirectory(prefix="ea-sdk-") as directory:
            model = Path(directory) / "model.json"
            self.save(model)
            return self.engine.run("validate", model)

    def generate(self, template: PathLike, output: PathLike, layout_from: Optional[PathLike] = None) -> Result:
        with tempfile.TemporaryDirectory(prefix="ea-sdk-") as directory:
            model = Path(directory) / "model.json"
            self.save(model)
            args = ["--layout-from", layout_from] if layout_from is not None else []
            return self.engine.run("generate", model, "--template", template, "--output", output, *args)

    def sync_preview(self, source: PathLike, language: str, project: PathLike,
                     exclude: Iterable[str] = (), max_files: int = 1000,
                     review: Optional[PathLike] = None) -> Result:
        """Use this prior source IR as a baseline; no project writes occur."""
        with tempfile.TemporaryDirectory(prefix="ea-sdk-") as directory:
            baseline = Path(directory) / "baseline.json"
            self.save(baseline)
            options = ["--review", review] if review is not None else []
            return self.engine.run("sync", source, "--baseline", baseline, "--project", project, "--dry-run",
                                   *options, *_source_args(language, None, exclude, max_files))


def _source_args(language: str, project_id: Optional[str], exclude: Iterable[str], max_files: int) -> List[str]:
    args = ["--language", language, "--max-files", str(max_files)]
    if project_id is not None:
        args += ["--project-id", project_id]
    for pattern in exclude:
        args += ["--exclude", pattern]
    return args
