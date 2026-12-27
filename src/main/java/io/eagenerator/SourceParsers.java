package io.eagenerator;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static io.eagenerator.ModelInput.JSON;
import static io.eagenerator.CliFailure.Code.*;

/** Fixed, bundled parser programs. Project files are sent as JSON data, never as scripts or module paths. */
final class SourceParsers {
    private static final boolean WINDOWS = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
    private static final int MAX_RESULT = 32 * 1024 * 1024;

    private static Path executable(String configured, String... names) throws IOException {
        String setting = System.getenv(configured);
        if (setting != null && !setting.isBlank()) {
            Path path = Path.of(setting);
            if (!path.isAbsolute() || !Files.isRegularFile(path)) throw new CliFailure(UNSUPPORTED_FEATURE, configured + " must identify a trusted absolute executable path.");
            return path.toRealPath();
        }
        for (String name : names) for (String directory : System.getenv().getOrDefault("PATH", "").split(java.io.File.pathSeparator)) {
            if (directory.isBlank()) continue;
            Path entry;
            try { entry = Path.of(directory); } catch (InvalidPathException e) { continue; }
            if (!entry.isAbsolute()) continue;
            Path candidate = entry.resolve(name + (WINDOWS ? ".exe" : ""));
            if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) return candidate.toRealPath();
        }
        throw new CliFailure(UNSUPPORTED_FEATURE, "Configure " + configured + " with an absolute path to the parser runtime.");
    }
    private static Path babel() throws IOException {
        String configured = System.getenv("EA_GENERATOR_BABEL");
        if (configured == null || configured.isBlank()) throw new CliFailure(UNSUPPORTED_FEATURE, "Set EA_GENERATOR_BABEL to the absolute @babel/parser entry file (lib/index.js) from a trusted install.");
        Path p = Path.of(configured);
        if (!p.isAbsolute() || !Files.isRegularFile(p)) throw new CliFailure(UNSUPPORTED_FEATURE, "EA_GENERATOR_BABEL must be an absolute parser file path.");
        return p.toRealPath();
    }
    private static boolean tree(String language) {
        return !Set.of("python", "javascript", "typescript").contains(language);
    }

    static boolean available(String language) {
        return available(language, null);
    }

    static boolean available(String language, Path root) {
        try {
            if (root != null) {
                boolean python = language.equals("compose") || language.equals("python") || tree(language);
                var runtime = python ? executable("EA_GENERATOR_PYTHON", "python3", "python")
                        : executable("EA_GENERATOR_NODE", "node");
                if (runtime.startsWith(root) || !python && babel().startsWith(root)) return false;
            }
            if (language.equals("compose")) return probePython("import yaml");
            if (tree(language)) {
                String module = language.equals("csharp") ? "c_sharp" : language;
                return probePython("import tree_sitter, tree_sitter_" + module);
            }
            if (language.equals("python")) return probePython("import ast,sys;sys.exit(sys.version_info < (3,7))");
            var node = executable("EA_GENERATOR_NODE", "node");
            return probe(List.of(node.toString(), "-e",
                    "if (+process.versions.node.split('.')[0] < 18 || typeof require(process.argv[1]).parse !== 'function') process.exit(1)",
                    babel().toString()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException | RuntimeException e) { return false; }
    }

    private static boolean probePython(String imports) throws IOException, InterruptedException {
        Path runtime = executable("EA_GENERATOR_PYTHON", "python3", "python");
        return probe(List.of(runtime.toString(), "-I", "-c", imports));
    }

    private static boolean probe(List<String> command) throws IOException, InterruptedException {
        var builder = new ProcessBuilder(command).directory(Path.of(System.getProperty("java.io.tmpdir")).toFile());
        builder.environment().keySet().removeIf(k -> k.toUpperCase(Locale.ROOT).startsWith("PYTHON") || k.toUpperCase(Locale.ROOT).startsWith("NODE_"));
        var probe = builder.redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            return probe.waitFor(3, TimeUnit.SECONDS) && probe.exitValue() == 0;
        } finally {
            if (probe.isAlive()) probe.destroyForcibly();
        }
    }

    static ObjectNode parse(String language, List<SourceAnalyzer.Source> sources, Path root) throws IOException {
        boolean python = language.equals("python") || tree(language);
        Path runtime = python ? executable("EA_GENERATOR_PYTHON", "python3", "python") : executable("EA_GENERATOR_NODE", "node");
        Path parser = python ? null : babel();
        if (runtime.startsWith(root) || parser != null && parser.startsWith(root)) throw new CliFailure(UNSUPPORTED_FEATURE, "Parser runtimes must be installed outside the analyzed source root.");
        String resource = language.equals("compose") ? "/source/compose.py" : tree(language) ? "/source/tree_ast.py" : python ? "/source/python_ast.py" : "/source/babel_ast.cjs";
        Path temporary = Files.createTempDirectory("ea-source-");
        Path script = temporary.resolve(python ? "parser.py" : "parser.cjs"), input = temporary.resolve("input.json"),
                output = temporary.resolve("output.json"), error = temporary.resolve("stderr.txt");
        Process process = null;
        try {
            try (var stream = SourceParsers.class.getResourceAsStream(resource)) {
                if (stream == null) throw new IOException("Bundled source parser missing: " + resource);
                Files.copy(stream, script);
            }
            // JSON trees avoid reflection on the source records in the external parser protocol.
            var request = JSON.createArrayNode();
            for (var s : sources) request.addObject().put("path", s.path()).put("text", s.text());
            JSON.writeValue(input.toFile(), request);
            List<String> command = tree(language) ? List.of(runtime.toString(), "-I", script.toString(), language)
                    : python ? List.of(runtime.toString(), "-I", "-S", script.toString())
                    : List.of(runtime.toString(), "--max-old-space-size=256", script.toString(), parser.toString(), language);
            var builder = new ProcessBuilder(command).directory(temporary.toFile()).redirectInput(input.toFile()).redirectOutput(output.toFile()).redirectError(error.toFile());
            builder.environment().keySet().removeIf(k -> k.toUpperCase(Locale.ROOT).startsWith("PYTHON") || k.toUpperCase(Locale.ROOT).startsWith("NODE_"));
            process = builder.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
            while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
                if (System.nanoTime() >= deadline) throw new CliFailure(INVALID_MODEL, "Source parser timed out (90 seconds).");
                if (Files.size(output) > MAX_RESULT || Files.size(error) > MAX_RESULT) throw SourceAnalyzer.limit("parser output bytes", MAX_RESULT);
            }
            if (Files.size(output) > MAX_RESULT || Files.size(error) > MAX_RESULT) throw SourceAnalyzer.limit("parser output bytes", MAX_RESULT);
            if (process.exitValue() != 0) {
                String detail = Files.readString(error, StandardCharsets.UTF_8).strip();
                throw new CliFailure(INVALID_MODEL, "Source parser failed: " + detail.substring(0, Math.min(detail.length(), 1200)));
            }
            if (!(JSON.readTree(output.toFile()) instanceof ObjectNode tree)) throw new IOException("Invalid parser response.");
            if (tree.has("missing")) throw new CliFailure(UNSUPPORTED_FEATURE, tree.path("missing").asText());
            if (tree.has("error")) throw new CliFailure(INVALID_MODEL, tree.path("error").asText());
            return tree;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt(); throw new IOException("Source analysis interrupted.", ex);
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
                try { process.waitFor(5, TimeUnit.SECONDS); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            }
            for (Path file : List.of(script, input, output, error, temporary)) Files.deleteIfExists(file);
        }
    }
}
