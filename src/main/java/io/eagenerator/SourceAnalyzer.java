package io.eagenerator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

import static io.eagenerator.ModelInput.JSON;
import static io.eagenerator.CliFailure.Code.*;

/** Bounded, syntax-only analysis. Adapters consume source text, never project code or configuration as executable input. */
final class SourceAnalyzer {
    static final int MAX_FILES = 1000, MAX_FILE_BYTES = 512 * 1024, MAX_BYTES = 8 * 1024 * 1024;
    static final int MAX_TYPES = 500, MAX_MEMBERS = 10000, MAX_EDGES = 4000;
    private static final Set<String> IGNORED = Set.of(".git", ".hg", ".svn", "node_modules", "target", "build", "dist", ".venv", "venv", "__pycache__", ".idea", ".gradle");
    static final List<String> LANGUAGES = Capabilities.languages();
    record Source(String path, String text) {}
    record Options(String language, String projectId, List<String> exclude, int maxFiles) {}
    record Result(SharedModel model, List<Map<String, Object>> diagnostics, List<Map<String, Object>> symbols,
                  int files, int parsedFiles, long bytes, List<Map<String, Object>> calls) {}
    record Type(JsonNode node, JsonNode unit, String symbol, String id, String module) {}

    static boolean nativeRuntime() { return "runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode")); }

    static Map<String, Object> capabilities(JsonNode contract) {
        var languages = new LinkedHashMap<String, Object>();
        for (String language : LANGUAGES) {
            boolean javac = language.equals("java") && !nativeRuntime();
            boolean available = javac ? JavaSourceParser.available() : SourceParsers.available(language);
            String parser = switch (language) {
                case "java" -> javac ? "javac syntax tree" : "Tree-sitter Java";
                case "python" -> "CPython ast";
                case "typescript", "javascript" -> "Babel AST";
                default -> "Tree-sitter " + language;
            };
            String level = contract.path("languages").path(language).path(Capabilities.runtime()).asText();
            languages.put(language, Map.of("available", available, "parser", parser, "level", available ? level : "Unsupported"));
        }
        return Map.of("languages", languages,
                "diagramKinds", List.of("class", "component", "sequence", "activity", "deployment"), "maxFiles", MAX_FILES, "maxFileBytes", MAX_FILE_BYTES,
                "maxBytes", MAX_BYTES, "maxTypes", MAX_TYPES, "maxMembers", MAX_MEMBERS, "maxEdges", MAX_EDGES,
                "compose", SourceParsers.available("compose"), "sync", "EAP/QEA/QEAX revision-bound preview; explicit review for removal and identity changes");
    }

    static Result analyze(Path input, Options options) throws IOException {
        String language = options.language().toLowerCase(Locale.ROOT);
        if (!LANGUAGES.contains(language)) throw new CliFailure(USAGE, "Choose language: " + LANGUAGES);
        if (options.maxFiles() < 1 || options.maxFiles() > MAX_FILES) throw new CliFailure(USAGE, "max-files must be 1.." + MAX_FILES);
        if (Files.isSymbolicLink(input)) throw new CliFailure(USAGE, "Use a real source path, not a symbolic link.");
        Path path = input.toRealPath();
        Path root = Files.isDirectory(path) ? path : path.getParent();
        if (!(language.equals("java") && !nativeRuntime()) && !SourceParsers.available(language, root)) {
            throw new CliFailure(UNSUPPORTED_FEATURE, "No compatible parser available outside the source tree for " + language + ". See capabilities --json.");
        }
        String name = root.getFileName() == null ? "Sources" : root.getFileName().toString();
        String namespace = options.projectId() == null ? "source:" + language + ":" + name : options.projectId();
        ModelInput.requireName(namespace, "/projectId");
        var matchers = new ArrayList<PathMatcher>();
        try { for (String pattern : options.exclude()) matchers.add(FileSystems.getDefault().getPathMatcher("glob:" + pattern)); }
        catch (IllegalArgumentException ex) { throw new CliFailure(USAGE, "Invalid exclude glob: " + ex.getMessage()); }
        var files = new ArrayList<Path>();
        var configs = new ArrayList<Path>();
        int[] visited = {0};
        Files.walkFileTree(path, EnumSet.noneOf(FileVisitOption.class), 64, new SimpleFileVisitor<>() {
            private boolean ignored(Path entry) {
                return !entry.equals(path) && (IGNORED.contains(entry.getFileName().toString()) || matchers.stream().anyMatch(m -> m.matches(root.relativize(entry))));
            }
            private void visitLimit() { if (++visited[0] > 25000) throw limit("directory entries", 25000); }
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                visitLimit();
                if (ignored(dir) || Files.isSymbolicLink(dir) || !dir.toRealPath().startsWith(root)) return FileVisitResult.SKIP_SUBTREE;
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                visitLimit();
                if (attrs.isDirectory() && !ignored(file)) throw limit("directory depth", 64);
                if (!ignored(file) && attrs.isRegularFile() && !Files.isSymbolicLink(file) && file.toRealPath().startsWith(root)) {
                    String filename = file.getFileName().toString();
                    if (SourceConfiguration.accepts(filename)) configs.add(file);
                    else if (accepts(language, filename)) files.add(file);
                    else return FileVisitResult.CONTINUE;
                    if (files.size() + configs.size() > options.maxFiles()) throw limit("source files", options.maxFiles());
                }
                return FileVisitResult.CONTINUE;
            }
        });
        if (files.isEmpty()) throw new CliFailure(INVALID_MODEL, "No matching source files.");
        files.sort(Comparator.comparing(p -> relative(root, p)));
        configs.sort(Comparator.comparing(p -> relative(root, p)));
        int count = files.size();
        files.addAll(configs);
        long bytes = 0;
        var sources = new ArrayList<Source>();
        for (Path file : files) {
            if (!file.toRealPath().startsWith(root) || Files.isSymbolicLink(file)) throw new CliFailure(CONFLICT, "Source path changed during scan.");
            byte[] data;
            try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) { data = stream.readNBytes(MAX_FILE_BYTES + 1); }
            if (data.length > MAX_FILE_BYTES) throw limit("bytes per source file", MAX_FILE_BYTES);
            bytes += data.length;
            if (bytes > MAX_BYTES) throw limit("total source bytes", MAX_BYTES);
            String content = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data)).toString();
            sources.add(new Source(relative(root, file), content.startsWith("\uFEFF") ? content.substring(1) : content));
        }
        var code = sources.subList(0, count);
        ObjectNode parsed = language.equals("java") && !nativeRuntime() ? JavaSourceParser.parse(code) : SourceParsers.parse(language, code, root);
        var parsedPaths = new HashSet<String>();
        for (var unit : parsed.path("units")) parsedPaths.add(unit.path("path").asText());
        if (parsedPaths.size() != count || parsed.path("units").size() != count
                || !code.stream().allMatch(source -> parsedPaths.contains(source.path()))) {
            throw new CliFailure(INVALID_MODEL, "Parser returned incomplete or duplicate source units.");
        }
        SourceConfiguration.read(parsed, sources.subList(count, sources.size()), root);
        return build(parsed, language, name, namespace, sources.size(), bytes);
    }

    private static String relative(Path root, Path file) { return root.relativize(file).toString().replace('\\', '/'); }
    private static boolean accepts(String language, String name) {
        return switch (language) {
            case "java" -> name.endsWith(".java");
            case "csharp" -> name.endsWith(".cs");
            case "cpp" -> name.matches(".*\\.(cpp|cc|cxx|hpp|hh|hxx|h)$");
            case "go" -> name.endsWith(".go");
            case "rust" -> name.endsWith(".rs");
            case "python" -> name.endsWith(".py") || name.endsWith(".pyi");
            case "typescript" -> name.endsWith(".ts") || name.endsWith(".tsx") || name.endsWith(".mts") || name.endsWith(".cts");
            default -> name.endsWith(".js") || name.endsWith(".jsx") || name.endsWith(".mjs") || name.endsWith(".cjs");
        };
    }
    static CliFailure limit(String what, int max) { return new CliFailure(INVALID_MODEL, "Source analysis limit exceeded: " + what + " (" + max + "). Narrow the source scope."); }
    static String id(String category, String symbol) {
        return category + ":" + UUID.nameUUIDFromBytes(symbol.getBytes(StandardCharsets.UTF_8));
    }
    static ObjectNode unit(ArrayNode units, String path, String module) {
        ObjectNode u = units.addObject().put("path", path).put("module", module);
        u.putObject("imports"); u.putArray("moduleImports"); u.putArray("types"); return u;
    }
    static ObjectNode type(ObjectNode unit, String name, String symbol, String kind, boolean abstractType, int line) {
        ObjectNode t = unit.withArray("types").addObject().put("name", name).put("symbol", symbol).put("kind", kind).put("abstract", abstractType).put("line", line);
        t.putArray("attributes"); t.putArray("operations"); t.putArray("refs"); return t;
    }
    static void ref(ObjectNode t, String kind, String target) {
        if (target != null && !target.isBlank()) t.withArray("refs").addObject().put("kind", kind).put("target", target);
    }
    static String clean(String text) {
        String value = text.replaceAll("[\\p{Cntrl}]+", " ").strip();
        if (value.isEmpty()) return "unknown";
        if (value.length() > 255) throw limit("UTF-16 units in names or type annotations", 255);
        return value;
    }

    private static Result build(ObjectNode parsed, String language, String name, String namespace, int files, long bytes) throws IOException {
        var diagnostics = new ArrayList<Map<String, Object>>();
        for (JsonNode entry : parsed.path("diagnostics")) diagnostics.add(Map.of("code", entry.path("code").asText(), "path", entry.path("path").asText(), "line", entry.path("line").asInt(), "message", entry.path("message").asText()));
        var modules = new TreeMap<String, String>();
        var types = new LinkedHashMap<String, Type>();
        for (JsonNode u : parsed.path("units")) {
            String module = u.path("module").asText();
            modules.putIfAbsent(module, id("package", module));
            for (JsonNode t : u.path("types")) {
                String symbol = t.path("symbol").asText();
                Type entry = new Type(t, u, symbol, id("type", symbol), module);
                if (types.putIfAbsent(symbol, entry) != null) throw new CliFailure(CONFLICT, "Duplicate source symbol: " + symbol);
                if (types.size() > MAX_TYPES) throw limit("classifier count", MAX_TYPES);
            }
        }
        resolveExports(parsed, types);
        var packages = new ArrayList<SharedModel.PackageDef>();
        var definitions = new ArrayList<SharedModel.Definition>();
        var relationships = new LinkedHashMap<String, SharedModel.Edge>();
        var views = new ArrayList<SharedModel.View>();
        var symbols = new ArrayList<Map<String, Object>>();
        String rootPackage = "source-root";
        packages.add(new SharedModel.PackageDef(rootPackage, "Source model", null));
        for (var module : modules.entrySet()) {
            packages.add(new SharedModel.PackageDef(module.getValue(), clean(module.getKey()), rootPackage));
            definitions.add(new SharedModel.Definition(id("component", module.getKey()), module.getValue(), "component", clean(module.getKey()),
                    "Source " + language + " module/package; syntax-only dependencies", null, null, null, null));
        }
        int memberCount = 0;
        for (Type t : types.values()) {
            var attrs = new ArrayList<SharedModel.Member>();
            var methods = new ArrayList<SharedModel.Method>();
            String path = t.unit.path("path").asText();
            String justKind = t.node.path("kind").asText();
            for (JsonNode a : t.node.path("attributes")) {
                String fieldType = justKind.equals("enum") ? t.node.path("name").asText() : a.path("type").asText();
                String key = t.symbol + "#field:" + a.path("name").asText();
                String aid = id("attribute", key);
                attrs.add(new SharedModel.Member(aid, clean(a.path("name").asText()), clean(fieldType)));
                symbols.add(location(namespace, key, aid, path, a.path("line").asInt()));
                memberCount++;
            }
            var signatures = new HashSet<String>();
            for (JsonNode method : t.node.path("operations")) {
                String methodName = clean(method.path("name").asText());
                var signature = new StringJoiner(",", t.symbol + "#" + methodName + "(", ")");
                for (JsonNode p : method.path("parameters")) signature.add(p.path("type").asText());
                String key = signature.toString();
                if (!signatures.add(key)) throw new CliFailure(CONFLICT, "Duplicate or ambiguous method signature: " + key);
                String mid = id("method", key);
                var params = new ArrayList<SharedModel.Member>();
                int i = 0;
                for (JsonNode p : method.path("parameters")) {
                    String pid = id("parameter", key + ":" + i++);
                    params.add(new SharedModel.Member(pid, clean(p.path("name").asText()), clean(p.path("type").asText())));
                    symbols.add(location(namespace, key + ":" + p.path("name").asText(), pid, path, p.path("line").asInt()));
                    memberCount++;
                }
                methods.add(new SharedModel.Method(mid, methodName, clean(method.path("type").asText()), params));
                symbols.add(location(namespace, key, mid, path, method.path("line").asInt())); memberCount++;
            }
            if (memberCount > MAX_MEMBERS) throw limit("members and parameters", MAX_MEMBERS);
            boolean iface = justKind.equals("interface");
            String classifier = switch (justKind) {
                case "enum" -> "enumeration";
                case "record" -> "record";
                case "interface" -> "interface";
                default -> "class";
            };
            String notes = "Source: " + path + ":" + t.node.path("line").asInt() + "\nSymbol: " + t.symbol + "\nKind: " + justKind;
            definitions.add(new SharedModel.Definition(t.id, modules.get(t.module), classifier, clean(t.node.path("name").asText()), notes,
                    attrs, methods, null, !classifier.equals("class") ? null : t.node.path("abstract").asBoolean() ? Boolean.TRUE : null));
            symbols.add(location(namespace, t.symbol, t.id, path, t.node.path("line").asInt()));
            for (JsonNode ref : t.node.path("refs")) {
                String target = ref.path("target").asText();
                Type other = resolve(types, t, target);
                if (other == null) {
                    diagnostic(diagnostics, "UNRESOLVED_TYPE", path, ref.path("line").asInt(t.node.path("line").asInt()), "Not resolved statically: " + target);
                    continue;
                }
                if (other.id.equals(t.id)) continue;
                String kind = ref.path("kind").asText();
                boolean otherInterface = other.node.path("kind").asText().equals("interface");
                if (kind.equals("realization") && (iface || !otherInterface)) {
                    diagnostic(diagnostics, "AMBIGUOUS_RELATIONSHIP", path, t.node.path("line").asInt(), "Not a resolved class-to-interface implementation: " + target); continue;
                }
                if (kind.equals("generalization") && !iface && otherInterface) kind = "realization";
                if (kind.equals("generalization") && !justKind.equals(other.node.path("kind").asText())) {
                    diagnostic(diagnostics, "AMBIGUOUS_RELATIONSHIP", path, t.node.path("line").asInt(), "Different classifier kinds: " + target);
                    continue;
                }
                edge(relationships, kind, t.id, other.id);
                if (!t.module.equals(other.module)) edge(relationships, "dependency", id("component", t.module), id("component", other.module));
            }
        }
        for (JsonNode u : parsed.path("units")) {
            String module = u.path("module").asText();
            for (JsonNode imported : u.path("moduleImports")) {
                String target = imported.asText();
                String resolved = modules.containsKey(target) ? target : null;
                // Importing a specific classifier also identifies its known source package.
                if (resolved == null && types.containsKey(target)) resolved = types.get(target).module;
                if (resolved != null && !module.equals(resolved)) edge(relationships, "dependency", id("component", module), id("component", resolved));
                else if (resolved == null) diagnostic(diagnostics, "EXTERNAL_OR_UNRESOLVED_IMPORT", u.path("path").asText(), 0, "Import not mapped to an internal module: " + target);
            }
        }
        SourceConfiguration.add(parsed, packages, definitions, relationships, views, diagnostics);
        var calls = SourceBehavior.add(types, modules, definitions, relationships, views, diagnostics);
        // Keep views bounded and share definitions across views. Cross-package edges remain in the global graph.
        for (String module : modules.keySet()) {
            List<String> own = types.values().stream().filter(t -> t.module.equals(module)).map(Type::id).toList();
            for (int offset = 0; offset < own.size(); offset += 60) {
                var shown = new LinkedHashSet<>(own.subList(offset, Math.min(offset + 60, own.size())));
                var original = Set.copyOf(shown);
                for (var edge : relationships.values()) {
                    if (shown.size() >= 100) break;
                    if (original.contains(edge.from())) shown.add(edge.to());
                    if (original.contains(edge.to())) shown.add(edge.from());
                }
                views.add(view(id("class-view", module + ":" + offset), modules.get(module), "class", "Classes " + (offset / 60 + 1), shown, relationships.values()));
            }
        }
        List<String> components = modules.keySet().stream().map(m -> id("component", m)).toList();
        for (int i = 0; i < components.size(); i += 60) {
            var shown = new LinkedHashSet<>(components.subList(i, Math.min(i + 60, components.size())));
            var original = Set.copyOf(shown);
            for (var edge : relationships.values()) {
                if (shown.size() >= 100) break;
                if (original.contains(edge.from())) shown.add(edge.to());
                if (original.contains(edge.to())) shown.add(edge.from());
            }
            views.add(view(id("component-view", Integer.toString(i)), rootPackage, "component", "Modules " + (i / 60 + 1), shown, relationships.values()));
        }
        if (diagnostics.size() >= 2000) diagnostics.add(Map.of("code", "DIAGNOSTIC_LIMIT", "path", "", "line", 0, "message", "Additional diagnostics omitted after 2000 entries."));
        diagnostics.add(Map.of("code", "SYNTAX_ONLY", "path", "", "line", 0, "message", "Static source evidence only. Runtime dispatch, reflection and dynamic calls are unresolved."));
        var model = new SharedModel(2, "project", clean(name), namespace, packages, definitions, List.copyOf(relationships.values()), views);
        model.validate(); model.stable().validate();
        return new Result(model, List.copyOf(diagnostics), symbols, files, parsed.path("units").size(), bytes, calls);
    }

    private static Map<String, Object> location(String namespace, String symbol, String id, String path, int line) {
        String guid = "{" + UUID.nameUUIDFromBytes(("EA Generator IR2\0" + namespace + "\0" + id).getBytes(StandardCharsets.UTF_8)).toString().toUpperCase(Locale.ROOT) + "}";
        return Map.of("symbol", symbol, "id", id, "guid", guid, "path", path, "line", line);
    }
    private static void resolveExports(ObjectNode parsed, Map<String, Type> types) {
        var aliases = new HashMap<String, String>();
        var ambiguous = new HashSet<String>();
        for (JsonNode unit : parsed.path("units")) {
            String prefix = unit.path("module").asText() + ".";
            unit.path("exports").properties().forEach(entry -> {
                String key = prefix + entry.getKey();
                String previous = aliases.putIfAbsent(key, entry.getValue().asText());
                if (previous != null && !previous.equals(entry.getValue().asText())) ambiguous.add(key);
            });
        }
        for (JsonNode unit : parsed.path("units")) {
            var imports = (ObjectNode) unit.path("imports");
            imports.properties().forEach(entry -> {
                String target = entry.getValue().asText();
                var seen = new HashSet<String>();
                while (!types.containsKey(target) && !ambiguous.contains(target) && aliases.containsKey(target)
                        && seen.size() < 32 && seen.add(target)) target = aliases.get(target);
                if (types.containsKey(target)) imports.put(entry.getKey(), target);
                else if (ambiguous.contains(target) || aliases.containsKey(target)) imports.put(entry.getKey(), "");
            });
        }
    }

    static Type resolve(Map<String, Type> types, Type owner, String target) {
        if (target == null || target.isBlank() || target.equals("unknown")) return null;
        if (types.containsKey(owner.symbol + "." + target)) return types.get(owner.symbol + "." + target);
        String local = owner.module + "." + target;
        String imported = owner.unit.path("imports").path(target).asText(null);
        if (imported != null && types.containsKey(imported)) return types.get(imported);
        if (imported != null) return null; // Explicit external import takes precedence over local guesses.
        int dot = target.indexOf('.');
        if (dot > 0) {
            String prefix = owner.unit.path("imports").path(target.substring(0, dot)).asText(null);
            if (prefix != null) return prefix.isEmpty() ? null : types.get(prefix + target.substring(dot));
        }
        if (types.containsKey(local)) return types.get(local);
        return types.get(target);
    }
    static void diagnostic(List<Map<String, Object>> diagnostics, String code, String path, int line, String message) {
        if (diagnostics.size() >= 2000) return;
        var d = Map.<String, Object>of("code", code, "path", path, "line", line, "message", message);
        if (!diagnostics.contains(d)) diagnostics.add(d);
    }
    static void edge(Map<String, SharedModel.Edge> edges, String kind, String from, String to) {
        if (from.equals(to)) return;
        String id = id("edge", kind + "\0" + from + "\0" + to);
        edges.putIfAbsent(id, new SharedModel.Edge(id, kind, from, to, null, null, null, null, null, null));
        if (edges.size() > MAX_EDGES) throw limit("relationships", MAX_EDGES);
    }
    static SharedModel.View view(String id, String pkg, String kind, String name, Set<String> shown, Collection<SharedModel.Edge> edges) {
        return new SharedModel.View(id, pkg, kind, name, shown.stream().map(e -> new SharedModel.Placement(e, null, null)).toList(),
                edges.stream().filter(e -> shown.contains(e.from()) && shown.contains(e.to())).map(SharedModel.Edge::id).toList());
    }
}
