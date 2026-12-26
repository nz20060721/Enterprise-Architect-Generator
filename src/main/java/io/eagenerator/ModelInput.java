package io.eagenerator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.type.LogicalType;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static io.eagenerator.CliFailure.Code.*;
import static io.eagenerator.UmlModel.*;

final class ModelInput {
    static final String SCHEMA = "/schema/ea-generator.schema.json";
    static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .withCoercionConfig(LogicalType.Textual, config -> config
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail))
            .build();

    record Parsed(String inputFormat, UmlModel model) {}
    private record Legacy(String model, String packageName, String diagram,
                          List<LegacyElement> actors, List<LegacyElement> useCases,
                          List<Relationship> relationships) {}
    private record LegacyElement(String id, String name, String notes, Layout layout) {}
    private record DiagramName(String packageName, String diagram) {}
    private record LinkKey(String type, String from, String to) {
        static LinkKey of(Relationship link) {
            if ("association".equals(link.type()) && link.from().compareTo(link.to()) > 0) {
                return new LinkKey(link.type(), link.to(), link.from());
            }
            return new LinkKey(link.type(), link.from(), link.to());
        }
    }

    static Parsed read(Path file) throws IOException {
        JsonNode root;
        try (var input = Files.newInputStream(file)) {
            root = JSON.readTree(input);
        } catch (JsonProcessingException e) {
            throw new CliFailure(INVALID_JSON, e.getOriginalMessage());
        }
        if (root == null || root.isMissingNode()) {
            throw new CliFailure(INVALID_JSON, "The model file is empty.");
        }
        return parse(root);
    }

    static Parsed parse(JsonNode root) throws JsonProcessingException {
        if (!(root instanceof ObjectNode object)) {
            throw invalid("", "The JSON root must be an object.");
        }
        if (root.path("irVersion").isNumber() && root.path("irVersion").decimalValue().compareTo(BigDecimal.valueOf(2)) == 0) {
            return new Parsed("ir-v2", SharedModel.parse(object).expand());
        }
        return root.has("irVersion") || root.has("kind") || root.has("elements") || root.has("diagrams")
                ? readIr(object) : readLegacy(object);
    }

    private static Parsed readIr(ObjectNode root) throws JsonProcessingException {
        JsonNode version = root.path("irVersion");
        // JSON Schema treats 1 and 1.0 as the same integer value.
        if (!version.isNumber()) {
            throw invalid("/irVersion", "irVersion must be the number 1.");
        }
        if (version.decimalValue().compareTo(BigDecimal.ONE) != 0) {
            throw new CliFailure(UNSUPPORTED_IR_VERSION, "Supported IR versions: 1 and 2.", "/irVersion");
        }
        String kind = root.path("kind").textValue();
        String name = bind(root.path("model"), String.class, "/model");
        requireName(name, "/model");
        List<Diagram> diagrams = new ArrayList<>();
        if (PROJECT.equals(kind)) {
            root.fieldNames().forEachRemaining(field -> {
                if (!Set.of("irVersion", "kind", "model", "diagrams").contains(field)) {
                    throw invalid("/" + pointer(field), "Unknown project property: " + field);
                }
            });
            JsonNode entries = root.path("diagrams");
            if (!entries.isArray() || entries.isEmpty()) {
                throw invalid("/diagrams", "Provide an array with at least one diagram.");
            }
            Set<DiagramName> names = new HashSet<>();
            for (int i = 0; i < entries.size(); i++) {
                String path = "/diagrams/" + i;
                Diagram diagram = readDiagram(entries.get(i), path);
                if (!names.add(new DiagramName(diagram.packageName(), diagram.diagram()))) {
                    throw invalid(path + "/diagram", "The diagram name must be unique within its package.");
                }
                diagrams.add(diagram);
            }
        } else {
            ObjectNode single = root.deepCopy();
            single.remove(List.of("irVersion", "model"));
            diagrams.add(readDiagram(single, ""));
        }
        return new Parsed("ir", new UmlModel(VERSION, kind, name, diagrams));
    }

    static Diagram readDiagram(JsonNode input, String path) throws JsonProcessingException {
        return readDiagram(input, path, false);
    }

    static Diagram readDiagram(JsonNode input, String path, boolean shared) throws JsonProcessingException {
        if (!input.isObject()) {
            throw invalid(path, "A diagram must be an object.");
        }
        DiagramKind kind = DiagramKind.fromId(input.path("kind").textValue());
        if (kind == null) {
            throw invalid(path + "/kind", "Diagram kind must be use-case, class, component, sequence, activity, state-machine, or deployment.");
        }
        for (String field : List.of("elements", "relationships")) {
            if (!input.path(field).isArray()) {
                throw invalid(path + "/" + field, field + " must be an array.");
            }
        }
        validateLayouts(input.path("elements"), path + "/elements", kind.supportsLayout());
        Diagram diagram = bind(input, Diagram.class, path);
        Map<String, String> kinds = new HashMap<>();
        for (int i = 0; i < diagram.elements().size(); i++) {
            String elementPath = path + "/elements/" + i;
            Element element = diagram.elements().get(i);
            index(element, elementPath, kind, kinds);
            validateLayoutBounds(element, elementPath + "/layout");
            JsonNode fields = input.path("elements").get(i);
            if (kind != DiagramKind.ACTIVITY_DIAGRAM) rejectFields(fields, elementPath, List.of("lane"));
            if (!shared && Set.of("enumeration", "record").contains(element.kind())) {
                throw invalid(elementPath + "/kind", "Use IR v2 for enumeration and record.");
            }
            if (kind == DiagramKind.CLASS_DIAGRAM || shared && INTERFACE.equals(element.kind())) {
                validateMembers(element, elementPath);
            } else {
                rejectFields(fields, elementPath, List.of("attributes", "operations"));
            }
        }
        if (!shared && kind == DiagramKind.USE_CASE_DIAGRAM && (!kinds.containsValue(ACTOR) || !kinds.containsValue(USE_CASE))) {
            throw invalid(path + "/elements", "At least one actor and one use case are required.");
        }
        if (kinds.isEmpty()) {
            throw invalid(path + "/elements", "At least one element is required.");
        }
        if (!shared && kind == DiagramKind.COMPONENT_DIAGRAM && !kinds.containsValue(COMPONENT)) {
            throw invalid(path + "/elements", "At least one component is required.");
        }
        for (Element element : diagram.elements()) {
            if (element.lane() == null) continue;
            if (kind != DiagramKind.ACTIVITY_DIAGRAM || "partition".equals(element.kind())
                    || !"partition".equals(kinds.get(element.lane()))) {
                throw invalid(path + "/elements", "lane must identify an activity partition in the same diagram.");
            }
        }
        validateDiagram(diagram, kind, kinds, input.path("relationships"), path);
        if (kind == DiagramKind.ACTIVITY_DIAGRAM) validateSynchronization(diagram, path);
        return diagram;
    }

    private static Parsed readLegacy(ObjectNode root) throws JsonProcessingException {
        validateLayouts(root.path("actors"), "/actors", true);
        validateLayouts(root.path("useCases"), "/useCases", true);
        Legacy input = bind(root, Legacy.class, "");
        List<Element> elements = new ArrayList<>();
        Map<String, String> kinds = new HashMap<>();
        addLegacy(input.actors(), "/actors", ACTOR, elements, kinds);
        addLegacy(input.useCases(), "/useCases", USE_CASE, elements, kinds);
        requireName(input.model(), "/model");
        var diagram = new Diagram(DiagramKind.USE_CASE_DIAGRAM.id, input.packageName(), input.diagram(),
                elements, input.relationships());
        validateDiagram(diagram, DiagramKind.USE_CASE_DIAGRAM, kinds, root.path("relationships"), "");
        return new Parsed("legacy", new UmlModel(VERSION, diagram.kind(), input.model(), List.of(diagram)));
    }

    private static void addLegacy(List<LegacyElement> group, String path, String kind,
                                  List<Element> elements, Map<String, String> kinds) {
        if (group == null || group.isEmpty()) {
            throw invalid(path, "An array with at least one element is required.");
        }
        for (int i = 0; i < group.size(); i++) {
            LegacyElement entry = group.get(i);
            Element element = entry == null ? null : new Element(entry.id(), kind, entry.name(), entry.notes(),
                    null, null, null, entry.layout());
            index(element, path + "/" + i, DiagramKind.USE_CASE_DIAGRAM, kinds);
            validateLayoutBounds(element, path + "/" + i + "/layout");
            elements.add(element);
        }
    }

    static void validateLayouts(JsonNode elements, String path, boolean supported) {
        if (!elements.isArray()) return;
        for (int i = 0; i < elements.size(); i++) {
            JsonNode layout = elements.get(i).path("layout");
            if (layout.isMissingNode()) continue;
            String at = path + "/" + i + "/layout";
            if (!supported) throw invalid(at, "Layout is supported on use case, class, and component diagrams.");
            if (!layout.isObject() || layout.isEmpty()) throw invalid(at, "Layout must be a nonempty object.");
            for (var names = layout.fieldNames(); names.hasNext();) {
                String field = names.next();
                boolean size = "width".equals(field) || "height".equals(field);
                if (!size && !"x".equals(field) && !"y".equals(field)) {
                    throw invalid(at + "/" + pointer(field), "Unknown layout property: " + field);
                }
                JsonNode value = layout.path(field);
                int min = size ? 1 : -Integer.MAX_VALUE;
                if (!value.isNumber() || !value.canConvertToExactIntegral() || !value.canConvertToInt()
                        || value.intValue() < min) {
                    throw invalid(at + "/" + field, "Expected an integer from " + min + " to " + Integer.MAX_VALUE + ".");
                }
            }
            if (layout.has("x") != layout.has("y")) {
                throw invalid(at + (layout.has("x") ? "/y" : "/x"), "Specify x and y together.");
            }
        }
    }

    private static void validateLayoutBounds(Element element, String path) {
        Layout layout = element.layout();
        if (layout == null) return;
        int width = layout.width() == null ? DiagramLayout.defaultWidth(element) : layout.width();
        int height = layout.height() == null ? DiagramLayout.defaultHeight(element) : layout.height();
        // Automatic placement needs at least one valid position, including at the page origin.
        long x = layout.x() == null ? 0 : layout.x();
        long y = layout.y() == null ? 0 : layout.y();
        if (x + width > Integer.MAX_VALUE) throw invalid(path + "/width", "The right edge exceeds the EA coordinate range.");
        if (y + height > Integer.MAX_VALUE) throw invalid(path + "/height", "The bottom edge exceeds the EA coordinate range.");
    }

    private static void index(Element element, String path, DiagramKind kind, Map<String, String> kinds) {
        if (element == null) {
            throw invalid(path, "An element must be an object.");
        }
        if (element.id() == null || element.id().isBlank() || !element.id().equals(element.id().strip())) {
            throw invalid(path + "/id", "An ID must be nonempty and have no surrounding whitespace.");
        }
        if (element.kind() == null || !kind.elementKinds.contains(element.kind())) {
            throw invalid(path + "/kind", "Invalid element kind for a " + kind.id + " diagram.");
        }
        requireName(element.name(), path + "/name");
        if (kinds.putIfAbsent(element.id(), element.kind()) != null) {
            throw invalid(path + "/id", "Duplicate element ID: " + element.id());
        }
    }

    private static void validateMembers(Element element, String path) {
        if (element.attributes() != null) {
            for (int i = 0; i < element.attributes().size(); i++) {
                Attribute attribute = element.attributes().get(i);
                String at = path + "/attributes/" + i;
                if (attribute == null) throw invalid(at, "An attribute must be an object.");
                validateMember(attribute.name(), attribute.type(), at);
            }
        }
        if (element.operations() != null) {
            for (int i = 0; i < element.operations().size(); i++) {
                Operation operation = element.operations().get(i);
                String at = path + "/operations/" + i;
                if (operation == null) throw invalid(at, "An operation must be an object.");
                validateMember(operation.name(), operation.type(), at);
                if (operation.parameters() == null) continue;
                for (int j = 0; j < operation.parameters().size(); j++) {
                    Parameter parameter = operation.parameters().get(j);
                    String param = at + "/parameters/" + j;
                    if (parameter == null) throw invalid(param, "A parameter must be an object.");
                    validateMember(parameter.name(), parameter.type(), param);
                }
            }
        }
    }

    private static void validateMember(String name, String type, String path) {
        requireName(name, path + "/name");
        requireName(type, path + "/type");
    }

    static void validateDiagram(Diagram diagram, DiagramKind kind, Map<String, String> kinds,
                                        JsonNode originalLinks, String path) {
        requireName(diagram.packageName(), path + "/packageName");
        requireName(diagram.diagram(), path + "/diagram");
        List<Relationship> links = diagram.relationships();
        if (links == null) {
            throw invalid(path + "/relationships", "relationships must be an array (use [] for none).");
        }
        Set<LinkKey> seen = new HashSet<>();
        for (int i = 0; i < links.size(); i++) {
            String at = path + "/relationships/" + i;
            Relationship link = links.get(i);
            if (link == null) throw invalid(at, "A relationship must be an object.");
            String from = kinds.get(link.from());
            String to = kinds.get(link.to());
            if (from == null) throw invalid(at + "/from", "Source ID must identify an element in this diagram.");
            if (to == null || (link.from().equals(link.to()) && kind != DiagramKind.SEQUENCE_DIAGRAM
                    && !(kind == DiagramKind.STATE_DIAGRAM && "state".equals(from)))) {
                throw invalid(at + "/to", "Target ID must identify a different element in this diagram.");
            }
            if (link.type() == null || !kind.relationshipTypes.contains(link.type())) {
                throw invalid(at + "/type", "Invalid relationship type for a " + kind.id + " diagram.");
            }
            validateRelationshipFields(kind, link, originalLinks.get(i), at);
            switch (kind) {
                case USE_CASE_DIAGRAM -> {
                    if ("association".equals(link.type())) {
                        if (!(ACTOR.equals(from) && USE_CASE.equals(to) || USE_CASE.equals(from) && ACTOR.equals(to))) throw invalid(at, "association requires an actor and a use case.");
                    } else if ("generalization".equals(link.type())) {
                        if (!from.equals(to) || !Set.of(ACTOR, USE_CASE).contains(from)) throw invalid(at, "generalization requires actors or use cases of the same kind.");
                    } else if (!USE_CASE.equals(from) || !USE_CASE.equals(to)) {
                        throw invalid(at, link.type() + " requires two use cases.");
                    }
                    rejectFields(originalLinks.get(i), at, List.of("name", "sourceMultiplicity", "targetMultiplicity"));
                }
                case CLASS_DIAGRAM -> {
                    if ("realization".equals(link.type()) && (!Set.of(CLASS, "record", "enumeration").contains(from) || !INTERFACE.equals(to))) {
                        throw invalid(at, "realization requires a class and target interface.");
                    }
                    if ("generalization".equals(link.type()) && !from.equals(to)) throw invalid(at, "generalization requires classifiers of the same kind.");
                    if (link.name() != null) requireName(link.name(), at + "/name");
                    if (link.sourceMultiplicity() != null) requireName(link.sourceMultiplicity(), at + "/sourceMultiplicity");
                    if (link.targetMultiplicity() != null) requireName(link.targetMultiplicity(), at + "/targetMultiplicity");
                }
                case SEQUENCE_DIAGRAM -> { }
                case ACTIVITY_DIAGRAM, STATE_DIAGRAM -> {
                    if ("partition".equals(from) || "partition".equals(to)) {
                        throw invalid(at, "A control flow cannot connect a partition container.");
                    }
                    if ("final".equals(from) || "initial".equals(to)) {
                        throw invalid(at, "A final node cannot have outgoing edges and an initial node cannot receive edges.");
                    }
                    if ("objectFlow".equals(link.type()) && !"object".equals(from) && !"object".equals(to)) {
                        throw invalid(at, "objectFlow requires an object node.");
                    }
                }
                case DEPLOYMENT_DIAGRAM -> {
                    if ("deploy".equals(link.type())) {
                        if (!"artifact".equals(from) || "artifact".equals(to)) {
                            throw invalid(at, "deploy runs from an artifact to a deployment target.");
                        }
                    } else if ("artifact".equals(from) || "artifact".equals(to)) {
                        throw invalid(at, "A communication path connects deployment targets.");
                    }
                }
                case COMPONENT_DIAGRAM -> {
                    if ("realization".equals(link.type()) && (!COMPONENT.equals(from) || !INTERFACE.equals(to))) {
                        throw invalid(at, "realization must run from a component to an interface.");
                    }
                    rejectFields(originalLinks.get(i), at, List.of("name", "sourceMultiplicity", "targetMultiplicity"));
                }
            }
            if (kind != DiagramKind.SEQUENCE_DIAGRAM && kind != DiagramKind.STATE_DIAGRAM
                    && !seen.add(LinkKey.of(link))) throw invalid(at, "Duplicate relationship.");
        }
    }

    private static void validateSynchronization(Diagram diagram, String path) {
        Map<String, Long> incoming = diagram.relationships().stream()
                .collect(Collectors.groupingBy(Relationship::to, Collectors.counting()));
        Map<String, Long> outgoing = diagram.relationships().stream()
                .collect(Collectors.groupingBy(Relationship::from, Collectors.counting()));
        for (Element element : diagram.elements()) {
            long in = incoming.getOrDefault(element.id(), 0L);
            long out = outgoing.getOrDefault(element.id(), 0L);
            if (("fork".equals(element.kind()) && (in != 1 || out < 2))
                    || ("join".equals(element.kind()) && (in < 2 || out != 1))) {
                throw invalid(path + "/relationships", "A fork needs one incoming and multiple outgoing flows. "
                        + "A join needs multiple incoming and one outgoing flow.");
            }
        }
    }

    private static void validateRelationshipFields(DiagramKind kind, Relationship link, JsonNode input, String path) {
        if (kind != DiagramKind.CLASS_DIAGRAM) {
            rejectFields(input, path, List.of("sourceMultiplicity", "targetMultiplicity"));
        }
        if (kind != DiagramKind.STATE_DIAGRAM) {
            rejectFields(input, path, List.of("event", "effect"));
        }
        if (kind != DiagramKind.ACTIVITY_DIAGRAM && kind != DiagramKind.STATE_DIAGRAM) {
            rejectFields(input, path, List.of("guard"));
        }
        if (kind == DiagramKind.SEQUENCE_DIAGRAM || kind == DiagramKind.DEPLOYMENT_DIAGRAM) {
            if (link.name() != null) requireName(link.name(), path + "/name");
        } else if (kind != DiagramKind.CLASS_DIAGRAM) {
            rejectFields(input, path, List.of("name"));
        }
        if (link.guard() != null) requireName(link.guard(), path + "/guard");
        if (link.event() != null) requireName(link.event(), path + "/event");
        if (link.effect() != null) requireName(link.effect(), path + "/effect");
    }

    private static void rejectFields(JsonNode node, String path, List<String> fields) {
        for (String field : fields) {
            if (node.has(field)) throw invalid(path + "/" + field, "Property " + field + " is not valid here.");
        }
    }

    static <T> T bind(JsonNode input, Class<T> type, String prefix) throws JsonProcessingException {
        try {
            return JSON.treeToValue(input, type);
        } catch (JsonMappingException e) {
            String path = e.getPath().stream()
                    .map(ref -> ref.getFieldName() == null ? Integer.toString(ref.getIndex()) : pointer(ref.getFieldName()))
                    .collect(Collectors.joining("/"));
            throw invalid(path.isEmpty() ? prefix : prefix + "/" + path, e.getOriginalMessage());
        }
    }

    private static String pointer(String field) {
        return field.replace("~", "~0").replace("/", "~1");
    }

    static void requireName(String name, String path) {
        if (name == null || name.isBlank() || name.length() > 255 || name.codePoints().anyMatch(Character::isISOControl)) {
            throw invalid(path, "Expected a name of 1 to 255 UTF-16 code units without control characters.");
        }
    }

    private static CliFailure invalid(String path, String message) {
        return new CliFailure(INVALID_MODEL, message, path);
    }
}
