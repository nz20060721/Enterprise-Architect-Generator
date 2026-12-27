package io.eagenerator;

import com.healthmarketscience.jackcess.ColumnBuilder;
import com.healthmarketscience.jackcess.DataType;
import com.healthmarketscience.jackcess.Database;
import com.healthmarketscience.jackcess.DatabaseBuilder;
import com.healthmarketscience.jackcess.TableBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static io.eagenerator.CliTest.*;
import static org.junit.jupiter.api.Assertions.*;

final class RepositoryTest {
    @TempDir Path temp;

    @ParameterizedTest
    @ValueSource(strings = {"qea", "qeax"})
    void generatesAndInspectsSqliteWithActualModelRows(String format) throws Exception {
        Path template = temp.resolve("空白 #模板 %.qea");
        seedSqlite(template);
        byte[] original = Files.readAllBytes(template);
        Path output = temp.resolve("生成 用例图." + format);
        var generated = call("generate", IR.toString(), "--format", format, "--template", template.toString(),
                "--output", output.toString(), "--json").ok();
        assertEquals(format, generated.path("format").asText());
        assertEquals(output.toString(), generated.path("output").asText());
        var inspection = call("inspect", output.toString(), "--json").ok();
        assertEquals("SQLite", inspection.path("storageFormat").asText());
        assertEquals(10, inspection.path("tableCount").asInt());
        assertEquals(2, inspection.at("/tables/t_package").asInt());
        assertEquals(5, inspection.at("/tables/t_object").asInt());
        assertEquals(1, inspection.at("/tables/t_diagram").asInt());
        assertEquals(3, inspection.at("/tables/t_connector").asInt());
        assertEquals(4, inspection.at("/tables/t_diagramobjects").asInt());
        assertEquals(3, inspection.at("/tables/t_diagramlinks").asInt());

        try (var db = sqlite(output)) {
            assertEquals("ok", scalar(db, "PRAGMA integrity_check"));
            assertEquals("delete", scalar(db, "PRAGMA journal_mode"));
            assertEquals("42", scalar(db, "SELECT rowid FROM test_reference"));
            assertEquals("图书借阅系统", scalar(db, "SELECT Name FROM t_package WHERE Package_ID = 10"));
            assertEquals("图书借阅用例图", scalar(db, "SELECT Name FROM t_diagram WHERE Diagram_Type = 'Use Case'"));
            assertEquals("核验借阅资格。", scalar(db, "SELECT Note FROM t_object WHERE Name = '借阅图书'"));
            assertEquals("1", scalar(db, """
                    SELECT COUNT(*) FROM t_package p JOIN t_object o ON p.ea_guid = o.ea_guid
                    WHERE o.Object_Type = 'Package' AND o.PDATA1 = CAST(p.Package_ID AS TEXT)
                    """));
            assertEquals("3", scalar(db, """
                    SELECT count(*) FROM t_connector c
                    JOIN t_diagramlinks l ON c.Connector_ID = l.ConnectorID
                    JOIN t_diagramobjects a ON a.Object_ID = c.Start_Object_ID AND a.Diagram_ID = l.DiagramID
                    JOIN t_diagramobjects b ON b.Object_ID = c.End_Object_ID AND b.Diagram_ID = l.DiagramID
                    WHERE l.Style LIKE '%SOID=' || substr(a.ObjectStyle, 6, 8) || ';%'
                      AND l.Style LIKE '%EOID=' || substr(b.ObjectStyle, 6, 8) || ';%'
                    """));
            assertEquals("1", scalar(db, """
                    SELECT count(*) FROM t_connector c
                    JOIN t_object a ON c.Start_Object_ID = a.Object_ID JOIN t_object b ON c.End_Object_ID = b.Object_ID
                    WHERE c.Stereotype = 'include' AND a.Name = '借阅图书' AND b.Name = '核验资格'
                    """));
            try (var statement = db.createStatement(); var rows = statement.executeQuery("PRAGMA foreign_key_check")) {
                assertFalse(rows.next());
            }
        }
        assertArrayEquals(original, Files.readAllBytes(template));
        byte[] before = Files.readAllBytes(output);
        call("generate", IR.toString(), template.toString(), output.toString(), "--json").error(5, "OUTPUT_EXISTS");
        assertArrayEquals(before, Files.readAllBytes(output));
        noTemporaryFiles();
    }

    @Test
    void acceptsEmptyRootAndUsesCommittedWalContent() throws Exception {
        Path base = temp.resolve("wal.qea");
        seedSqlite(base);
        try (var db = sqlite(base); var statement = db.createStatement()) {
            assertEquals("wal", scalar(db, "PRAGMA journal_mode=WAL"));
            statement.execute("PRAGMA wal_autocheckpoint=0");
            statement.execute("DELETE FROM t_package");
            statement.execute("UPDATE test_reference SET Name = 'committed in WAL'");
            Path output = temp.resolve("from-wal.qea");
            call("generate", LEGACY.toString(), base.toString(), output.toString(), "--json").ok();
            try (var produced = sqlite(output)) {
                assertEquals("committed in WAL", scalar(produced, "SELECT Name FROM test_reference"));
                assertEquals("2", scalar(produced, "SELECT count(*) FROM t_package"));
                assertEquals("1", scalar(produced, "SELECT count(*) FROM t_package WHERE Parent_ID=0"));
                assertEquals("0", scalar(db, "SELECT count(*) FROM t_package"));
            }
            assertFalse(Files.exists(Path.of(output + "-wal")));
        }
        noTemporaryFiles();
    }

    @Test
    void refusesNonblankAndBrokenTemplatesWithoutPublishing() throws Exception {
        Path base = temp.resolve("base.qea");
        seedSqlite(base);
        Path output = temp.resolve("failed.qea");
        try (var db = sqlite(base); var statement = db.createStatement()) {
            statement.execute("INSERT INTO t_package (Parent_ID, Name) VALUES (10, 'unexpected')");
        }
        call("generate", IR.toString(), base.toString(), output.toString(), "--json").error(4, "INVALID_TEMPLATE");
        try (var db = sqlite(base); var statement = db.createStatement()) {
            statement.execute("DELETE FROM t_package WHERE Parent_ID <> 0");
            statement.execute("""
                    CREATE TRIGGER reject_connectors BEFORE INSERT ON t_connector
                    BEGIN SELECT RAISE(ABORT, 'simulated failure'); END
                    """);
        }
        byte[] before = Files.readAllBytes(base);
        call("generate", IR.toString(), base.toString(), output.toString(), "--json").error(4, "INVALID_TEMPLATE");
        assertFalse(Files.exists(output));
        assertArrayEquals(before, Files.readAllBytes(base));
        noTemporaryFiles();
    }

    @Test
    void describesMissingTablesAndRejectsCorruptProjects() throws Exception {
        Path incomplete = temp.resolve("incomplete.qeax");
        seedSqlite(incomplete);
        try (var db = sqlite(incomplete); var statement = db.createStatement()) {
            statement.execute("DROP TABLE t_diagramlinks");
        }
        assertTrue(call("inspect", incomplete.toString(), "--json").ok().at("/tables/t_diagramlinks").isNull());
        call("generate", IR.toString(), incomplete.toString(), temp.resolve("test.qea").toString(),
                "--json").error(4, "INVALID_TEMPLATE");
        Files.writeString(incomplete, "not an SQLite database");
        call("inspect", incomplete.toString(), "--json").error(4, "INVALID_PROJECT");
        noTemporaryFiles();
    }

    @Test
    void concurrentGeneratorsCannotReplaceEachOthersOutput() throws Exception {
        Path base = temp.resolve("base.qea");
        seedSqlite(base);
        Path output = temp.resolve("same.qea");
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        Callable<Reply> generate = () -> {
            ready.countDown();
            assertTrue(start.await(10, TimeUnit.SECONDS));
            return call("generate", IR.toString(), base.toString(), output.toString(), "--json");
        };
        var workers = Executors.newFixedThreadPool(2);
        try {
            var first = workers.submit(generate);
            var second = workers.submit(generate);
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            Reply a = first.get(10, TimeUnit.SECONDS);
            Reply b = second.get(10, TimeUnit.SECONDS);
            if (a.status() == 0) {
                a.ok();
                b.error(5, "OUTPUT_EXISTS");
            } else {
                b.ok();
                a.error(5, "OUTPUT_EXISTS");
            }
        } finally {
            workers.shutdownNow();
        }
        assertEquals(1, call("inspect", output.toString(), "--json").ok().at("/tables/t_diagram").asInt());
        noTemporaryFiles();
    }

    @Test
    void legacyPositionalCommandAndJetInspectionStillWork() throws Exception {
        Path sourceSchema = temp.resolve("schema.qea");
        seedSqlite(sourceSchema);
        Path template = temp.resolve("custom.eapx");
        seedJet(sourceSchema, template);
        byte[] original = Files.readAllBytes(template);
        Path output = temp.resolve("library.eap");
        Reply generated = call("generate", LEGACY.toString(), template.toString(), output.toString());
        assertEquals(0, generated.status(), generated.err());
        assertTrue(generated.out().startsWith("Created "));
        assertEquals(1, call("inspect", output.toString(), "--json").ok().at("/tables/t_diagram").asInt());
        assertTrue(call("inspect", output.toString()).out().startsWith("Format: V2000 | tables: 9"));
        assertEquals(1, call("inspect", template.toString(), "--json").ok().at("/tables/t_package").asInt());
        try (var db = new DatabaseBuilder(output).setReadOnly(true).open()) {
            assertEquals("Use Case", db.getTable("t_diagram").iterator().next().getString("Diagram_Type"));
            assertEquals(2, db.getTable("t_package").getRowCount());
            assertEquals(db.getTable("t_connector").getRowCount(), db.getTable("t_diagramlinks").getRowCount());
        }
        assertArrayEquals(original, Files.readAllBytes(template));
        noTemporaryFiles();
    }

    private void noTemporaryFiles() throws IOException {
        try (var files = Files.list(temp)) {
            assertTrue(files.noneMatch(file -> file.getFileName().toString().startsWith(".ea-generator-")));
        }
    }

    static Connection sqlite(Path file) throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + file.toUri().toASCIIString());
    }

    static void seedSqlite(Path file) throws SQLException, IOException {
        try (var input = Objects.requireNonNull(RepositoryTest.class.getResourceAsStream("/synthetic-ea.sql"));
             var db = sqlite(file); var statement = db.createStatement()) {
            String script = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            for (String sql : script.split(";")) {
                if (!sql.isBlank()) statement.execute(sql);
            }
        }
    }

    static String scalar(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            assertTrue(rows.next(), sql);
            return rows.getString(1);
        }
    }

    static void seedJet(Path source, Path file) throws IOException, SQLException {
        try (var schema = sqlite(source); var statement = schema.createStatement();
             var db = DatabaseBuilder.create(Database.FileFormat.V2000, file.toFile())) {
            var tables = new java.util.ArrayList<>(RepositoryBackend.MODEL_TABLES);
            tables.addAll(RepositoryBackend.CLASS_MEMBER_TABLES);
            for (String table : tables) {
                TableBuilder builder = new TableBuilder(table);
                try (var columns = statement.executeQuery("PRAGMA table_info(" + table + ")")) {
                    while (columns.next()) {
                        DataType type = switch (columns.getString("type")) {
                            case "INTEGER" -> DataType.LONG;
                            case "DATETIME" -> DataType.SHORT_DATE_TIME;
                            case "BOOLEAN" -> DataType.BOOLEAN;
                            case "MEMO" -> DataType.MEMO;
                            default -> DataType.TEXT;
                        };
                        var column = new ColumnBuilder(columns.getString("name"), type);
                        if (type == DataType.TEXT) column.setLengthInUnits(255);
                        if (columns.getInt("pk") == 1) column.setAutoNumber(true);
                        builder.addColumn(column);
                    }
                }
                builder.toTable(db);
            }
            db.getTable("t_package").addRowFromMap(
                    new java.util.HashMap<>(java.util.Map.of("Name", "Blank", "Parent_ID", 0, "ea_guid", "{12345678-1234-4123-8123-123456789ABC}")));
        }
    }
}
