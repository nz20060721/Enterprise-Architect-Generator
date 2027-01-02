package io.eagenerator;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.eagenerator.RepositoryBackend.Format;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.eagenerator.CliFailure.Code.*;

public final class Main {
    private static final int API_VERSION = 1;
    static final String VERSION = "0.10.0";
    private static final String USAGE_TEXT = """
            java -jar ea-generator.jar capabilities [--schema] [--json]
            java -jar ea-generator.jar analyze SOURCE --language java|python|typescript|javascript|csharp|cpp|go|rust [--project-id ID] [--exclude GLOB] [--max-files N] [--output MODEL.json] [--json]
            java -jar ea-generator.jar sync SOURCE --language LANGUAGE --baseline OLD.json --project PROJECT --dry-run [--review REVIEW.json] [--exclude GLOB] [--max-files N] [--json]
            java -jar ea-generator.jar render INPUT --output FILE_OR_DIR [--format svg|html|png|pdf] [--diagram NAME|--diagram-id ID|--all] [--json]
            java -jar ea-generator.jar render-check INPUT [--strict] [--json]
            java -jar ea-generator.jar list-diagrams INPUT [--json]
            java -jar ea-generator.jar validate MODEL.json [--json]
            java -jar ea-generator.jar generate MODEL.json --template BASE --output PROJECT [--format eap|qea|qeax] [--layout-from PREVIOUS] [--json]
            java -jar ea-generator.jar generate MODEL.json BASE PROJECT [--json]
            java -jar ea-generator.jar inspect PROJECT.eap[x]|PROJECT.qea[x] [--json]
            java -jar ea-generator.jar export PROJECT [--ir|--ir-v2] [--json]
            java -jar ea-generator.jar query PROJECT [--json]
            java -jar ea-generator.jar check PROJECT [--json]
            java -jar ea-generator.jar diff BEFORE AFTER [--json]
            java -jar ea-generator.jar update PROJECT PATCH.json (--dry-run | --backup BACKUP) [--json]
            java -jar ea-generator.jar rollback PROJECT RECEIPT.json --backup BACKUP [--json]
            java -jar ea-generator.jar xmi-export MODEL.json|PROJECT OUTPUT.xmi [--json]
            java -jar ea-generator.jar xmi-import INPUT.xmi [--json]
            java -jar ea-generator.jar mcp --workspace DIRECTORY
            java -jar ea-generator.jar --args-base64 BASE64_UTF8_JSON_ARRAY
            """.stripTrailing();

    private record Outcome(Object data, String text) {}

    public static void main(String[] args) {
        if (args.length > 0 && "--args-base64".equals(args[0])) {
            try {
                args = decodeArgs(args);
            } catch (IOException | IllegalArgumentException e) {
                System.exit(error(null, true, new PrintStream(System.out, true, StandardCharsets.UTF_8),
                        System.err, usage("Invalid encoded argument array.")));
                return;
            }
        }
        if (args.length > 0 && "mcp".equals(args[0])) {
            if (args.length != 3 || !"--workspace".equals(args[1])) {
                System.err.println("Usage: mcp --workspace DIRECTORY");
                System.exit(2);
            }
            try {
                McpServer.serve(Path.of(args[2]), System.in, System.out);
            } catch (IOException | IllegalArgumentException e) {
                System.err.println(e.getMessage());
                System.exit(1);
            }
            return;
        }
        int status = run(args, new PrintStream(System.out, true, StandardCharsets.UTF_8),
                new PrintStream(System.err, true, StandardCharsets.UTF_8));
        if (status != 0) System.exit(status);
    }

    // Java's Windows launcher can lose characters before main receives argv on
    // a non-Unicode code page. An ASCII envelope preserves exact UTF-8 strings,
    // including MCP workspace paths, without changing command semantics.
    static String[] decodeArgs(String[] args) throws IOException {
        if (args.length != 2 || args[1].length() > 1_048_576) throw new IllegalArgumentException();
        var bytes = Base64.getDecoder().decode(args[1]);
        var json = ModelInput.JSON.readTree(bytes);
        if (json == null || !json.isArray() || json.isEmpty() || json.size() > 4096) throw new IllegalArgumentException();
        List<String> decoded = new ArrayList<>();
        for (var word : json) {
            if (!word.isTextual() || word.textValue().indexOf('\0') >= 0) throw new IllegalArgumentException();
            decoded.add(word.textValue());
        }
        if (decoded.get(0).equals("--args-base64")) throw new IllegalArgumentException();
        return decoded.toArray(String[]::new);
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        List<String> words = new ArrayList<>(Arrays.asList(args));
        boolean json = words.removeIf("--json"::equals);
        String command = words.isEmpty() ? null : words.remove(0);
        try {
            if (command == null) throw usage("A command is required.");
            Outcome outcome = switch (command) {
                case "capabilities" -> capabilities(words);
                case "analyze", "sync" -> source(words, command.equals("sync"));
                case "render", "render-check", "list-diagrams" -> structured(RenderCommand.run(command,words));
                case "validate" -> validate(singlePath(words, command));
                case "generate" -> generate(words);
                case "inspect" -> inspect(singlePath(words, command));
                case "export" -> exportProject(words);
                case "query" -> {
                    var snapshot = ProjectSnapshot.read(singlePath(words, command));
                    yield structured(Map.of("revision", snapshot.revision(), "model", SharedRepository.read(snapshot)));
                }
                case "check" -> structured(ModelCheck.run(singlePath(words, command)));
                case "diff" -> {
                    paths(words, command, 2);
                    yield structured(ModelDiff.compare(Path.of(words.get(0)), Path.of(words.get(1))));
                }
                case "update", "rollback" -> updateProject(words, command.equals("rollback"));
                case "xmi-export" -> {
                    paths(words, command, 2);
                    yield structured(Map.of("output", UmlXmi.write(xmiSource(Path.of(words.get(0))),
                            Path.of(words.get(1))).toString()));
                }
                case "xmi-import" -> structured(UmlXmi.read(singlePath(words, command)).canonical());
                case "--help", "-h" -> {
                    if (!words.isEmpty()) throw usage("Help takes no arguments.");
                    yield new Outcome(Map.of("usage", USAGE_TEXT), USAGE_TEXT);
                }
                default -> throw usage("Unknown command: " + command);
            };
            out.println(json ? encode(envelope(command, "result", outcome.data())) : outcome.text());
            return 0;
        } catch (CliFailure e) {
            return error(command, json, out, err, e);
        } catch (InvalidPathException e) {
            return error(command, json, out, err, usage(e.getMessage()));
        } catch (IOException e) {
            return error(command, json, out, err, new CliFailure(IO_ERROR, e.getMessage()));
        }
    }

    private static Outcome validate(Path model) throws IOException {
        ModelInput.Parsed parsed = ModelInput.read(model);
        return new Outcome(Map.of("inputFormat", parsed.inputFormat(), "model", parsed.model().canonical()),
                "Valid model (" + parsed.inputFormat() + "): "
                        + (UmlModel.PROJECT.equals(parsed.model().kind())
                           ? parsed.model().model() + " (" + parsed.model().diagrams().size() + " diagrams)"
                           : parsed.model().diagrams().get(0).diagram()));
    }

    private static Outcome source(List<String> words, boolean sync) throws IOException {
        if (words.isEmpty() || words.get(0).startsWith("--")) throw usage("Source path required.");
        Path input = Path.of(words.get(0));
        Map<String, String> values = new LinkedHashMap<>();
        List<String> exclude = new ArrayList<>();
        boolean dryRun = false;
        for (int i = 1; i < words.size(); i++) {
            String flag = words.get(i);
            if (sync && flag.equals("--dry-run")) {
                if (dryRun) throw usage("Duplicate --dry-run.");
                dryRun = true; continue;
            }
            if (!List.of("--language", "--project-id", "--exclude", "--max-files").contains(flag)
                    && !(sync ? List.of("--baseline", "--project", "--review").contains(flag) : flag.equals("--output"))) throw usage("Unknown source option: " + flag);
            if (++i >= words.size() || words.get(i).startsWith("--")) throw usage("Missing value for " + flag);
            if (flag.equals("--exclude")) exclude.add(words.get(i));
            else if (values.putIfAbsent(flag, words.get(i)) != null) throw usage("Duplicate " + flag);
        }
        if (!values.containsKey("--language")) throw usage("--language is required.");
        int maximum;
        try { maximum = Integer.parseInt(values.getOrDefault("--max-files", Integer.toString(SourceAnalyzer.MAX_FILES))); }
        catch (NumberFormatException e) { throw usage("--max-files requires an integer."); }
        SharedModel baseline = null;
        String namespace = values.get("--project-id");
        if (sync) {
            if (!dryRun || !values.containsKey("--baseline") || !values.containsKey("--project")) throw usage("sync requires --dry-run, --baseline and --project.");
            baseline = ModelInput.read(Path.of(values.get("--baseline"))).model().shared();
            if (baseline == null) throw usage("Baseline must be the previous source IR v2 model.");
            if (namespace != null && !namespace.equals(baseline.projectId())) throw usage("--project-id must equal baseline projectId.");
            namespace = baseline.projectId();
        }
        var result = SourceAnalyzer.analyze(input, new SourceAnalyzer.Options(values.get("--language"), namespace, exclude, maximum));
        if (sync) {
            var review = values.containsKey("--review") ? ModelInput.JSON.readTree(Path.of(values.get("--review")).toFile()) : null;
            var preview = SourceSync.preview(Path.of(values.get("--project")), baseline, result.model(), review);
            preview.set("analysis", ModelInput.JSON.valueToTree(result));
            return structured(preview);
        }
        if (values.containsKey("--output")) {
            Path output = Path.of(values.get("--output"));
            try (var writer = Files.newOutputStream(output, java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE)) {
                ModelInput.JSON.writerWithDefaultPrettyPrinter().writeValue(writer, result.model());
            } catch (java.nio.file.FileAlreadyExistsException e) { throw new CliFailure(OUTPUT_EXISTS, "Model output already exists."); }
        }
        return structured(result);
    }

    private static Outcome generate(List<String> words) throws IOException {
        if (words.isEmpty() || words.get(0).startsWith("--")) throw usage("generate requires a model path.");
        Path model = Path.of(words.get(0));
        Path template;
        Path output;
        Path layoutSource = null;
        String explicitFormat = null;
        if (words.size() == 3 && words.subList(1, 3).stream().noneMatch(word -> word.startsWith("--"))) {
            template = Path.of(words.get(1));
            output = Path.of(words.get(2));
        } else {
            Map<String, String> options = new LinkedHashMap<>();
            for (int i = 1; i < words.size(); i += 2) {
                String name = words.get(i);
                if (!List.of("--template", "--output", "--format", "--layout-from").contains(name)) {
                    throw usage("Unknown generate option: " + name);
                }
                if (i + 1 >= words.size() || words.get(i + 1).startsWith("--")) {
                    throw usage("Missing value for " + name + ".");
                }
                if (options.putIfAbsent(name, words.get(i + 1)) != null) {
                    throw usage("Duplicate option: " + name);
                }
            }
            if (!options.containsKey("--template") || !options.containsKey("--output")) {
                throw usage("generate requires --template and --output.");
            }
            template = Path.of(options.get("--template"));
            output = Path.of(options.get("--output"));
            explicitFormat = options.get("--format");
            if (options.containsKey("--layout-from")) layoutSource = Path.of(options.get("--layout-from"));
        }
        Format format = Format.forPath(output, false);
        if (explicitFormat != null && Format.named(explicitFormat) != format) {
            throw usage("The output extension must match --format " + explicitFormat + ".");
        }
        UmlModel input = ModelInput.read(model).model();
        Path written = format.open().generate(input, template, output, layoutSource);
        return new Outcome(Map.of("format", format.id(), "backend", format.backend, "output", written.toString()),
                "Created " + written);
    }

    private static Outcome inspect(Path file) throws IOException {
        Format format = Format.forPath(file, true);
        if (!Files.isRegularFile(file)) throw new IOException("Project file does not exist: " + file);
        RepositoryBackend.Inspection inspection = format.open().inspect(file);
        StringBuilder display = new StringBuilder("Format: ").append(inspection.storageFormat())
                .append(" | tables: ").append(inspection.tableCount());
        inspection.tables().forEach((name, count) -> display.append(System.lineSeparator()).append(name)
                .append(": ").append(count == null ? "missing" : count));
        for (var diagram : inspection.diagrams()) {
            display.append(System.lineSeparator()).append("Diagram ").append(diagram.id())
                    .append(" [").append(diagram.eaType()).append("] ").append(diagram.name())
                    .append(" (package ").append(diagram.packageId()).append(')');
        }
        return new Outcome(Map.of("format", format.id(), "backend", format.backend,
                "storageFormat", inspection.storageFormat(), "tableCount", inspection.tableCount(),
                "tables", inspection.tables(), "diagrams", inspection.diagrams(), "modelSummary", inspection.modelSummary()),
                display.toString());
    }

    private static UmlModel xmiSource(Path path) throws IOException {
        return path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".json")
                ? ModelInput.read(path).model() : portable(ProjectSnapshot.read(path));
    }

    private static Outcome exportProject(List<String> words) throws IOException {
        boolean ir = words.remove("--ir");
        boolean v2 = words.remove("--ir-v2");
        if (ir && v2) throw usage("Choose one IR export option.");
        var snapshot = ProjectSnapshot.read(singlePath(words, "export"));
        if (v2) return structured(SharedRepository.read(snapshot));
        if (ir) return structured(portable(snapshot).canonical());
        return structured(Map.of("revision", snapshot.revision(), "snapshot", snapshot));
    }

    private static Outcome updateProject(List<String> words, boolean rollback) throws IOException {
        String command = rollback ? "rollback" : "update";
        boolean dryRun = !rollback && words.size() == 3 && "--dry-run".equals(words.get(2));
        boolean apply = words.size() == 4 && "--backup".equals(words.get(2));
        if (!dryRun && !apply) throw usage(command + " requires PROJECT PATCH and "
                + (rollback ? "--backup BACKUP." : "either --dry-run or --backup BACKUP."));
        paths(words.subList(0, 2), command, 2);
        Path file = Path.of(words.get(0));
        Path patch = Path.of(words.get(1));
        Path backup = apply ? Path.of(words.get(3)) : null;
        var input = StructuralUpdate.read(patch, rollback);
        if (input != null && input.has("patchVersion")) {
            return structured(StructuralUpdate.run(file, input, backup, dryRun, rollback));
        }
        return structured(ProjectUpdate.run(file, ProjectUpdate.readPatch(patch, rollback), backup, dryRun));
    }

    private static UmlModel portable(ProjectSnapshot snapshot) throws IOException {
        if (SharedRepository.needsV2(snapshot)) return SharedRepository.read(snapshot).expand();
        return RepositoryModel.project(snapshot);
    }

    private static void paths(List<String> words, String command, int count) {
        if (words.size() != count || words.stream().anyMatch(word -> word.startsWith("--"))) {
            throw usage(command + " requires " + count + " file paths.");
        }
    }

    private static Outcome structured(Object value) throws JsonProcessingException {
        return new Outcome(value, ModelInput.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(value));
    }

    private static Outcome capabilities(List<String> words) throws IOException {
        if (words.equals(List.of("--schema"))) {
            try (var input = Main.class.getResourceAsStream(ModelInput.SCHEMA)) {
                if (input == null) throw new IOException("The model schema was not packaged.");
                var schema = ModelInput.JSON.readTree(input);
                return new Outcome(Map.of("schema", schema),
                        ModelInput.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(schema));
            }
        }
        if (!words.isEmpty()) throw usage("Unknown capabilities arguments.");
        var contract = Capabilities.contract();
        var formats = Arrays.stream(Format.values()).map(format -> {
            var verifiedClientVersions = new java.util.ArrayList<String>();
            if (!SourceAnalyzer.nativeRuntime()) {
                contract.path("verifiedClientVersions").path(format.id()).forEach(v -> verifiedClientVersions.add(v.asText()));
            }
            return Map.of("format", format.id(), "backend", format.backend, "templateRequired", true,
                    "inspectExtensions", format == Format.EAP ? List.of(".eap", ".eapx") : List.of(format.extension),
                    "clientVerified", !verifiedClientVersions.isEmpty(), "verifiedClientVersions", verifiedClientVersions,
                    "clientEvidenceScope", "JAR client evidence only. See docs/compatibility.md.",
                    "operationEvidence", SourceAnalyzer.nativeRuntime() ? Map.of("all", "Unverified") : Map.of("sevenDiagramGeneration", "Verified", "sharedModelEdit", "Verified",
                            "sharedNameMemberAndRectangleUpdate", format == Format.EAP ? "Database-tested" : "Verified",
                            "otherStructuralUpdateAndRollback", "Database-tested",
                            "otherClientBuilds", "Unverified"));
        }).toList();
        Map<String, Integer> errorCodes = new LinkedHashMap<>();
        for (CliFailure.Code code : CliFailure.Code.values()) errorCodes.put(code.name(), code.exit);
        String version = Main.class.getPackage().getImplementationVersion();
        if (version == null) version = VERSION;
        var layoutKinds = Arrays.stream(UmlModel.DiagramKind.values()).filter(UmlModel.DiagramKind::supportsLayout)
                .map(kind -> kind.id).toList();
        return new Outcome(Map.ofEntries(Map.entry("version", version), Map.entry("irVersion", 2),
                Map.entry("irVersions", List.of(1, 2)), Map.entry("json", true),
                Map.entry("argumentTransport", "base64-json-utf8"),
                Map.entry("rendering", contract.path("rendering")),
                Map.entry("commands", McpServer.commands()),
                Map.entry("runtime", Map.of("kind", SourceAnalyzer.nativeRuntime() ? "native-image" : "jvm", "os", System.getProperty("os.name"), "arch", System.getProperty("os.arch"))),
                Map.entry("sourceAnalysis", SourceAnalyzer.capabilities(contract)),
                Map.entry("contract", contract), Map.entry("support", Capabilities.support(contract)),
                Map.entry("formats", formats), Map.entry("exitCodes", errorCodes), Map.entry("schemaCommand", "capabilities --schema"),
                Map.entry("diagramKinds", Arrays.stream(UmlModel.DiagramKind.values()).map(kind -> kind.id).toList()),
                Map.entry("multiDiagram", true), Map.entry("structuralUpdate", Map.of("formats", Arrays.stream(Format.values()).map(Format::id).toList(), "patchVersion", 2)),
                Map.entry("layout", Map.of("diagramKinds", layoutKinds, "previousProjectOption", "--layout-from"))),
                "EA Generator " + version + " | IR 1 and 2 | Seven UML diagram kinds | Multi-diagram projects"
                        + System.lineSeparator() + USAGE_TEXT);
    }

    private static Path singlePath(List<String> words, String command) {
        if (words.size() != 1 || words.get(0).startsWith("--")) throw usage(command + " requires one file path.");
        return Path.of(words.get(0));
    }

    private static CliFailure usage(String message) {
        return new CliFailure(USAGE, message);
    }

    private static int error(String command, boolean json, PrintStream out, PrintStream err, CliFailure failure) {
        String message = failure.getMessage() == null ? failure.code.name() : failure.getMessage();
        if (json) {
            Map<String, String> details = new LinkedHashMap<>();
            details.put("code", failure.code.name());
            details.put("message", message);
            if ("check".equals(command)) details.put("status", "error");
            if (failure.path != null) details.put("path", failure.path);
            out.println(encode(envelope(command, "error", details)));
        } else {
            err.println("Error: " + message);
            if (failure.code == USAGE) err.println(USAGE_TEXT);
        }
        return failure.code.exit;
    }

    private static Map<String, Object> envelope(String command, String key, Object value) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("apiVersion", API_VERSION);
        body.put("ok", key.equals("result"));
        body.put("command", command);
        body.put(key, value);
        return body;
    }

    private static String encode(Object value) {
        try {
            return ModelInput.JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to serialize the CLI response.", e);
        }
    }
}
