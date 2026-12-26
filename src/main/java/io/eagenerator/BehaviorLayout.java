package io.eagenerator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.eagenerator.UmlModel.*;
import static io.eagenerator.DiagramLayout.Bounds;

/** Placement strategies that retain ordering and container semantics of behavior diagrams. */
final class BehaviorLayout {
    static Map<String, Bounds> arrange(Diagram diagram, DiagramKind kind, Map<String, Bounds> previous) {
        var result = new LinkedHashMap<String, Bounds>();
        var defaults = switch (kind) {
            case SEQUENCE_DIAGRAM -> sequence(diagram);
            case ACTIVITY_DIAGRAM -> activity(diagram);
            case STATE_DIAGRAM -> state(diagram);
            case DEPLOYMENT_DIAGRAM -> deployment(diagram);
            default -> throw new IllegalArgumentException(kind.id);
        };
        // Reserve user-defined and inherited rectangles before moving automatic elements.
        for (Element e : diagram.elements()) {
            Layout hint = e.layout();
            Bounds old = previous.get(e.id()), fallback = defaults.get(e.id());
            Bounds merged = merge(hint, old, fallback);
            if ((hint != null && hint.x() != null) || old != null) result.put(e.id(), merged);
        }
        var byId = new HashMap<String, Element>();
        diagram.elements().forEach(e -> byId.put(e.id(), e));
        for (Element e : diagram.elements()) {
            if (result.containsKey(e.id())) continue;
            Bounds bounds = merge(e.layout(), null, defaults.get(e.id()));
            if (kind == DiagramKind.ACTIVITY_DIAGRAM && e.lane() != null && result.containsKey(e.lane())) {
                Bounds oldLane = defaults.get(e.lane()), lane = result.get(e.lane());
                bounds = rect((long) bounds.x() + lane.x() - oldLane.x(), (long) bounds.y() + lane.y() - oldLane.y(),
                        bounds.width(), bounds.height());
            }
            boolean sideways = kind == DiagramKind.SEQUENCE_DIAGRAM || kind == DiagramKind.DEPLOYMENT_DIAGRAM;
            boolean move;
            do {
                move = false;
                long next = sideways ? bounds.x() : bounds.y();
                for (var occupied : result.entrySet()) {
                    Element other = byId.get(occupied.getKey());
                    if (kind == DiagramKind.ACTIVITY_DIAGRAM &&
                            ("partition".equals(e.kind()) || "partition".equals(other.kind()))) continue;
                    if (!bounds.near(occupied.getValue())) continue;
                    next = Math.max(next, (sideways ? occupied.getValue().right() : occupied.getValue().bottom()) + 36L);
                    move = true;
                }
                if (move) bounds = rect(sideways ? next : bounds.x(), sideways ? bounds.y() : next, bounds.width(), bounds.height());
            } while (move);
            result.put(e.id(), bounds);
        }
        return result;
    }

    private static Bounds merge(Layout explicit, Bounds previous, Bounds fallback) {
        Bounds base = previous == null ? fallback : previous;
        if (explicit == null) return base;
        return rect(explicit.x() == null ? base.x() : explicit.x(), explicit.y() == null ? base.y() : explicit.y(),
                explicit.width() == null ? base.width() : explicit.width(),
                explicit.height() == null ? base.height() : explicit.height());
    }

    private static Bounds rect(long x, long y, int width, int height) {
        if (x < -Integer.MAX_VALUE || y < -Integer.MAX_VALUE || x + width > Integer.MAX_VALUE
                || y + height > Integer.MAX_VALUE) throw new CliFailure(CliFailure.Code.INVALID_MODEL, "Diagram coordinate range exceeded.");
        return new Bounds((int) x, (int) y, width, height);
    }

    private static Map<String, Bounds> sequence(Diagram d) {
        var result = new LinkedHashMap<String, Bounds>();
        int height = Math.max(240, 145 + 45 * d.relationships().size());
        long left = 64;
        for (Element e : d.elements()) {
            int width = e.layout() != null && e.layout().width() != null ? e.layout().width() : 135;
            result.put(e.id(), rect(left, 50, width, height));
            left += width + 70L;
        }
        return result;
    }

    private static Map<String, Bounds> activity(Diagram d) {
        var result = new LinkedHashMap<String, Bounds>();
        var lanes = new HashMap<String, Integer>();
        var rank = activityRanks(d);
        if (d.elements().stream().noneMatch(e -> "partition".equals(e.kind()))) {
            var levels = new java.util.TreeMap<Integer, List<Element>>();
            for (Element e : d.elements()) levels.computeIfAbsent(rank.get(e.id()), k -> new ArrayList<>()).add(e);
            int columns = levels.values().stream().mapToInt(List::size).max().orElse(1);
            for (var level : levels.entrySet()) {
                var group = level.getValue();
                for (int i = 0; i < group.size(); i++) {
                    var element = group.get(i);
                    int x = 45 + (columns - group.size()) * 141 + i * 282;
                    result.put(element.id(), activityNode(element, x, 75 + level.getKey() * 124));
                }
            }
            return result;
        }
        var occupancy = new HashMap<Integer, Map<String, Integer>>();
        Map<String, Integer> rows = new HashMap<>();
        for (int level : new java.util.TreeSet<>(rank.values())) {
            var counts = new HashMap<String, Integer>();
            occupancy.put(level, counts);
            for (Element e : d.elements()) if (java.util.Objects.equals(rank.get(e.id()), level)) {
                counts.merge(e.lane(), 1, Integer::sum);
            }
        }
        int nextRow = 0;
        for (int level : new java.util.TreeSet<>(rank.values())) {
            var counts = new HashMap<String, Integer>();
            for (Element e : d.elements()) if (java.util.Objects.equals(rank.get(e.id()), level)) {
                rows.put(e.id(), nextRow + counts.merge(e.lane(), 1, Integer::sum) - 1);
            }
            nextRow += occupancy.get(level).values().stream().mapToInt(Integer::intValue).max().orElse(1);
        }
        int left = 45;
        for (Element e : d.elements()) {
            if (!"partition".equals(e.kind())) continue;
            result.put(e.id(), rect(left, 30, 262, Math.toIntExact(80 + 104L * Math.max(1, nextRow))));
            lanes.put(e.id(), left);
            left += 282;
        }
        for (Element e : d.elements()) {
            if ("partition".equals(e.kind())) continue;
            int x = lanes.getOrDefault(e.lane(), left);
            int y = 75 + rows.get(e.id()) * 104;
            result.put(e.id(), activityNode(e, x, y));
        }
        return result;
    }

    private static Bounds activityNode(Element element, int x, int y) {
        return switch (element.kind()) {
            case "initial", "final" -> new Bounds(x + 119, y + 18, 24, 24);
            case "fork", "join" -> new Bounds(x + 71, y + 22, 120, 8);
            case "decision", "merge" -> new Bounds(x + 104, y + 10, 54, 48);
            default -> new Bounds(x + 48, y, 166, 62);
        };
    }

    private static Map<String, Integer> activityRanks(Diagram d) {
        var next = new LinkedHashMap<String, List<String>>();
        var incoming = new HashMap<String, Integer>();
        for (Element e : d.elements()) if (!"partition".equals(e.kind())) {
            next.put(e.id(), new ArrayList<>());
            incoming.put(e.id(), 0);
        }
        for (Relationship edge : d.relationships()) {
            next.get(edge.from()).add(edge.to());
            incoming.merge(edge.to(), 1, Integer::sum);
        }
        var remaining = new java.util.LinkedHashSet<>(next.keySet());
        var ready = new java.util.ArrayDeque<String>();
        remaining.stream().filter(id -> incoming.get(id) == 0).forEach(ready::add);
        var rank = new HashMap<String, Integer>();
        while (!remaining.isEmpty()) {
            // Break a cycle at its first remaining node in input order.
            String id = ready.isEmpty() ? remaining.iterator().next() : ready.removeFirst();
            if (!remaining.remove(id)) continue;
            int level = rank.computeIfAbsent(id, k -> 0);
            for (String target : next.get(id)) if (remaining.contains(target)) {
                rank.merge(target, level + 1, Math::max);
                if (incoming.merge(target, -1, Integer::sum) == 0) ready.add(target);
            }
        }
        return rank;
    }

    private static Map<String, Bounds> state(Diagram d) {
        var result = new LinkedHashMap<String, Bounds>();
        var edges = new HashMap<String, List<String>>();
        d.relationships().forEach(r -> edges.computeIfAbsent(r.from(), k -> new ArrayList<>()).add(r.to()));
        var seen = new HashSet<String>();
        var order = new ArrayList<Element>();
        d.elements().stream().filter(e -> "initial".equals(e.kind())).forEach(order::add);
        d.elements().stream().filter(e -> !"initial".equals(e.kind())).forEach(order::add);
        var elements = new HashMap<String, Element>();
        d.elements().forEach(e -> elements.put(e.id(), e));
        int column = 0;
        for (Element seed : order) {
            if (!seen.add(seed.id())) continue;
            List<String> row = List.of(seed.id());
            while (!row.isEmpty()) {
                var next = new ArrayList<String>();
                for (int i = 0; i < row.size(); i++) {
                    String id = row.get(i);
                    int x = 60 + column * 315, y = 70 + i * 142;
                    Element e = elements.get(id);
                    result.put(id, !"state".equals(e.kind()) ? new Bounds(x + 100, y + 25, 24, 24)
                            : new Bounds(x, y, 230, 70));
                    for (String target : edges.getOrDefault(id, List.of())) if (seen.add(target)) next.add(target);
                }
                row = next;
                column++;
            }
        }
        return result;
    }

    private static Map<String, Bounds> deployment(Diagram d) {
        var result = new LinkedHashMap<String, Bounds>();
        var counts = new HashMap<String, Integer>();
        for (Element e : d.elements()) {
            int level = switch (e.kind()) {
                case "device" -> 0;
                case "node" -> 1;
                case "executionEnvironment" -> 2;
                default -> 3;
            };
            int index = counts.merge(Integer.toString(level), 1, Integer::sum) - 1;
            result.put(e.id(), new Bounds(60 + level * 320, 70 + index * 150, 230, 78));
        }
        return result;
    }
}
