package io.eagenerator;

import org.sqlite.SQLiteConnection;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.eagenerator.CliFailure.Code.*;

final class SqliteRepository implements RepositoryBackend {
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT);
    private static final byte[] HEADER = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);

    @Override
    public Inspection inspect(Path file) throws IOException {
        requireHeader(file, INVALID_PROJECT);
        try (Connection connection = connect(file, "ro")) {
            connection.setAutoCommit(false);
            Set<String> tables = tableNames(connection);
            Map<String, Long> counts = new LinkedHashMap<>();
            for (String table : MODEL_TABLES) {
                counts.put(table, tables.contains(table) ? count(connection, table) : null);
            }
            var diagrams = tables.contains("t_diagram") ? inspectDiagrams(connection) : List.<DiagramSummary>of();
            var summary = tables.contains("t_diagramobjects") ? sharedCounts(connection) : Map.<String, Long>of();
            connection.commit();
            return new Inspection("SQLite", tables.size(), counts, diagrams, summary);
        } catch (SQLException e) {
            throw new CliFailure(INVALID_PROJECT, "Unable to read SQLite project: " + e.getMessage());
        }
    }

    private static Map<String, Long> sharedCounts(Connection connection) throws SQLException {
        var columns = new HashSet<String>();
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("PRAGMA table_info(t_diagramobjects)")) {
            while (rows.next()) columns.add(ProjectSnapshot.lower(rows.getString("name")));
        }
        if (!columns.containsAll(List.of("object_id", "diagram_id"))) return Map.of();
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("""
                SELECT COUNT(*), COALESCE(SUM(CASE WHEN appearances > 1 THEN 1 ELSE 0 END), 0)
                FROM (SELECT object_id, COUNT(DISTINCT diagram_id) AS appearances
                      FROM t_diagramobjects WHERE object_id IS NOT NULL AND diagram_id IS NOT NULL GROUP BY object_id)
                """)) {
            rows.next();
            return Map.of("uniquePlacedElements", rows.getLong(1), "sharedPlacedElements", rows.getLong(2));
        }
    }

    @Override
    public ProjectSnapshot snapshot(Path file) throws IOException {
        requireHeader(file, INVALID_PROJECT);
        try (Connection connection = connect(file, "ro")) {
            connection.setAutoCommit(false);
            var result = snapshot(connection);
            connection.commit();
            return result;
        } catch (SQLException e) {
            throw new CliFailure(INVALID_PROJECT, "Unable to export SQLite project: " + e.getMessage());
        }
    }

    static ProjectSnapshot snapshot(Connection connection) throws SQLException {
        var names = new ArrayList<String>();
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT name FROM sqlite_schema WHERE type = 'table' ORDER BY name")) {
            while (rows.next()) {
                String name = rows.getString(1);
                if (!name.startsWith("sqlite_")) names.add(name);
            }
        }
        Map<String, ProjectSnapshot.Table> tables = new LinkedHashMap<>();
        for (String name : names) {
            var columns = new ArrayList<ProjectSnapshot.Column>();
            var entries = new ArrayList<com.fasterxml.jackson.databind.JsonNode>();
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT * FROM main." + quoted(name))) {
                var metadata = rows.getMetaData();
                for (int i = 1; i <= metadata.getColumnCount(); i++) {
                    columns.add(new ProjectSnapshot.Column(ProjectSnapshot.lower(metadata.getColumnName(i)),
                            metadata.getColumnTypeName(i)));
                }
                while (rows.next()) {
                    var row = ModelInput.JSON.createObjectNode();
                    for (int i = 0; i < columns.size(); i++) {
                        row.set(columns.get(i).name(), ProjectSnapshot.scalar(rows.getObject(i + 1)));
                    }
                    entries.add(row);
                }
            }
            tables.put(ProjectSnapshot.lower(name), new ProjectSnapshot.Table(columns, entries));
        }
        if (!tables.keySet().containsAll(MODEL_TABLES)) {
            throw new CliFailure(INVALID_PROJECT, "EA model tables are missing.");
        }
        return new ProjectSnapshot("sqlite", tables);
    }
    private static List<DiagramSummary> inspectDiagrams(Connection connection) throws SQLException {
        Set<String> columns = new HashSet<>();
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("PRAGMA table_info(t_diagram)")) {
            while (rows.next()) columns.add(rows.getString("name").toLowerCase(Locale.ROOT));
        }
        if (!columns.containsAll(DIAGRAM_COLUMNS)) return List.of();

        List<DiagramSummary> diagrams = new ArrayList<>();
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("""
                     SELECT Diagram_ID, Package_ID, Name, Diagram_Type
                     FROM t_diagram ORDER BY Diagram_ID
                     """)) {
            while (rows.next()) {
                diagrams.add(new DiagramSummary(rows.getLong(1), rows.getLong(2), rows.getString(3), rows.getString(4)));
            }
        }
        return diagrams;
    }

    @Override
    public void write(UmlModel model, Path template, Path temporary, LayoutReference reference) throws IOException {
        requireHeader(template, INVALID_TEMPLATE);
        try (Connection source = connect(template, "ro")) {
            // Online backup includes committed WAL data and keeps reference-table row IDs.
            int status = source.unwrap(SQLiteConnection.class).getDatabase().backup("main", temporary.toString(), null);
            if (status != 0) {
                throw new IOException("SQLite could not copy the template (result " + status + ").");
            }
        } catch (SQLException e) {
            throw new CliFailure(INVALID_TEMPLATE, "Unable to read SQLite template: " + e.getMessage());
        }

        try (Connection connection = connect(temporary, "rw")) {
            useSingleFileJournal(connection);
            connection.setAutoCommit(false);
            checkBlank(connection);
            EaModelWriter.write(new SqliteTables(connection), model, reference);
            try (var statement = connection.createStatement();
                 var result = statement.executeQuery("PRAGMA quick_check")) {
                if (!result.next() || !"ok".equals(result.getString(1)) || result.next()) {
                    throw new CliFailure(INVALID_TEMPLATE, "SQLite quick_check failed.");
                }
            }
            connection.commit();
        } catch (SQLException e) {
            throw new CliFailure(INVALID_TEMPLATE, "Unable to use SQLite template: " + e.getMessage());
        }
    }

    static void requireHeader(Path file, CliFailure.Code code) throws IOException {
        try (var input = Files.newInputStream(file)) {
            if (!Arrays.equals(HEADER, input.readNBytes(HEADER.length))) {
                throw new CliFailure(code, "The file does not have a SQLite database header: " + file);
            }
        }
    }

    static Connection connect(Path file, String mode) throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:sqlite:"
                + file.toAbsolutePath().normalize().toUri().toASCIIString() + "?mode=" + mode);
        try (var statement = connection.createStatement()) {
            statement.execute("PRAGMA trusted_schema=OFF");
            return connection;
        } catch (SQLException e) {
            try {
                connection.close();
            } catch (SQLException closeFailure) {
                e.addSuppressed(closeFailure);
            }
            throw e;
        }
    }

    private static void useSingleFileJournal(Connection connection) throws SQLException {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("PRAGMA journal_mode=DELETE")) {
            if (!rows.next() || !"delete".equalsIgnoreCase(rows.getString(1))) {
                throw new SQLException("Unable to set a single-file journal mode for the output.");
            }
        }
    }

    private static Set<String> tableNames(Connection connection) throws SQLException {
        Set<String> names = new HashSet<>();
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT name FROM sqlite_schema WHERE type = 'table'")) {
            while (rows.next()) {
                String name = rows.getString(1).toLowerCase(Locale.ROOT);
                if (!name.startsWith("sqlite_")) names.add(name);
            }
        }
        return names;
    }

    private static long count(Connection connection, String table) throws SQLException {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT COUNT(*) FROM " + quoted(table))) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private static void checkBlank(Connection connection) throws SQLException {
        Set<String> names = tableNames(connection);
        for (String table : MODEL_TABLES) {
            if (!names.contains(table)) {
                throw new CliFailure(INVALID_TEMPLATE, "EA template table is missing: " + table);
            }
            long limit = table.equals("t_package") ? 1 : 0;
            if (count(connection, table) > limit) {
                throw new CliFailure(INVALID_TEMPLATE, "Use a blank EA template. Unexpected rows in " + table + ".");
            }
        }
        for (String table : CLASS_MEMBER_TABLES) {
            if (names.contains(table) && count(connection, table) != 0) {
                throw new CliFailure(INVALID_TEMPLATE, "Expected an empty class member table: " + table + ".");
            }
        }
    }

    private record SqliteTables(Connection connection) implements EaModelWriter.Tables {
        @Override
        public int updateRoot(String name, LocalDateTime now) {
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT Package_ID, Parent_ID FROM t_package")) {
                if (!rows.next()) {
                    return insert("t_package", "Package_ID", Map.of(
                            "Name", name, "Parent_ID", 0, "ea_guid", EaModelWriter.guid(),
                            "CreatedDate", now, "ModifiedDate", now, "Version", "1.0", "TPos", 0));
                }
                long rootId = rows.getLong(1);
                if (rootId <= 0 || rootId > Integer.MAX_VALUE || rows.getLong(2) != 0 || rows.wasNull()) {
                    throw new CliFailure(INVALID_TEMPLATE, "The template package must be a root model.");
                }
                try (var update = connection.prepareStatement(
                        "UPDATE t_package SET Name = ?, ModifiedDate = ? WHERE Package_ID = ?")) {
                    update.setString(1, name);
                    update.setString(2, TIMESTAMP.format(now));
                    update.setLong(3, rootId);
                    update.executeUpdate();
                }
                return (int) rootId;
            } catch (SQLException e) {
                throw new CliFailure(INVALID_TEMPLATE, "Unable to write root model: " + e.getMessage());
            }
        }

        @Override
        public int insert(String table, String idColumn, Map<String, Object> fields) {
            String columns = fields.keySet().stream().map(SqliteRepository::quoted).collect(Collectors.joining(", "));
            String slots = Stream.generate(() -> "?").limit(fields.size()).collect(Collectors.joining(", "));
            String sql = "INSERT INTO " + quoted(table) + " (" + columns + ") VALUES (" + slots + ")";
            if (idColumn != null) sql += " RETURNING " + quoted(idColumn);
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                int index = 1;
                for (Object value : fields.values()) {
                    if (value instanceof LocalDateTime date) {
                        statement.setString(index++, TIMESTAMP.format(date));
                    } else {
                        statement.setObject(index++, value);
                    }
                }
                if (idColumn == null) {
                    statement.executeUpdate();
                    return 0;
                }
                try (var row = statement.executeQuery()) {
                    long id = row.next() ? row.getLong(1) : 0;
                    if (id <= 0 || id > Integer.MAX_VALUE) {
                        throw new SQLException("Expected a generated positive ID in " + idColumn + ".");
                    }
                    return (int) id;
                }
            } catch (SQLException e) {
                throw new CliFailure(INVALID_TEMPLATE, "Unable to write " + table + ": " + e.getMessage());
            }
        }
    }

    // All identifiers are internal constants. Model strings are always bound as parameters.
    private static String quoted(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}
