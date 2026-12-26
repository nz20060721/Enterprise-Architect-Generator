package io.eagenerator;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static io.eagenerator.UmlModel.*;
import static io.eagenerator.DiagramLayout.Bounds;

final class EaModelWriter {
    interface Tables {
        int updateRoot(String name, LocalDateTime now) throws IOException;

        int insert(String table, String idColumn, Map<String, Object> values) throws IOException;

        default void append(String table, Map<String, Object> values) throws IOException {
            insert(table, null, values);
        }

        default String occurrenceUid(int diagramId, int objectId, String proposed) { return proposed; }
    }

    record PlacedElement(int objectId, String diagramUid, int centerX) {}

    record DiagramLocation(int id, int packageId, String guid, LocalDateTime now) {}

    private static final int DIAGRAM_TOP = 70;

    record PackagePosition(int id, int diagrams) {}

    static void write(Tables tables, UmlModel model, LayoutReference reference) throws IOException {
        if (model.shared() != null) {
            SharedModelWriter.write(tables, model.shared().stable(), reference,
                    LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS));
            return;
        }
        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        int rootId = tables.updateRoot(model.model(), now);
        Map<String, PackagePosition> packages = new LinkedHashMap<>();
        for (Diagram diagram : model.diagrams()) {
            PackagePosition position = packages.get(diagram.packageName());
            if (position == null) {
                position = new PackagePosition(
                        createPackage(tables, diagram.packageName(), rootId, packages.size() + 1, now), 0);
            }
            var next = new PackagePosition(position.id(), position.diagrams() + 1);
            packages.put(diagram.packageName(), next);
            writeDiagram(tables, diagram, next, now, reference);
        }
    }

    private static int createPackage(Tables tables, String name, int rootId, int position, LocalDateTime now)
            throws IOException {
        return createPackage(tables, name, rootId, position, now, guid());
    }

    static int createPackage(Tables tables, String name, int rootId, int position, LocalDateTime now, String packageGuid)
            throws IOException {
        int packageId = tables.insert("t_package", "Package_ID", fields(
                "Name", name, "Parent_ID", rootId, "ea_guid", packageGuid,
                "CreatedDate", now, "ModifiedDate", now, "Version", "1.0", "TPos", position,
                "PackageFlags", "isModel=1;VICON=1;", "BatchSave", 0, "BatchLoad", 0));
        Map<String, Object> packageObject = objectFields("Package", name, rootId, packageGuid, now, position);
        packageObject.put("PDATA1", Integer.toString(packageId));
        tables.insert("t_object", "Object_ID", packageObject);
        return packageId;
    }

    private static void writeDiagram(Tables tables, Diagram diagram, PackagePosition location, LocalDateTime now,
                                     LayoutReference reference)
            throws IOException {
        DiagramKind kind = DiagramKind.fromId(diagram.kind());
        var context = createDiagram(tables, diagram, location, now, guid());
        int diagramId = context.id();
        Map<String, Bounds> bounds = layout(diagram, kind, reference.forDiagram(diagram, kind));
        Map<String, PlacedElement> placed = placeLayout(tables, diagram, kind, context, bounds);
        List<Integer> lineStyles = styles(diagram, kind, bounds);
        for (int i = 0; i < diagram.relationships().size(); i++) {
            Relationship link = diagram.relationships().get(i);
            connect(tables, diagramId, link, placed.get(link.from()), placed.get(link.to()), i + 1, lineStyles.get(i));
        }
    }

    static Map<String, Bounds> layout(Diagram diagram, DiagramKind kind, Map<String, Bounds> previous) {
        return switch (kind) {
            case USE_CASE_DIAGRAM, CLASS_DIAGRAM, COMPONENT_DIAGRAM -> DiagramLayout.arrange(diagram, kind, previous);
            default -> BehaviorLayout.arrange(diagram, kind, previous);
        };
    }

    static List<Integer> styles(Diagram diagram, DiagramKind kind, Map<String, Bounds> bounds) {
        return kind == DiagramKind.SEQUENCE_DIAGRAM || kind == DiagramKind.ACTIVITY_DIAGRAM
                ? java.util.Collections.nCopies(diagram.relationships().size(), DiagramLayout.CUSTOM)
                : DiagramLayout.lineStyles(diagram, bounds);
    }

    static DiagramLocation createDiagram(Tables tables, Diagram diagram, PackagePosition location,
                                         LocalDateTime now, String diagramGuid) throws IOException {
        DiagramKind kind = DiagramKind.fromId(diagram.kind());
        boolean useCase = kind == DiagramKind.USE_CASE_DIAGRAM;
        String data = "HideRel=0;ShowSN=0;ShowIcons=1;";
        String style = "TConnectorNotation=UML 2.1;TExplicitNavigability=0;";
        if (kind == DiagramKind.CLASS_DIAGRAM) {
            data += "OpParams=1;HideAtts=0;HideOps=0;";
            style += "ShowOpRetType=1;";
        }
        if (kind == DiagramKind.SEQUENCE_DIAGRAM) style += "SeqTopMargin=50;";
        int diagramId = tables.insert("t_diagram", "Diagram_ID", fields(
                "ParentID", 0, "Package_ID", location.id(), "Diagram_Type", kind.eaType, "Name", diagram.diagram(),
                "ea_guid", diagramGuid, "CreatedDate", now, "ModifiedDate", now, "Version", "1.0", "TPos", location.diagrams(),
                "Orientation", useCase ? "P" : "L", "Scale", 100, "cx", useCase ? 780 : 1120,
                "cy", useCase ? 1138 : 794, "ShowDetails", 0,
                "AttPub", true, "AttPri", true, "AttPro", true, "ShowPackageContents", true,
                "PDATA", data, "StyleEx", style));
        return new DiagramLocation(diagramId, location.id(), diagramGuid, now);
    }

    private static Map<String, PlacedElement> placeLayout(Tables tables, Diagram diagram, DiagramKind kind,
            DiagramLocation location, Map<String, Bounds> bounds) throws IOException {
        Map<String, PlacedElement> placed = new HashMap<>();
        int sequence = 1;
        List<Element> ordered = new java.util.ArrayList<>(diagram.elements());
        if (kind == DiagramKind.ACTIVITY_DIAGRAM) ordered.sort(java.util.Comparator.comparing(e -> !"partition".equals(e.kind())));
        for (Element element : ordered) {
            int parent = element.lane() == null ? 0 : placed.get(element.lane()).objectId();
            PlacedElement item = place(tables, element, NativeUml.node(kind, element.kind()), location,
                    sequence++, bounds.get(element.id()), parent);
            writeClassMembers(tables, item.objectId(), element);
            placed.put(element.id(), item);
        }
        return placed;
    }

    private static void writeClassMembers(Tables tables, int objectId, Element element) throws IOException {
        if (element.attributes() != null) {
            for (int i = 0; i < element.attributes().size(); i++) {
                Attribute attribute = element.attributes().get(i);
                tables.append("t_attribute", fields("Object_ID", objectId, "Name", attribute.name(),
                        "Type", attribute.type(), "Scope", "Private", "LowerBound", "1", "UpperBound", "1",
                        "Pos", i, "ea_guid", guid()));
            }
        }
        if (element.operations() != null) {
            for (int i = 0; i < element.operations().size(); i++) {
                Operation operation = element.operations().get(i);
                int operationId = tables.insert("t_operation", "OperationID", fields("Object_ID", objectId,
                        "Name", operation.name(), "Type", operation.type(), "Scope", "Public",
                        "Concurrency", "Sequential", "Pos", i, "ea_guid", guid()));
                if (operation.parameters() == null) continue;
                for (int j = 0; j < operation.parameters().size(); j++) {
                    Parameter parameter = operation.parameters().get(j);
                    tables.append("t_operationparams", fields("OperationID", operationId, "Name", parameter.name(),
                            "Type", parameter.type(), "Kind", "in", "Pos", j, "ea_guid", guid()));
                }
            }
        }
    }

    private static PlacedElement place(Tables tables, Element element, NativeUml.NodeType type,
                    DiagramLocation location, int sequence, Bounds bounds, int parent) throws IOException {
        int objectId = createElement(tables, element, type, location.packageId(),
                elementGuid(location.guid(), element.id()), location.now(), sequence, parent, false);
        return placeOccurrence(tables, objectId, type, location.id(), sequence, bounds, null);
    }

    static int createElement(Tables tables, Element element, NativeUml.NodeType type, int packageId,
                             String guid, LocalDateTime now, int sequence, int parent, boolean abstractClass) throws IOException {
        Map<String, Object> row = objectFields(type.name(), element.name(), packageId, guid, now, sequence);
        row.put("Note", element.notes());
        if ("record".equals(element.kind())) row.put("Stereotype", "record");
        row.put("NType", type.subtype());
        row.put("ParentID", parent);
        if (abstractClass) row.put("Abstract", "1");
        if ("State".equals(type.name())) {
            row.put("PDATA1", "0");
            row.put("PDATA2", "0");
        }
        return tables.insert("t_object", "Object_ID", row);
    }

    static PlacedElement placeOccurrence(Tables tables, int objectId, NativeUml.NodeType type,
                                         int diagramId, int sequence, Bounds bounds, String customStyle) throws IOException {
        return placeOccurrence(tables, objectId, type, diagramId, sequence, bounds, customStyle,
                String.format(Locale.ROOT, "%08X", sequence));
    }

    static PlacedElement placeOccurrence(Tables tables, int objectId, NativeUml.NodeType type,
                                         int diagramId, int sequence, Bounds bounds, String customStyle,
                                         String diagramUid) throws IOException {
        String style = customStyle != null ? customStyle + (customStyle.endsWith(";") || customStyle.isEmpty() ? "" : ";")
                : type.name().equals("ActivityPartition") ? "Dockable=on;" : "";
        style += "DUID=" + diagramUid + ";";
        tables.append("t_diagramobjects", fields(
                "Diagram_ID", diagramId, "Object_ID", objectId, "Sequence", sequence,
                "RectTop", -bounds.y(), "RectLeft", bounds.x(), "RectRight", bounds.right(),
                "RectBottom", -bounds.bottom(), "ObjectStyle", style));
        return new PlacedElement(objectId, diagramUid, bounds.x() + bounds.width() / 2);
    }

    static String elementGuid(String diagramGuid, String id) {
        UUID value = UUID.nameUUIDFromBytes((diagramGuid.toUpperCase(Locale.ROOT) + ":" + id)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return "{" + value.toString().toUpperCase(Locale.ROOT) + "}";
    }
    static Map<String, Object> objectFields(String type, String name, int packageId, String guid,
                                                     LocalDateTime now, int position) {
        return fields("Object_Type", type, "Name", name, "Package_ID", packageId, "ea_guid", guid,
                "CreatedDate", now, "ModifiedDate", now, "TPos", position, "Diagram_ID", 0, "ParentID", 0,
                "Version", "1.0", "Phase", "1.0", "Status", "Proposed", "Scope", "Public",
                "NType", 0, "Classifier", 0, "Abstract", "0", "Complexity", "1", "GenType", "<none>",
                "Backcolor", -1, "Bordercolor", -1, "BorderWidth", -1, "BorderStyle", 0, "Fontcolor", -1);
    }

    private static void connect(Tables tables, int diagramId, Relationship link, PlacedElement source,
                                PlacedElement target, int sequence, int lineStyle) throws IOException {
        int id = createConnector(tables, diagramId, link, source, target, sequence, guid());
        if (!NativeUml.sequenceMessage(link.type())) placeConnector(tables, diagramId, id, link, source, target, lineStyle, false);
    }

    static int createConnector(Tables tables, int diagramId, Relationship link, PlacedElement source,
                               PlacedElement target, int sequence, String guid) throws IOException {
        boolean association = link.type().equals("association") || link.type().equals("communicationPath");
        boolean useCaseRelation = link.type().equals("include") || link.type().equals("extend");
        String type = NativeUml.connector(link.type());
        Map<String, Object> connector = fields(
                "Connector_Type", type,
                "Direction", association ? "Unspecified" : "Source -> Destination",
                "Start_Object_ID", source.objectId(), "End_Object_ID", target.objectId(),
                "SubType", useCaseRelation ? link.type().equals("include") ? "Includes" : "Extends" : null,
                "Stereotype", useCaseRelation ? link.type() : null,
                "Btm_Mid_Label", useCaseRelation ? "«" + link.type() + "»" : null,
                "SourceAccess", "Public", "DestAccess", "Public",
                "SourceContainment", "Unspecified", "DestContainment", "Unspecified",
                "SourceIsNavigable", false, "DestIsNavigable", !association,
                "RouteStyle", 3, "LineColor", -1, "DiagramID", 0, "ea_guid", guid);
        if (link.name() != null) {
            connector.put("Name", link.name());
            connector.put("Top_Mid_Label", link.name());
        }
        if (link.sourceMultiplicity() != null) {
            connector.put("SourceCard", link.sourceMultiplicity());
            connector.put("Btm_Start_Label", link.sourceMultiplicity());
        }
        if (link.targetMultiplicity() != null) {
            connector.put("DestCard", link.targetMultiplicity());
            connector.put("Btm_End_Label", link.targetMultiplicity());
        }
        NativeUml.connectorDetails(connector, link, diagramId, sequence, source.centerX(), target.centerX());
        return tables.insert("t_connector", "Connector_ID", connector);
    }

    static void placeConnector(Tables tables, int diagramId, int connectorId, Relationship link,
                               PlacedElement source, PlacedElement target, int lineStyle, boolean hidden) throws IOException {
        boolean useCaseRelation = link.type().equals("include") || link.type().equals("extend");
        tables.append("t_diagramlinks", fields(
                "DiagramID", diagramId, "ConnectorID", connectorId, "Hidden", hidden,
                "Geometry", "EDGE=" + (useCaseRelation ? 1 : 2) + ";$LLB=;LLT=;LMT=;LMB=;LRT=;LRB=;",
                "Style", "Mode=" + lineStyle + ";EOID=" + target.diagramUid() + ";SOID=" + source.diagramUid() + ";"));
    }

    static Map<String, Object> fields(Object... pairs) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            row.put((String) pairs[i], pairs[i + 1]);
        }
        return row;
    }

    static String guid() {
        return "{" + UUID.randomUUID().toString().toUpperCase(Locale.ROOT) + "}";
    }
}
