package io.eagenerator;

import com.healthmarketscience.jackcess.Column;
import com.healthmarketscience.jackcess.Database;
import com.healthmarketscience.jackcess.DatabaseBuilder;
import com.healthmarketscience.jackcess.Row;
import com.healthmarketscience.jackcess.Table;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static io.eagenerator.CliFailure.Code.*;

final class EapGenerator implements RepositoryBackend {
    private static final Set<Database.FileFormat> JET4 = Set.of(
            Database.FileFormat.V2000, Database.FileFormat.V2003, Database.FileFormat.GENERIC_JET4);

    @Override
    public Inspection inspect(Path file) throws IOException {
        try (Database db = open(database(file).setReadOnly(true), INVALID_PROJECT)) {
            Map<String, Long> counts = new LinkedHashMap<>();
            for (String name : MODEL_TABLES) {
                Table table = db.getTable(name);
                counts.put(name, table == null ? null : (long) table.getRowCount());
            }
            return new Inspection(db.getFileFormat().name(), db.getTableNames().size(), counts,
                    inspectDiagrams(db.getTable("t_diagram")), sharedCounts(db.getTable("t_diagramobjects")));
        }
    }

    private static Map<String, Long> sharedCounts(Table table) {
        if (table == null) return Map.of();
        var columns = table.getColumns().stream().collect(Collectors.toMap(
                column -> column.getName().toLowerCase(Locale.ROOT), Column::getName));
        if (!columns.keySet().containsAll(List.of("object_id", "diagram_id"))) return Map.of();
        var appearances = new java.util.HashMap<Long, Set<Long>>();
        for (Row row : table) {
            if (row.get(columns.get("object_id")) instanceof Number object
                    && row.get(columns.get("diagram_id")) instanceof Number diagram) {
                appearances.computeIfAbsent(object.longValue(), k -> new java.util.HashSet<>()).add(diagram.longValue());
            }
        }
        return Map.of("uniquePlacedElements", (long) appearances.size(),
                "sharedPlacedElements", appearances.values().stream().filter(views -> views.size() > 1).count());
    }

    @Override
    public ProjectSnapshot snapshot(Path file) throws IOException {
        try (Database db = open(database(file).setReadOnly(true), INVALID_PROJECT)) {
            if (!JET4.contains(db.getFileFormat())) {
                throw new CliFailure(UNSUPPORTED_FEATURE, "JSON export supports Jet 4.0 projects.");
            }
            Map<String, ProjectSnapshot.Table> tables = new LinkedHashMap<>();
            for (String name : db.getTableNames()) {
                Table table = db.getTable(name);
                var columns = table.getColumns().stream().map(column -> new ProjectSnapshot.Column(
                        ProjectSnapshot.lower(column.getName()), column.getType().name())).toList();
                var rows = new ArrayList<com.fasterxml.jackson.databind.JsonNode>();
                for (Row row : table) {
                    var result = ModelInput.JSON.createObjectNode();
                    for (Column column : table.getColumns()) {
                        result.set(ProjectSnapshot.lower(column.getName()), ProjectSnapshot.scalar(row.get(column.getName())));
                    }
                    rows.add(result);
                }
                tables.put(ProjectSnapshot.lower(name), new ProjectSnapshot.Table(columns, rows));
            }
            if (!tables.keySet().containsAll(MODEL_TABLES)) {
                throw new CliFailure(INVALID_PROJECT, "EA model tables are missing.");
            }
            return new ProjectSnapshot("jet4", tables);
        }
    }
    private static List<DiagramSummary> inspectDiagrams(Table table) {
        if (table == null) return List.of();
        var columns = table.getColumns().stream().collect(Collectors.toMap(
                column -> column.getName().toLowerCase(Locale.ROOT), Column::getName));
        if (!columns.keySet().containsAll(DIAGRAM_COLUMNS)) return List.of();

        List<DiagramSummary> diagrams = new ArrayList<>();
        for (Row row : table) {
            Object id = row.get(columns.get("diagram_id"));
            Object packageId = row.get(columns.get("package_id"));
            diagrams.add(new DiagramSummary(id instanceof Number n ? n.longValue() : 0,
                    packageId instanceof Number n ? n.longValue() : 0,
                    Objects.toString(row.get(columns.get("name")), null),
                    Objects.toString(row.get(columns.get("diagram_type")), null)));
        }
        diagrams.sort(Comparator.comparingLong(DiagramSummary::id));
        return diagrams;
    }

    @Override
    public void write(UmlModel model, Path template, Path temporary, LayoutReference reference) throws IOException {
        try (var input = Files.newInputStream(template)) {
            Files.copy(input, temporary, StandardCopyOption.REPLACE_EXISTING);
        }
        try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.READ, StandardOpenOption.WRITE);
             Database db = open(database(temporary).setChannel(channel), INVALID_TEMPLATE)) {
            if (!JET4.contains(db.getFileFormat())) {
                throw new CliFailure(INVALID_TEMPLATE, "A Jet 4.0 EABase is required. Found: " + db.getFileFormat());
            }
            Map<String, Table> tables = new LinkedHashMap<>();
            for (String name : MODEL_TABLES) {
                Table table = db.getTable(name);
                if (table == null || table.getRowCount() != (name.equals("t_package") ? 1 : 0)) {
                    throw new CliFailure(INVALID_TEMPLATE, "Expected a blank EA model in template table " + name + ".");
                }
                tables.put(name, table);
            }
            for (String name : CLASS_MEMBER_TABLES) {
                Table table = db.getTable(name);
                if (table == null) continue;
                if (table.getRowCount() != 0) {
                    throw new CliFailure(INVALID_TEMPLATE, "Expected an empty class member table: " + name + ".");
                }
                tables.put(name, table);
            }
            EaModelWriter.write(new JetTables(tables), model, reference);
        }
    }

    private static DatabaseBuilder database(Path file) {
        return new DatabaseBuilder(file).setIgnoreBrokenSystemCatalogIndex(true);
    }

    private static Database open(DatabaseBuilder builder, CliFailure.Code failure) {
        try {
            return builder.open();
        } catch (IOException e) {
            throw new CliFailure(failure, "Unable to open a Jet database: " + e.getMessage());
        }
    }

    private record JetTables(Map<String, Table> tables) implements EaModelWriter.Tables {
        @Override
        public int updateRoot(String name, LocalDateTime now) throws IOException {
            Table packages = tables.get("t_package");
            Row root = packages.iterator().next();
            Integer rootId = root.getInt("Package_ID");
            if (rootId == null || rootId <= 0 || !Integer.valueOf(0).equals(root.getInt("Parent_ID"))) {
                throw new CliFailure(INVALID_TEMPLATE, "The EA template must have one root model package.");
            }
            root.put("Name", name);
            root.put("ModifiedDate", now);
            packages.updateRow(root);
            return rootId;
        }

        @Override
        public int insert(String tableName, String idColumn, Map<String, Object> fields) throws IOException {
            Table table = tables.get(tableName);
            if (table == null) {
                throw new CliFailure(INVALID_TEMPLATE, "EA template table is missing: " + tableName);
            }
            var columns = table.getColumns().stream().map(column -> ProjectSnapshot.lower(column.getName()))
                    .collect(Collectors.toSet());
            for (String field : fields.keySet()) {
                if (!columns.contains(ProjectSnapshot.lower(field))) {
                    throw new CliFailure(INVALID_TEMPLATE, "EA template column is missing: " + tableName + "." + field);
                }
            }
            if (idColumn != null) {
                Column id = table.getColumn(idColumn);
                if (!id.isAutoNumber()) {
                    throw new CliFailure(INVALID_TEMPLATE, "Expected an AutoNumber column: " + tableName + "." + idColumn);
                }
            }
            try {
                var row = table.addRowFromMap(fields);
                return idColumn == null ? 0 : ((Number) row.get(idColumn)).intValue();
            } catch (IllegalArgumentException e) {
                throw new CliFailure(INVALID_TEMPLATE, "Unable to write " + tableName + ": " + e.getMessage());
            }
        }
    }
}
