package io.eagenerator;

import java.util.List;
import java.util.Map;

import static io.eagenerator.UmlModel.*;

final class NativeUml {
    record NodeType(String name, int subtype) {}

    static NodeType node(DiagramKind diagram, String kind) {
        return switch (kind) {
            case ACTOR -> type("Actor");
            case USE_CASE -> type("UseCase");
            case CLASS -> type("Class");
            case "enumeration" -> type("Enumeration");
            case "record" -> type("Class");
            case COMPONENT -> type("Component");
            case INTERFACE -> type("Interface");
            case "boundary" -> type("Boundary");
            case "port" -> type("Port");
            case "object" -> type("Object");
            case "lifeline" -> type("Sequence");
            case "action" -> type("Action");
            case "initial" -> new NodeType("StateNode", diagram == DiagramKind.ACTIVITY_DIAGRAM ? 100 : 3);
            case "final" -> new NodeType("StateNode", diagram == DiagramKind.ACTIVITY_DIAGRAM ? 101 : 4);
            case "decision" -> type("Decision");
            case "merge" -> type("MergeNode");
            case "fork", "join" -> type("Synchronization");
            case "partition" -> type("ActivityPartition");
            case "state" -> type("State");
            case "node" -> type("Node");
            case "device" -> type("Device");
            case "executionEnvironment" -> type("ExecutionEnvironment");
            case "artifact" -> type("Artifact");
            default -> throw new IllegalArgumentException("Unknown element kind: " + kind);
        };
    }

    private static NodeType type(String name) {
        return new NodeType(name, 0);
    }

    static String connector(String type) {
        return switch (type) {
            case "association" -> "Association";
            case "generalization" -> "Generalization";
            case "aggregation", "composition" -> "Aggregation";
            case "include", "extend" -> "UseCase";
            case "dependency" -> "Dependency";
            case "realization" -> "Realisation";
            case "message", "asyncMessage", "reply" -> "Sequence";
            case "controlFlow" -> "ControlFlow";
            case "objectFlow" -> "ObjectFlow";
            case "transition" -> "StateFlow";
            case "deploy" -> "Deployment";
            case "communicationPath" -> "CommunicationPath";
            default -> throw new IllegalArgumentException("Unknown relationship type: " + type);
        };
    }

    static boolean sequenceMessage(String type) {
        return List.of("message", "asyncMessage", "reply").contains(type);
    }

    static void connectorDetails(Map<String, Object> row, Relationship link, int diagramId, int sequence,
                                 int sourceX, int targetX) {
        if (sequenceMessage(link.type())) {
            int y = -(125 + (sequence - 1) * 45);
            row.put("DiagramID", diagramId);
            row.put("SeqNo", sequence);
            row.put("PtStartX", sourceX);
            row.put("PtEndX", targetX);
            row.put("PtStartY", y);
            row.put("PtEndY", link.from().equals(link.to()) ? y - 20 : y);
            row.put("PDATA1", "asyncMessage".equals(link.type()) ? "Asynchronous" : "Synchronous");
            if ("reply".equals(link.type())) row.put("PDATA4", "1");
        }
        if (link.event() != null) row.put("PDATA1", link.event());
        if (link.guard() != null) row.put("PDATA2", link.guard());
        if (link.effect() != null) row.put("PDATA3", link.effect());
        if ("aggregation".equals(link.type()) || "composition".equals(link.type())) {
            // EA stores the diamond at the destination. 1 is shared, 2 is composite.
            row.put("DestIsAggregate", "composition".equals(link.type()) ? 2 : 1);
        }
    }
}
