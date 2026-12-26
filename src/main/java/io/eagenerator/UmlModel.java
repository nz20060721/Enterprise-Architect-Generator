package io.eagenerator;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;

record UmlModel(int irVersion, String kind, String model, List<Diagram> diagrams,
                @JsonInclude(NON_NULL) SharedModel shared) {
    static final int VERSION = 1;
    static final String PROJECT = "project";
    static final String ACTOR = "actor";
    static final String USE_CASE = "useCase";
    static final String CLASS = "class";
    static final String COMPONENT = "component";
    static final String INTERFACE = "interface";

    UmlModel {
        diagrams = List.copyOf(diagrams);
    }

    UmlModel(int irVersion, String kind, String model, List<Diagram> diagrams) {
        this(irVersion, kind, model, diagrams, null);
    }

    enum DiagramKind {
        USE_CASE_DIAGRAM("use-case", "Use Case", Set.of(ACTOR, USE_CASE, "boundary"), Set.of("association", "include", "extend", "generalization")),
        CLASS_DIAGRAM("class", "Logical", Set.of(CLASS, INTERFACE, "enumeration", "record"), Set.of("association", "generalization", "aggregation", "composition", "dependency", "realization")),
        COMPONENT_DIAGRAM("component", "Component", Set.of(COMPONENT, INTERFACE, "port"), Set.of("dependency", "realization")),
        SEQUENCE_DIAGRAM("sequence", "Sequence", Set.of("lifeline", ACTOR), Set.of("message", "asyncMessage", "reply")),
        ACTIVITY_DIAGRAM("activity", "Activity", Set.of("action", "initial", "final", "decision", "merge", "fork", "join", "partition", "object"),
                Set.of("controlFlow", "objectFlow")),
        STATE_DIAGRAM("state-machine", "Statechart", Set.of("state", "initial", "final"), Set.of("transition")),
        DEPLOYMENT_DIAGRAM("deployment", "Deployment", Set.of("node", "device", "executionEnvironment", "artifact"),
                Set.of("deploy", "communicationPath"));

        final String id;
        final String eaType;
        final Set<String> elementKinds;
        final Set<String> relationshipTypes;

        DiagramKind(String id, String eaType, Set<String> elementKinds, Set<String> relationshipTypes) {
            this.id = id;
            this.eaType = eaType;
            this.elementKinds = elementKinds;
            this.relationshipTypes = relationshipTypes;
        }

        static DiagramKind fromEaType(String type) {
            return Arrays.stream(values()).filter(kind -> kind.eaType.equals(type)).findFirst().orElse(null);
        }

        static DiagramKind fromId(String id) {
            return Arrays.stream(values()).filter(kind -> kind.id.equals(id)).findFirst().orElse(null);
        }

        boolean supportsLayout() {
            return true;
        }
    }

    record Diagram(String kind, String packageName, String diagram, List<Element> elements,
                   List<Relationship> relationships) {}

    record SingleDiagram(int irVersion, String kind, String model, String packageName, String diagram,
                         List<Element> elements, List<Relationship> relationships) {}

    Object canonical() {
        if (shared != null) return shared;
        if (PROJECT.equals(kind)) return this;
        Diagram only = diagrams.get(0);
        return new SingleDiagram(irVersion, kind, model, only.packageName(), only.diagram(),
                only.elements(), only.relationships());
    }

    record Element(String id, String kind, String name, String notes,
                   @JsonInclude(NON_NULL) List<Attribute> attributes,
                   @JsonInclude(NON_NULL) List<Operation> operations,
                   @JsonInclude(NON_NULL) String lane,
                   @JsonInclude(NON_NULL) Layout layout) {
        int memberCount() {
            return (attributes == null ? 0 : attributes.size()) + (operations == null ? 0 : operations.size());
        }
    }

    @JsonInclude(NON_NULL)
    record Layout(Integer x, Integer y, Integer width, Integer height) {}

    record Attribute(String name, String type) {}

    record Operation(String name, String type, @JsonInclude(NON_NULL) List<Parameter> parameters) {}

    record Parameter(String name, String type) {}

    record Relationship(String type, String from, String to,
                        @JsonInclude(NON_NULL) String name,
                        @JsonInclude(NON_NULL) String sourceMultiplicity,
                        @JsonInclude(NON_NULL) String targetMultiplicity,
                        @JsonInclude(NON_NULL) String guard,
                        @JsonInclude(NON_NULL) String event,
                        @JsonInclude(NON_NULL) String effect) {}
}
