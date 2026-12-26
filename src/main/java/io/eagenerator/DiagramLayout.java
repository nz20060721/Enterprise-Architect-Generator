package io.eagenerator;

import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static io.eagenerator.UmlModel.*;

final class DiagramLayout {
    private static final int LEFT = 68;
    private static final int TOP = 70;
    private static final int GAP = 84;
    private static final int CLEARANCE = 28;
    private static final int DIRECT = 1;
    private static final int AUTO_ROUTING = 2;
    static final int CUSTOM = 3;

    record Bounds(int x, int y, int width, int height) {
        int right() { return x + width; }
        int bottom() { return y + height; }

        boolean near(Bounds other) {
            return (long) x < (long) other.right() + CLEARANCE && (long) right() + CLEARANCE > other.x
                    && (long) y < (long) other.bottom() + CLEARANCE && (long) bottom() + CLEARANCE > other.y;
        }

        Rectangle2D padded(int gap) {
            return new Rectangle2D.Double((double) x - gap, (double) y - gap,
                    width + 2.0 * gap, height + 2.0 * gap);
        }
    }

    private record Size(int width, int height) {}

    private final Map<String, Element> elements = new LinkedHashMap<>();
    private final Map<String, Set<String>> neighbors = new HashMap<>();
    private final Map<String, Set<String>> successors = new HashMap<>();
    private final Map<String, Size> sizes = new HashMap<>();
    private final Map<String, Bounds> positions = new HashMap<>();

    static Map<String, Bounds> arrange(Diagram diagram, DiagramKind kind, Map<String, Bounds> previous) {
        var layout = new DiagramLayout(diagram, previous);
        if (layout.positions.size() < diagram.elements().size()) {
            if (kind == DiagramKind.USE_CASE_DIAGRAM) layout.placeUseCases();
            else layout.placeGroups(kind == DiagramKind.COMPONENT_DIAGRAM);
        }
        return layout.positions;
    }

    static int defaultWidth(Element element) {
        return switch (element.kind()) {
            case ACTOR -> 78;
            case INTERFACE -> 160;
            default -> 230;
        };
    }

    static int defaultHeight(Element element) {
        return switch (element.kind()) {
            case ACTOR -> 90;
            case USE_CASE -> 76;
            case CLASS, "enumeration", "record" -> 70 + 18 * element.memberCount();
            case INTERFACE -> 62;
            default -> 78;
        };
    }

    private DiagramLayout(Diagram diagram, Map<String, Bounds> previous) {
        for (Element element : diagram.elements()) {
            String id = element.id();
            elements.put(id, element);
            neighbors.put(id, new TreeSet<>());
            successors.put(id, new TreeSet<>());
            resolveBounds(element, previous.get(id));
        }
        for (Relationship link : diagram.relationships()) {
            if (link.from().equals(link.to())) continue;
            neighbors.get(link.from()).add(link.to());
            neighbors.get(link.to()).add(link.from());
            successors.get(link.from()).add(link.to());
        }
        if (DiagramKind.COMPONENT_DIAGRAM.id.equals(diagram.kind())) rankInterfaceProviders(diagram.relationships());
    }

    private void rankInterfaceProviders(List<Relationship> links) {
        var providers = new HashMap<String, List<String>>();
        for (Relationship link : links) {
            if ("realization".equals(link.type())) {
                providers.computeIfAbsent(link.to(), unused -> new ArrayList<>()).add(link.from());
            }
        }
        for (Relationship link : links) {
            if (!"dependency".equals(link.type()) || !COMPONENT.equals(elements.get(link.from()).kind())) continue;
            // A component using an interface also depends on the component that provides it.
            for (String provider : providers.getOrDefault(link.to(), List.of())) {
                if (!provider.equals(link.from())) successors.get(link.from()).add(provider);
            }
        }
    }

    private void resolveBounds(Element element, Bounds previous) {
        Layout layout = element.layout();
        Integer specWidth = layout == null ? null : layout.width();
        Integer specHeight = layout == null ? null : layout.height();
        int width = specWidth != null ? specWidth : previous == null ? defaultWidth(element) : previous.width;
        int height = specHeight != null ? specHeight : previous == null ? defaultHeight(element) : previous.height;
        if (layout != null && layout.x() != null) {
            int x = layout.x();
            int y = layout.y();
            if (x + (long) width > Integer.MAX_VALUE) width = defaultWidth(element);
            if (y + (long) height > Integer.MAX_VALUE) height = defaultHeight(element);
            positions.put(element.id(), new Bounds(x, y, width, height));
        } else if (previous != null && previous.x + (long) width <= Integer.MAX_VALUE
                && previous.y + (long) height <= Integer.MAX_VALUE) {
            positions.put(element.id(), new Bounds(previous.x, previous.y, width, height));
        }
        sizes.put(element.id(), new Size(width, height));
    }

    private void placeUseCases() {
        List<String> actors = new ArrayList<>();
        List<String> useCases = new ArrayList<>();
        elements.values().forEach(element -> (ACTOR.equals(element.kind()) ? actors : useCases).add(element.id()));
        orderLayers(List.of(actors, useCases));
        long actorSpan = span(actors, true);
        long useCaseSpan = span(useCases, true);
        long height = Math.max(actorSpan, useCaseSpan);
        long extraGap = actors.size() > 1 ? (height - actorSpan) / (actors.size() - 1) : 0;
        long actorTop = TOP + (height - actorSpan - extraGap * (actors.size() - 1)) / 2;
        placeLayer(actors, LEFT, actorTop, true, GAP + extraGap);
        placeLayer(useCases, LEFT + (long) thickness(actors, true) + 2 * GAP, TOP + (height - useCaseSpan) / 2, true);
    }

    private void placeGroups(boolean components) {
        var remaining = new TreeSet<>(elements.keySet());
        List<String> isolated = new ArrayList<>();
        long top = TOP;
        while (!remaining.isEmpty()) {
            String first = remaining.pollFirst();
            if (neighbors.get(first).isEmpty()) {
                isolated.add(first);
                continue;
            }
            List<String> group = new ArrayList<>();
            group.add(first);
            for (int i = 0; i < group.size(); i++) {
                for (String neighbor : neighbors.get(group.get(i))) {
                    if (remaining.remove(neighbor)) group.add(neighbor);
                }
            }
            var layers = components ? dependencyLayers(group) : associationLayers(group);
            orderLayers(layers);
            if (components) {
                long left = LEFT;
                long height = 0;
                for (var layer : layers) {
                    height = Math.max(height, placeLayer(layer, left, top, true) - top);
                    left += thickness(layer, true) + (long) GAP;
                }
                top += height + GAP;
            } else {
                long width = layers.stream().mapToLong(layer -> span(layer, false)).max().orElse(0);
                for (var layer : layers) {
                    long bottom = placeLayer(layer, top, LEFT + (width - span(layer, false)) / 2, false);
                    top += thickness(layer, false) + (long) GAP;
                    top = Math.max(top, bottom + GAP);
                }
                top += GAP;
            }
        }
        for (int i = 0; i < isolated.size(); i += 3) {
            var row = isolated.subList(i, Math.min(i + 3, isolated.size()));
            top = Math.max(top + thickness(row, false), placeLayer(row, top, LEFT, false)) + GAP;
        }
    }

    private List<List<String>> associationLayers(List<String> group) {
        // Place the class with the most associations first and expand by graph distance.
        String hub = group.stream().min(Comparator.<String>comparingInt(id -> -neighbors.get(id).size())
                .thenComparing(Comparator.naturalOrder())).orElseThrow();
        var seen = new TreeSet<>(Set.of(hub));
        List<List<String>> layers = new ArrayList<>();
        List<String> row = new ArrayList<>(List.of(hub));
        while (!row.isEmpty()) {
            layers.add(row);
            List<String> following = new ArrayList<>();
            for (String id : row) for (String target : neighbors.get(id)) {
                if (seen.add(target)) following.add(target);
            }
            row = following;
        }
        return layers;
    }

    private List<List<String>> dependencyLayers(List<String> group) {
        var pending = new TreeSet<>(group);
        var incoming = new HashMap<String, Integer>();
        var rank = new HashMap<String, Integer>();
        for (String id : group) for (String target : successors.get(id)) incoming.merge(target, 1, Integer::sum);
        var ready = new TreeSet<String>();
        for (String id : group) if (!incoming.containsKey(id)) ready.add(id);
        List<List<String>> layers = new ArrayList<>();
        while (!pending.isEmpty()) {
            // Pick a stable starting point for each remaining cycle.
            String id = ready.isEmpty() ? pending.first() : ready.pollFirst();
            pending.remove(id);
            int column = rank.getOrDefault(id, 0);
            while (layers.size() <= column) layers.add(new ArrayList<>());
            layers.get(column).add(id);
            for (String target : successors.get(id)) {
                if (!pending.contains(target)) continue;
                rank.merge(target, column + 1, Math::max);
                if (incoming.merge(target, -1, Integer::sum) == 0) ready.add(target);
            }
        }
        return layers;
    }

    private void orderLayers(List<List<String>> layers) {
        // Alternating barycentric sweeps align neighboring rows or columns to reduce crossings.
        var layerById = new HashMap<String, Integer>();
        var relativeOrder = new HashMap<String, Double>();
        for (int i = 0; i < layers.size(); i++) {
            var layer = layers.get(i);
            for (String id : layer) layerById.put(id, i);
            recordOrder(layer, relativeOrder);
        }
        for (int sweep = 0; sweep < 4; sweep++) {
            int direction = sweep % 2 == 0 ? 1 : -1;
            for (int step = 0; step < layers.size() - 1; step++) {
                int i = direction > 0 ? step + 1 : layers.size() - 2 - step;
                var layer = layers.get(i);
                var weights = new HashMap<String, Double>();
                for (String id : layer) {
                    double weight = neighbors.get(id).stream()
                            .filter(target -> (i - layerById.get(target)) * direction > 0)
                            .mapToDouble(relativeOrder::get).average().orElse(relativeOrder.get(id));
                    weights.put(id, weight);
                }
                layer.sort(Comparator.comparingDouble(weights::get));
                recordOrder(layer, relativeOrder);
            }
        }
    }

    private static void recordOrder(List<String> layer, Map<String, Double> order) {
        for (int i = 0; i < layer.size(); i++) order.put(layer.get(i), (i + 0.5) / layer.size());
    }

    private long span(List<String> layer, boolean vertical) {
        return layer.stream().map(sizes::get).mapToLong(size -> vertical ? size.height : size.width).sum()
                + (long) Math.max(0, layer.size() - 1) * GAP;
    }

    private int thickness(List<String> layer, boolean vertical) {
        return layer.stream().map(sizes::get).mapToInt(size -> vertical ? size.width : size.height).max().orElse(0);
    }

    private long placeLayer(List<String> layer, long major, long minor, boolean vertical) {
        return placeLayer(layer, major, minor, vertical, GAP);
    }

    private long placeLayer(List<String> layer, long major, long minor, boolean vertical, long gap) {
        long farEdge = major;
        int thickness = thickness(layer, vertical);
        for (String id : layer) {
            Size size = sizes.get(id);
            if (!positions.containsKey(id)) {
                long x = vertical ? major + (thickness - size.width) / 2 : minor;
                long y = vertical ? minor : major + (thickness - size.height) / 2;
                Bounds bounds = firstOpen(x, y, size, vertical);
                positions.put(id, bounds);
                minor = Math.max(minor, vertical ? bounds.bottom() : bounds.right()) + gap;
                farEdge = Math.max(farEdge, bounds.bottom());
            } else {
                minor += (vertical ? size.height : size.width) + gap;
            }
        }
        return vertical ? minor - gap : farEdge;
    }

    private Bounds firstOpen(long x, long y, Size size, boolean vertical) {
        int startX = (int) Math.min(x, (long) Integer.MAX_VALUE - size.width);
        int startY = (int) Math.min(y, (long) Integer.MAX_VALUE - size.height);
        for (boolean stepVertically : new boolean[]{vertical, !vertical}) {
            for (int direction : new int[]{1, -1}) {
                Bounds free = scan(startX, startY, size, stepVertically, direction);
                if (free != null) return free;
            }
        }
        throw new CliFailure(CliFailure.Code.INVALID_MODEL, "Diagram layout exceeds the EA coordinate range.");
    }

    private Bounds scan(int x, int y, Size size, boolean vertical, int direction) {
        long offset = vertical ? y : x;
        int length = vertical ? size.height : size.width;
        while (offset >= -Integer.MAX_VALUE && offset + length <= Integer.MAX_VALUE) {
            Bounds candidate = new Bounds(vertical ? x : (int) offset, vertical ? (int) offset : y,
                    size.width, size.height);
            long next = offset;
            for (Bounds occupied : positions.values()) {
                if (!candidate.near(occupied)) continue;
                next = direction > 0 ? Math.max(next, (vertical ? occupied.bottom() : occupied.right()) + (long) CLEARANCE)
                        : Math.min(next, (vertical ? occupied.y : occupied.x) - (long) CLEARANCE - length);
            }
            if (next == offset) return candidate;
            offset = next;
        }
        return null;
    }

    static List<Integer> lineStyles(Diagram diagram, Map<String, Bounds> positions) {
        // EA's native Auto Routing is used when the direct segment would cross a node or another line.
        var direct = new ArrayList<Line2D>();
        var styles = new ArrayList<Integer>();
        for (Relationship link : diagram.relationships()) {
            Bounds from = positions.get(link.from());
            Bounds to = positions.get(link.to());
            if (link.from().equals(link.to()) || from.equals(to)) {
                styles.add(CUSTOM); // Let EA draw its native loop or coincident endpoints.
                continue;
            }
            var line = new Line2D.Double(from.x + from.width / 2.0, from.y + from.height / 2.0,
                    to.x + to.width / 2.0, to.y + to.height / 2.0);
            boolean blocked = positions.entrySet().stream()
                    .filter(entry -> !entry.getKey().equals(link.from()) && !entry.getKey().equals(link.to()))
                    .anyMatch(entry -> line.intersects(entry.getValue().padded(8)));
            if (blocked || direct.stream().anyMatch(other -> conflicts(line, other))) styles.add(AUTO_ROUTING);
            else {
                styles.add(DIRECT);
                direct.add(line);
            }
        }
        return styles;
    }

    private static boolean conflicts(Line2D a, Line2D b) {
        if (!a.intersectsLine(b)) return false;
        boolean shared = a.getP1().equals(b.getP1()) || a.getP1().equals(b.getP2())
                || a.getP2().equals(b.getP1()) || a.getP2().equals(b.getP2());
        if (!shared) return true;
        double ax = a.getX2() - a.getX1();
        double ay = a.getY2() - a.getY1();
        double bx = b.getX2() - b.getX1();
        double by = b.getY2() - b.getY1();
        if (ax * by != ay * bx) return false;
        return Math.min(Math.max(a.getX1(), a.getX2()), Math.max(b.getX1(), b.getX2()))
                    > Math.max(Math.min(a.getX1(), a.getX2()), Math.min(b.getX1(), b.getX2()))
                || Math.min(Math.max(a.getY1(), a.getY2()), Math.max(b.getY1(), b.getY2()))
                    > Math.max(Math.min(a.getY1(), a.getY2()), Math.min(b.getY1(), b.getY2()));
    }
}
