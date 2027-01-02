package io.eagenerator;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;

import static io.eagenerator.SourceAnalyzer.*;
import static io.eagenerator.SharedModel.*;

/** Calls are resolved only against declarations in the scanned graph. Each sequence is one straight-line path. */
final class SourceBehavior {
    private record MethodBody(Type owner, JsonNode method, String key) {
        String name() { return method.path("name").asText(); }
        String path() { return owner.unit().path("path").asText(); }
    }

    private final Map<String, Type> types;
    private final Map<String, String> packages;
    private final List<Definition> elements;
    private final Map<String, Edge> edges;
    private final List<View> views;
    private final List<Map<String, Object>> diagnostics;
    private final Map<JsonNode, MethodBody> calls = new IdentityHashMap<>();
    private final List<Map<String, Object>> resolved = new ArrayList<>();

    private SourceBehavior(Map<String, Type> types, Map<String, String> packages, List<Definition> elements,
                           Map<String, Edge> edges, List<View> views, List<Map<String, Object>> diagnostics) {
        this.types = types;
        this.packages = packages;
        this.elements = elements;
        this.edges = edges;
        this.views = views;
        this.diagnostics = diagnostics;
    }

    static List<Map<String, Object>> add(Map<String, Type> types, Map<String, String> packages, List<Definition> elements,
                    Map<String, Edge> edges, List<View> views, List<Map<String, Object>> diagnostics) {
        var graph = new SourceBehavior(types, packages, elements, edges, views, diagnostics);
        var methods = new ArrayList<MethodBody>();
        var index = new HashMap<String, List<MethodBody>>();
        for (Type owner : types.values()) for (JsonNode operation : owner.node().path("operations")) {
            var signature = new StringJoiner(",", owner.symbol() + "#" + operation.path("name").asText() + "(", ")");
            for (JsonNode parameter : operation.path("parameters")) signature.add(parameter.path("type").asText());
            var body = new MethodBody(owner, operation, signature.toString());
            methods.add(body);
            index.computeIfAbsent(owner.symbol() + "#" + body.name(), key -> new ArrayList<>()).add(body);
        }
        for (var body : methods) graph.resolveCalls(body, index);
        for (var body : methods) {
            var events = body.method.path("flow");
            if (events.isEmpty()) continue;
            boolean branch = false, unsupported = false;
            int actions = 0;
            for (var event : events) {
                String kind = event.path("kind").asText();
                if (kind.equals("if") || kind.equals("loop")) branch = true;
                if (kind.equals("unsupported")) unsupported = true;
                if (Set.of("call", "action", "return", "local").contains(kind)) actions++;
            }
            if (unsupported || events.size() > 120) {
                graph.warn(body, body.method, "FLOW_SKIPPED", "Unsupported or oversized control flow: " + body.key);
                continue;
            }
            if (branch || actions >= 2) graph.new Activity(body).build();
            graph.new Sequence(body).build();
        }
        return List.copyOf(graph.resolved);
    }

    private void warn(MethodBody body, JsonNode event, String code, String message) {
        diagnostic(diagnostics, code, body.path(), event.path("line").asInt(), message);
    }

    private void resolveCalls(MethodBody body, Map<String, List<MethodBody>> index) {
        var locals = new HashMap<String, String>();
        for (var param : body.method.path("parameters")) locals.put(param.path("name").asText(), param.path("type").asText());
        for (var event : body.method.path("flow")) {
            String kind = event.path("kind").asText();
            if (kind.equals("local")) {
                String type = event.path("type").asText();
                String constructor = event.path("constructor").asText("");
                if (type.equals("unknown") && resolve(types, body.owner, constructor) != null) type = constructor;
                locals.put(event.path("name").asText(), type);
                continue;
            }
            if (!kind.equals("call")) continue;
            String receiver = event.path("receiver").asText();
            String name = event.path("name").asText();
            Type target = receiver(body, locals, receiver);
            if (receiver.isEmpty() && !body.method.path("implicitReceiver").asBoolean(true)) target = null;
            var matches = target == null ? List.<MethodBody>of() : index.getOrDefault(target.symbol() + "#" + name, List.of())
                    .stream().filter(m -> m.method.path("parameters").size() == event.path("arity").asInt()).toList();
            if (matches.size() > 1 && event.has("argumentTypes")) {
                matches = matches.stream().filter(m -> matchesTypes(m, event.path("argumentTypes"), locals)).toList();
            }
            if (matches.size() != 1) {
                warn(body, event, "UNRESOLVED_CALL", "Unresolved or ambiguous call: " + display(event));
                continue;
            }
            if (resolved.size() >= MAX_MEMBERS) throw limit("resolved calls", MAX_MEMBERS);
            var callee = matches.get(0);
            calls.put(event, callee);
            resolved.add(Map.of("caller", body.key, "callee", callee.key, "path", body.path(), "line", event.path("line").asInt()));
            edge(edges, "dependency", body.owner.id(), target.id());
            if (!body.owner.module().equals(target.module())) {
                edge(edges, "dependency", id("component", body.owner.module()), id("component", target.module()));
            }
        }
    }

    private static boolean matchesTypes(MethodBody method, JsonNode hints, Map<String, String> locals) {
        for (int i = 0; i < hints.size(); i++) {
            String type = hints.path(i).asText();
            if (type.startsWith("variable:")) type = locals.getOrDefault(type.substring(9), "");
            if (type.equals("unknown")) continue;
            if (!type.isEmpty() && !type.equals(method.method.path("parameters").path(i).path("type").asText())) return false;
        }
        return true;
    }

    private Type receiver(MethodBody body, Map<String, String> locals, String receiver) {
        Type owner = body.owner;
        if (Set.of("", "this", "self", "cls").contains(receiver)) return owner;
        String field = receiver.replaceFirst("^(this|self|cls)\\.", "");
        if (receiver.equals(field) && locals.containsKey(field)) return resolve(types, owner, receiverType(locals.get(field)));
        if (receiver.equals(field) && !body.method.path("implicitReceiver").asBoolean(true)) return resolve(types, owner, receiver);
        for (var attribute : owner.node().path("attributes")) {
            if (attribute.path("name").asText().equals(field)) return resolve(types, owner, receiverType(attribute.path("type").asText()));
        }
        return resolve(types, owner, receiver);
    }

    private static String receiverType(String hint) {
        String type = hint.replaceFirst("^[*&]+", "").strip();
        int generic = type.indexOf('<');
        if (generic > 0 && type.endsWith(">")) return type.substring(0, generic).strip();
        int bracket = type.indexOf('[');
        if (bracket > 0 && type.endsWith("]") && bracket < type.length() - 2) return type.substring(0, bracket).strip();
        return type;
    }

    private static String display(JsonNode event) {
        String receiver = event.path("receiver").asText();
        String name = event.path("name").asText();
        return receiver.isEmpty() ? name : receiver + "." + name;
    }

    private abstract class Diagram {
        final MethodBody root;
        final String kind;
        final String scope;
        final List<Placement> placements = new ArrayList<>();
        final List<String> links = new ArrayList<>();

        Diagram(MethodBody root, String kind) {
            this.root = root;
            this.kind = kind;
            this.scope = kind + ":" + root.key;
        }

        String node(String key, String type, String label, String notes) {
            if (elements.size() >= MAX_MEMBERS) throw limit("source graph elements", MAX_MEMBERS);
            String node = id("flow", scope + ":" + key);
            if (label.length() > 255) {
                notes = label + "\n" + java.util.Objects.toString(notes, "");
                label = label.substring(0, label.offsetByCodePoints(0, 120)) + "…";
            }
            elements.add(new Definition(node, packages.get(root.owner.module()), type, clean(label), notes, null, null, null, null));
            placements.add(new Placement(node, null, null));
            return node;
        }

        void link(String from, String to, String label, String guard) {
            if (edges.size() >= MAX_EDGES) throw limit("relationships", MAX_EDGES);
            String key = id("flow-edge", scope + ":" + links.size() + ":" + from + ":" + to);
            edges.put(key, new Edge(key, kind.equals("sequence") ? "message" : "controlFlow", from, to,
                    label, null, null, guard, null, null));
            links.add(key);
        }

        void finish() {
            String title = root.owner.node().path("name").asText() + "." + root.name() + " " + kind + " " + id("method", root.key).substring(7, 15);
            if (title.length() > 255) title = kind + " " + id("method", root.key).substring(7);
            views.add(new View(id("flow-view", scope), packages.get(root.owner.module()), kind, clean(title), placements, links));
        }
    }

    private final class Sequence extends Diagram {
        private final Map<Type, String> lines = new LinkedHashMap<>();

        Sequence(MethodBody body) { super(body, "sequence"); }

        private String lifeline(Type type) {
            return lines.computeIfAbsent(type, t -> node(t.symbol(), "lifeline", t.node().path("name").asText(), t.symbol()));
        }

        void build() {
            trace(root, new HashSet<>());
            if (!links.isEmpty()) finish();
        }

        private void trace(MethodBody body, Set<MethodBody> stack) {
            if (stack.size() >= 8 || !stack.add(body)) {
                warn(body, body.method, "CALL_DEPTH", "Recursive or deep call path stopped: " + body.key);
                return;
            }
            for (var event : body.method.path("flow")) {
                String tag = event.path("kind").asText();
                if (Set.of("return", "if", "loop", "unsupported").contains(tag)) break;
                if (!tag.equals("call")) continue;
                MethodBody target = calls.get(event);
                if (target == null) continue;
                if (links.size() >= 40) {
                    warn(body, event, "CALL_LIMIT", "Sequence truncated at 40 messages.");
                    break;
                }
                link(lifeline(body.owner), lifeline(target.owner), target.name() + "()", null);
                trace(target, stack);
            }
            stack.remove(body);
        }
    }

    private record Exit(String node, String guard) {}

    private final class Activity extends Diagram {
        private final JsonNode events;
        private int cursor;
        private String end;

        Activity(MethodBody body) {
            super(body, "activity");
            events = body.method.path("flow");
        }

        void build() {
            String start = node("start", "initial", "Start", null);
            end = node("end", "final", "End", null);
            connect(block(new Exit(start, null)), end);
            finish();
        }

        private void connect(Exit exit, String target) {
            if (exit != null) link(exit.node, target, null, exit.guard);
        }

        private Exit block(Exit previous) {
            while (cursor < events.size()) {
                JsonNode event = events.get(cursor);
                String tag = event.path("kind").asText();
                if (tag.equals("end") || tag.equals("else")) break;
                int number = cursor++;
                if (previous == null) {
                    if (tag.equals("if") || tag.equals("loop")) skipBlock();
                    continue;
                }
                String notes = root.path() + ":" + event.path("line").asInt();
                if (tag.equals("if") || tag.equals("loop")) {
                    String decision = node("d" + number, "decision", display(event), notes);
                    connect(previous, decision);
                    Exit yes = block(new Exit(decision, "true"));
                    Exit no = new Exit(decision, "false");
                    if (events.path(cursor).path("kind").asText().equals("else")) {
                        cursor++;
                        no = block(no);
                    }
                    cursor++;
                    if (tag.equals("loop")) {
                        if (yes != null && yes.node.equals(decision)) {
                            String action = node("empty" + number, "action", "Continue", null);
                            connect(yes, action);
                            yes = new Exit(action, null);
                        }
                        connect(yes, decision);
                        previous = no;
                    } else if (yes == null || no == null) previous = yes == null ? no : yes;
                    else {
                        String merge = node("m" + number, "merge", "Merge", null);
                        connect(yes, merge);
                        connect(no, merge);
                        previous = new Exit(merge, null);
                    }
                } else {
                    String label = display(event);
                    if (tag.equals("call")) label += "()";
                    String action = node("a" + number, "action", label, notes);
                    connect(previous, action);
                    previous = new Exit(action, null);
                    if (tag.equals("return")) {
                        connect(previous, end);
                        previous = null;
                    }
                }
            }
            return previous;
        }

        private void skipBlock() {
            int depth = 1;
            while (cursor < events.size() && depth > 0) {
                String tag = events.get(cursor++).path("kind").asText();
                if (tag.equals("if") || tag.equals("loop")) depth++;
                if (tag.equals("end")) depth--;
            }
        }
    }
}
