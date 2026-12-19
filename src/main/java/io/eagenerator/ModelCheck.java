package io.eagenerator;

import java.io.IOException;
import java.awt.geom.Line2D;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static io.eagenerator.SharedModel.*;

final class ModelCheck {
    record Issue(String code, String diagram, List<String> ids) {}

    static Map<String, Object> run(ProjectSnapshot snapshot) throws IOException {
        var model = SharedRepository.read(snapshot);
        var issues = new ArrayList<Issue>();
        var nodes = model.index(model.elements(), Definition::id);
        var edges = model.index(model.relationships(), Edge::id);
        for (View view : model.diagrams()) {
            var placed = model.index(view.placements(), Placement::element);
            for (int i = 0; i < view.placements().size(); i++) for (int j = i + 1; j < view.placements().size(); j++) {
                var a = view.placements().get(i);
                var b = view.placements().get(j);
                if (ancestor(nodes, a.element(), b.element()) || ancestor(nodes, b.element(), a.element())) continue;
                if (overlap(a.layout(), b.layout())) issues.add(new Issue("OVERLAP", view.id(), List.of(a.element(), b.element())));
            }
            if ("sequence".equals(view.kind())) continue;
            for (int i = 0; i < view.relationships().size(); i++) for (int j = i + 1; j < view.relationships().size(); j++) {
                Edge a = edges.get(view.relationships().get(i)), b = edges.get(view.relationships().get(j));
                if (List.of(a.from(), a.to()).contains(b.from()) || List.of(a.from(), a.to()).contains(b.to())) continue;
                if (line(placed, a).intersectsLine(line(placed, b))) issues.add(new Issue("POTENTIAL_CROSSING", view.id(), List.of(a.id(), b.id())));
            }
        }
        return Map.of("revision", snapshot.revision(), "valid", true, "layoutIssues", issues,
                "crossingMethod", "straight-center approximation", "modelCounts", Map.of("packages", model.packages().size(),
                        "elements", model.elements().size(), "relationships", model.relationships().size(), "diagrams", model.diagrams().size()));
    }

    private static boolean ancestor(Map<String, Definition> nodes, String ancestor, String child) {
        for (String parent = nodes.get(child).parent(); parent != null; parent = nodes.get(parent).parent()) {
            if (ancestor.equals(parent)) return true;
        }
        return false;
    }
    private static boolean overlap(UmlModel.Layout a, UmlModel.Layout b) {
        return a.x() < (long) b.x() + b.width() && b.x() < (long) a.x() + a.width()
                && a.y() < (long) b.y() + b.height() && b.y() < (long) a.y() + a.height();
    }
    private static Line2D line(Map<String, Placement> placed, Edge edge) {
        var a = placed.get(edge.from()).layout();
        var b = placed.get(edge.to()).layout();
        return new Line2D.Double(a.x() + a.width() / 2.0, a.y() + a.height() / 2.0,
                b.x() + b.width() / 2.0, b.y() + b.height() / 2.0);
    }
    static Map<String, Object> run(Path file) throws IOException {
        var format = RepositoryBackend.Format.forPath(file, true);
        var result = new java.util.LinkedHashMap<String, Object>();
        if (format == RepositoryBackend.Format.EAP) {
            result.putAll(run(ProjectSnapshot.read(file)));
            result.put("storageIntegrity", "readable Jet tables");
            return result;
        }
        SqliteRepository.requireHeader(file, CliFailure.Code.INVALID_PROJECT);
        try (var connection = SqliteRepository.connect(file, "ro"); var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            try (var rows = statement.executeQuery("PRAGMA quick_check")) {
                if (!rows.next() || !"ok".equals(rows.getString(1)) || rows.next()) {
                    throw new CliFailure(CliFailure.Code.INVALID_PROJECT, "SQLite quick_check failed.");
                }
            }
            try (var rows = statement.executeQuery("PRAGMA foreign_key_check")) {
                if (rows.next()) throw new CliFailure(CliFailure.Code.INVALID_PROJECT, "SQLite foreign_key_check failed.");
            }
            result.putAll(run(SqliteRepository.snapshot(connection)));
            result.put("storageIntegrity", "SQLite quick_check and foreign_key_check passed");
            connection.commit();
            return result;
        } catch (SQLException e) {
            throw new CliFailure(CliFailure.Code.INVALID_PROJECT, "Unable to verify SQLite project: " + e.getMessage());
        }
    }
}
