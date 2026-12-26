package io.eagenerator;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.eagenerator.EaModelWriter.*;
import static io.eagenerator.SharedModel.*;
import static io.eagenerator.UmlModel.*;
import static io.eagenerator.DiagramLayout.Bounds;

/** The same native row mappings are used by both storage adapters and the incremental planner. */
final class SharedModelWriter {
    private final Tables tables;
    private final SharedModel model;
    private final LocalDateTime now;
    private final Map<String, Integer> packages = new LinkedHashMap<>();
    private final Map<String, Integer> objects = new LinkedHashMap<>();
    private final Map<String, Integer> connectors = new LinkedHashMap<>();
    private final Map<String, DiagramLocation> diagrams = new LinkedHashMap<>();
    private final Map<String, Map<String, PlacedElement>> placements = new LinkedHashMap<>();
    private final Map<String, Map<String, Bounds>> rectangles = new LinkedHashMap<>();

    private SharedModelWriter(Tables tables, SharedModel model, LocalDateTime now) {
        this.tables = tables;
        this.model = model;
        this.now = now;
    }

    static void write(Tables tables, SharedModel model, LayoutReference reference, LocalDateTime now) throws IOException {
        var writer = new SharedModelWriter(tables, model, now);
        writer.write(reference);
    }

    private void write(LayoutReference reference) throws IOException {
        int root = tables.updateRoot(model.model(), now);
        Map<String, PackageDef> packageDefs = model.index(model.packages(), PackageDef::id);
        for (PackageDef p : model.packages()) packageRow(p, packageDefs, root);
        Map<String, Definition> definitions = model.index(model.elements(), Definition::id);
        for (Definition node : model.elements()) elementRow(node, definitions);
        var diagramCounts = new HashMap<String, Integer>();
        for (View view : model.diagrams()) {
            Diagram expanded = model.expand(view);
            DiagramKind kind = DiagramKind.fromId(view.kind());
            var location = createDiagram(tables, expanded, new PackagePosition(packages.get(view.packageId()),
                    diagramCounts.merge(view.packageId(), 1, Integer::sum)), now, view.id());
            diagrams.put(view.id(), location);
            var previous = reference.forDiagram(expanded, kind, view.id());
            var bounds = new LinkedHashMap<>(layout(expanded, kind, previous));
            nest(view, definitions, bounds, previous);
            rectangles.put(view.id(), bounds);
            var placed = new LinkedHashMap<String, PlacedElement>();
            var uids = new HashSet<String>();
            int index = 0;
            for (Placement p : view.placements()) {
                String uid = tables.occurrenceUid(location.id(), objects.get(p.element()), p.element().substring(1, 9));
                if (!uids.add(uid)) throw new CliFailure(CliFailure.Code.CONFLICT, "Diagram instance ID collision.");
                placed.put(p.element(), placeOccurrence(tables, objects.get(p.element()), model.nativeType(definitions.get(p.element())),
                        location.id(), ++index, bounds.get(p.element()), p.style(), uid));
            }
            placements.put(view.id(), placed);
        }
        var edges = model.index(model.relationships(), Edge::id);
        Map<String, View> messageViews = new HashMap<>();
        for (View view : model.diagrams()) for (String id : view.relationships()) {
            if (NativeUml.sequenceMessage(edges.get(id).type())) messageViews.put(id, view);
        }
        for (Edge edge : model.relationships()) {
            View view = messageViews.get(edge.id());
            int diagramID = view == null ? 0 : diagrams.get(view.id()).id();
            var visible = view == null ? Map.<String, PlacedElement>of() : placements.get(view.id());
            PlacedElement source = visible.getOrDefault(edge.from(), new PlacedElement(objects.get(edge.from()), "", 0));
            PlacedElement target = visible.getOrDefault(edge.to(), new PlacedElement(objects.get(edge.to()), "", 0));
            connectors.put(edge.id(), createConnector(tables, diagramID, edge.link(), source, target,
                    view == null ? 0 : view.relationships().indexOf(edge.id()) + 1, edge.id()));
        }
        for (View view : model.diagrams()) {
            var placed = placements.get(view.id());
            Diagram full = model.expand(view);
            var styles = styles(full, DiagramKind.fromId(view.kind()), rectangles.get(view.id()));
            // EA normally displays all structural connectors when both ends are present.
            // Persist hidden diagram links for relationships omitted from this specific view.
            var visible = new HashSet<>(view.relationships());
            for (Edge edge : model.relationships()) {
                if (NativeUml.sequenceMessage(edge.type()) || !placed.containsKey(edge.from())
                        || !placed.containsKey(edge.to())) continue;
                int index = view.relationships().indexOf(edge.id());
                int style = index < 0 ? DiagramLayout.CUSTOM : styles.get(index);
                placeConnector(tables, diagrams.get(view.id()).id(), connectors.get(edge.id()), edge.link(),
                        placed.get(edge.from()), placed.get(edge.to()), style, !visible.contains(edge.id()));
            }
        }
    }

    private int packageRow(PackageDef p, Map<String, PackageDef> definitions, int root) throws IOException {
        Integer existing = packages.get(p.id());
        if (existing != null) return existing;
        int parent = p.parent() == null ? root : packageRow(definitions.get(p.parent()), definitions, root);
        int id = createPackage(tables, p.name(), parent, model.packages().indexOf(p) + 1, now, p.id());
        packages.put(p.id(), id);
        return id;
    }

    private int elementRow(Definition node, Map<String, Definition> definitions) throws IOException {
        Integer existing = objects.get(node.id());
        if (existing != null) return existing;
        int parent = node.parent() == null ? 0 : elementRow(definitions.get(node.parent()), definitions);
        int id = createElement(tables, node.in(null, null), model.nativeType(node), packages.get(node.packageId()),
                node.id(), now, model.elements().indexOf(node) + 1, parent, Boolean.TRUE.equals(node.isAbstract()));
        objects.put(node.id(), id);
        members(node, id);
        return id;
    }

    private void members(Definition node, int id) throws IOException {
        if (node.attributes() != null) for (int i = 0; i < node.attributes().size(); i++) {
            Member a = node.attributes().get(i);
            tables.append("t_attribute", fields("Object_ID", id, "Name", a.name(), "Type", a.type(),
                    "Scope", "enumeration".equals(node.kind()) ? "Public" : "Private", "LowerBound", "1", "UpperBound", "1", "Pos", i, "ea_guid", a.id()));
        }
        if (node.operations() == null) return;
        for (int i = 0; i < node.operations().size(); i++) {
            Method m = node.operations().get(i);
            int operation = tables.insert("t_operation", "OperationID", fields("Object_ID", id, "Name", m.name(),
                    "Type", m.type(), "Scope", "Public", "Concurrency", "Sequential", "Pos", i, "ea_guid", m.id()));
            if (m.parameters() != null) for (int j = 0; j < m.parameters().size(); j++) {
                Member b = m.parameters().get(j);
                tables.append("t_operationparams", fields("OperationID", operation, "Name", b.name(), "Type", b.type(),
                        "Kind", "in", "Pos", j, "ea_guid", b.id()));
            }
        }
    }

    private static void nest(View view, Map<String, Definition> definitions, Map<String, Bounds> bounds,
                             Map<String, Bounds> previous) {
        var children = new LinkedHashMap<String, List<String>>();
        var fixed = new HashSet<String>();
        var hints = new HashMap<String, Layout>();
        for (Placement p : view.placements()) {
            if (previous.containsKey(p.element()) || p.layout() != null && p.layout().x() != null) fixed.add(p.element());
            if (p.layout() != null) hints.put(p.element(), p.layout());
            Definition d = definitions.get(p.element());
            if (d.parent() != null && !"partition".equals(definitions.get(d.parent()).kind())) {
                children.computeIfAbsent(d.parent(), unused -> new ArrayList<>()).add(d.id());
            }
        }
        for (String id : children.keySet()) if (definitions.get(id).parent() == null) {
            nestChildren(id, children, fixed, hints, bounds);
        }
    }

    private static void nestChildren(String id, Map<String, List<String>> children, HashSet<String> fixed, Map<String, Layout> hints,
                                     Map<String, Bounds> bounds) {
        Bounds parent = bounds.get(id);
        long bottom = parent.y() + 40L;
        long right = parent.right();
        for (String child : children.getOrDefault(id, List.of())) {
            Bounds old = bounds.get(child);
            if (!fixed.contains(child)) {
                if (bottom + old.height() > Integer.MAX_VALUE || (long) parent.x() + 20 + old.width() > Integer.MAX_VALUE) {
                    SharedModel.fail("/diagrams/placements", "Nested rectangle is too large.");
                }
                bounds.put(child, new Bounds(parent.x() + 20, (int) bottom, old.width(), old.height()));
            }
            nestChildren(child, children, fixed, hints, bounds);
            Bounds placed = bounds.get(child);
            bottom = Math.max(bottom, placed.bottom() + 20L);
            right = Math.max(right, placed.right() + 20L);
        }
        if (!children.getOrDefault(id, List.of()).isEmpty() && !fixed.contains(id)) {
            long height = Math.max(parent.height(), bottom - parent.y());
            long width = right - parent.x();
            Layout hint = hints.get(id);
            if (hint != null && hint.width() != null) width = hint.width();
            if (hint != null && hint.height() != null) height = hint.height();
            if (height > Integer.MAX_VALUE || width > Integer.MAX_VALUE || right > Integer.MAX_VALUE
                    || parent.y() + height > Integer.MAX_VALUE) SharedModel.fail("/diagrams/placements", "Nested rectangle is too large.");
            bounds.put(id, new Bounds(parent.x(), parent.y(), (int) width, (int) height));
        }
    }
}
