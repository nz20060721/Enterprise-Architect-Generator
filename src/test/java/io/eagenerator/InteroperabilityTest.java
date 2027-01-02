package io.eagenerator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static io.eagenerator.CliTest.*;
import static io.eagenerator.RepositoryTest.*;
import static io.eagenerator.ModelInput.JSON;
import static org.junit.jupiter.api.Assertions.*;

final class InteroperabilityTest {
    private static final Path ORDER = Path.of("examples/order-fulfilment.json");
    @TempDir Path temp;

    @ParameterizedTest
    @ValueSource(strings = {"eap", "qea", "qeax"})
    void writesSevenDiagramKindsAndExportsBothViews(String extension) throws Exception {
        Path model = temp.resolve("mixed.json");
        var combined = (ObjectNode) JSON.readTree(PROJECT.toFile());
        var entries = (ArrayNode) combined.path("diagrams");
        JSON.readTree(ORDER.toFile()).path("diagrams").forEach(entries::add);
        JSON.writeValue(model.toFile(), combined);
        Path base = template(extension);
        byte[] original = Files.readAllBytes(base);
        Path project = temp.resolve("out." + extension);
        call("generate", model.toString(), base.toString(), project.toString(), "--json").ok();
        JsonNode inspection = call("inspect", project.toString(), "--json").ok();
        assertEquals(7, inspection.path("diagrams").size());

        byte[] generated = Files.readAllBytes(project);
        JsonNode exported = call("export", project.toString(), "--json").ok();
        assertEquals(7, exported.at("/snapshot/tables/t_diagram/rows").size());
        var nativeRows = exported.at("/snapshot/tables/t_connector/rows").findValues("connector_type").stream()
                .map(JsonNode::asText).toList();
        assertTrue(nativeRows.containsAll(List.of("Sequence", "StateFlow", "ControlFlow", "Deployment", "CommunicationPath")));
        JsonNode modelExport = call("export", project.toString(), "--ir", "--json").ok();
        assertEquals(7, modelExport.path("diagrams").size());
        assertEquals("asyncMessage", modelExport.at("/diagrams/3/relationships/1/type").asText());
        assertEquals("reply", modelExport.at("/diagrams/3/relationships/2/type").asText());
        assertEquals("stock available", modelExport.at("/diagrams/5/relationships/1/guard").asText());
        assertEquals("reserve stock", modelExport.at("/diagrams/5/relationships/1/effect").asText());
        assertTrue(call("diff", project.toString(), model.toString(), "--json").ok().path("equal").asBoolean());
        assertArrayEquals(original, Files.readAllBytes(base));
        assertArrayEquals(generated, Files.readAllBytes(project));
        if (extension.equals("eap")) {
            call("update", project.toString(), write("not-a-jet-patch.json", Map.of(
                    "baseRevision", exported.path("revision").asText(), "edits", List.of())).toString(), "--dry-run",
                    "--json").error(6, "UNSUPPORTED_FEATURE");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"qea", "qeax"})
    void previewsAppliesConflictsAndRollsBackWithStableGuids(String extension) throws Exception {
        Path project = generate(extension);
        try (var db = sqlite(project); var stmt = db.createStatement()) {
            stmt.execute("ALTER TABLE t_object ADD COLUMN FutureColumn BLOB");
            stmt.execute("UPDATE t_object SET FutureColumn = X'01FF' WHERE Object_Type != 'Package'");
            stmt.execute("PRAGMA journal_mode=WAL");
            stmt.execute("PRAGMA wal_autocheckpoint=0");
            stmt.execute("INSERT INTO test_reference VALUES ('committed in WAL')");

            JsonNode before = call("export", project.toString(), "--json").ok();
            JsonNode object = findRow(before, "t_object", "object_type", "Class");
            String guid = object.path("ea_guid").asText();
            assertEquals("Af8=", object.at("/futurecolumn/$base64").asText());
            assertEquals(2, before.at("/snapshot/tables/test_reference/rows").size());

            Path patch = write("patch.json", new ProjectUpdate.Patch(before.path("revision").asText(),
                    List.of(new ProjectUpdate.Edit("element", guid, "name", object.path("name").asText(), "Renewed name"),
                            new ProjectUpdate.Edit("element", guid, "notes", object.path("note").textValue(), "审计备注"))));
            var preview = call("update", project.toString(), patch.toString(), "--dry-run", "--json").ok();
            assertTrue(preview.path("dryRun").asBoolean());
            assertEquals(before, call("export", project.toString(), "--json").ok());

            Path backup = temp.resolve("before." + extension);
            var receipt = call("update", project.toString(), patch.toString(), "--backup", backup.toString(), "--json");
            var result = receipt.ok();
            assertEquals(preview.path("afterRevision"), result.path("afterRevision"));
            assertEquals(before, call("export", backup.toString(), "--json").ok());
            var updated = call("export", project.toString(), "--json").ok();
            JsonNode changed = findRow(updated, "t_object", "ea_guid", guid);
            assertEquals("Renewed name", changed.path("name").asText());
            assertEquals("审计备注", changed.path("note").asText());
            assertEquals(object.path("futurecolumn"), changed.path("futurecolumn"));
            var changes = call("diff", backup.toString(), project.toString(), "--json").ok().path("changes");
            assertEquals(1, changes.size());
            assertEquals("modify", changes.get(0).path("kind").asText());

            call("update", project.toString(), patch.toString(), "--dry-run", "--json").error(7, "CONFLICT");
            Path undo = temp.resolve("receipt.json");
            Files.writeString(undo, receipt.out());
            Path postUpdate = temp.resolve("rollback-safety." + extension);
            call("rollback", project.toString(), undo.toString(), "--backup", postUpdate.toString(), "--json").ok();
            assertEquals(before, call("export", project.toString(), "--json").ok());
            assertEquals(updated, call("export", postUpdate.toString(), "--json").ok());
        }
    }

    @Test
    void rollsBackEveryEditWhenTheDatabaseRejectsOne() throws Exception {
        Path project = generate("qea");
        try (var db = sqlite(project); var s = db.createStatement()) {
            s.execute("""
                    CREATE TRIGGER stop_name BEFORE UPDATE OF Name ON t_diagram
                    BEGIN SELECT RAISE(ABORT, 'test edit rejection'); END
                    """);
        }
        var before = call("export", project.toString(), "--json").ok();
        var object = findRow(before, "t_object", "object_type", "Class");
        var diagram = before.at("/snapshot/tables/t_diagram/rows/0");
        Path patch = write("patch.json", new ProjectUpdate.Patch(before.path("revision").asText(), List.of(
                new ProjectUpdate.Edit("element", object.path("ea_guid").asText(), "name", object.path("name").asText(), "First"),
                new ProjectUpdate.Edit("diagram", diagram.path("ea_guid").asText(), "name", diagram.path("name").asText(), "Second"))));
        Path backup = temp.resolve("failed.qea");
        call("update", project.toString(), patch.toString(), "--backup", backup.toString(), "--json").error(7, "CONFLICT");
        assertFalse(Files.exists(backup));
        assertEquals(before, call("export", project.toString(), "--json").ok());
    }

    @Test
    void diffsDesiredIrIntoAnApplicablePatch() throws Exception {
        Path project = generate("qea");
        var desired = (ObjectNode) JSON.readTree(PROJECT.toFile());
        var changed = (ObjectNode) desired.at("/diagrams/1/elements/0");
        changed.put("name", "Updated member");
        changed.put("notes", "Updated in an IR file.");
        Path input = write("desired.json", desired);
        var delta = call("diff", project.toString(), input.toString(), "--json");
        var result = delta.ok();
        assertFalse(result.path("equal").asBoolean());
        assertEquals(2, result.at("/patch/edits").size());
        Path patch = temp.resolve("changes.json");
        Files.writeString(patch, delta.out());
        call("update", project.toString(), patch.toString(), "--dry-run", "--json").ok();
        call("update", project.toString(), patch.toString(), "--backup",
                temp.resolve("before.qea").toString(), "--json").ok();
        assertTrue(call("diff", project.toString(), input.toString(), "--json").ok().path("equal").asBoolean());
    }
    @Test
    void readsSnapshotFilesAndReportsUnavailableProjection() throws Exception {
        Path project = generate("qea");
        Path snapshot = temp.resolve("snapshot.json");
        Files.writeString(snapshot, call("export", project.toString(), "--json").out());
        assertTrue(call("diff", snapshot.toString(), project.toString(), "--json").ok().path("equal").asBoolean());
        try (var db = sqlite(project); var s = db.createStatement()) {
            s.execute("UPDATE t_diagram SET Diagram_Type = 'Future' WHERE Diagram_ID = 1");
        }
        call("export", project.toString(), "--ir", "--json").error(6, "UNSUPPORTED_FEATURE");
        assertEquals("Future", findRow(call("export", project.toString(), "--json").ok(),
                "t_diagram", "diagram_type", "Future").path("diagram_type").asText());
    }

    @Test
    void xmiRoundTripRetainsUmlAndRejectsUnsupportedInput() throws Exception {
        Path file = temp.resolve("library.xmi");
        call("xmi-export", PROJECT.toString(), file.toString(), "--json").ok();
        String xml = Files.readString(file);
        assertTrue(xml.contains("uml:InterfaceRealization"));
        assertTrue(xml.contains("uml:Include"));
        assertTrue(xml.contains("uml:Class"));
        assertTrue(xml.contains("uml:LiteralUnlimitedNatural"));
        var imported = call("xmi-import", file.toString(), "--json").ok();
        Path output = write("round-trip.json", imported);
        assertTrue(call("diff", PROJECT.toString(), output.toString(), "--json").ok().path("equal").asBoolean());
        call("xmi-export", PROJECT.toString(), file.toString(), "--json").error(5, "OUTPUT_EXISTS");
        Path unsupported = temp.resolve("behavior.xmi");
        call("xmi-export", ORDER.toString(), unsupported.toString(), "--json").error(6, "UNSUPPORTED_FEATURE");
        assertFalse(Files.exists(unsupported));
        var deploy = (ObjectNode) JSON.readTree(ORDER.toFile());
        var diagrams = (ArrayNode) deploy.path("diagrams");
        diagrams.remove(0);
        diagrams.remove(0);
        diagrams.remove(0);
        Path deployModel = write("deployment.json", deploy);
        Path deployXmi = temp.resolve("deployment.xmi");
        call("xmi-export", deployModel.toString(), deployXmi.toString(), "--json").ok();
        Path deployReadback = write("deployment-read.json", call("xmi-import", deployXmi.toString(), "--json").ok());
        assertTrue(call("diff", deployModel.toString(), deployReadback.toString(), "--json").ok().path("equal").asBoolean());

        Path unsupportedAttribute = temp.resolve("unsupported-property.xmi");
        Files.writeString(unsupportedAttribute, xml.replace("xmi:type=\"uml:Class\"", "xmi:type=\"uml:Class\" isAbstract=\"true\""));
        call("xmi-import", unsupportedAttribute.toString(), "--json").error(6, "UNSUPPORTED_FEATURE");
        Path invalid = temp.resolve("invalid.xmi");
        Files.writeString(invalid, "<!DOCTYPE xmi><xmi/>");
        call("xmi-import", invalid.toString(), "--json").error(3, "INVALID_MODEL");
    }

    @Test
    void mcpNegotiatesAndInvokesActualToolsWithinWorkspace() throws Exception {
        Path model = temp.resolve("model.json");
        Files.copy(ORDER, model);
        Path base = template("qea");
        String requests = """
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"test","version":"0"}}}
                {"jsonrpc":"2.0","method":"notifications/initialized"}
                {"jsonrpc":"2.0","id":"list","method":"tools/list"}
                {"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"ea_generate","arguments":{"model":"model.json","template":"base.qea","output":"mcp.qea"}}}
                {"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"ea_export","arguments":{"project":"mcp.qea"}}}
                {"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"ea_validate","arguments":{"model":"../outside.json"}}}
                {"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"ea_generate","arguments":{"model":"model.json","template":"base.qea","output":"regenerated.qea","layoutFrom":"mcp.qea"}}}
                {"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"ea_generate","arguments":{"model":"model.json","template":"base.qea","output":"outside.qea","layoutFrom":"../outside.qea"}}}
                {"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"ea_render","arguments":{"input":"mcp.qea","output":"view.html","theme":"dark"}}}
                {"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"ea_render","arguments":{"input":"model.json","output":"../escape.html"}}}
                {"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"ea_render_check","arguments":{"input":"model.json"}}}
                {"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"ea_list_diagrams","arguments":{"input":"model.json"}}}
                """;
        var output = new ByteArrayOutputStream();
        McpServer.serve(temp, new ByteArrayInputStream(requests.getBytes(StandardCharsets.UTF_8)), output);
        var lines = output.toString(StandardCharsets.UTF_8).lines().toList();
        assertEquals(11, lines.size());
        assertTrue(Files.exists(temp.resolve("view.html")));
        for(int i=7;i<=10;i++) assertEquals(i==8,JSON.readTree(lines.get(i)).at("/result/isError").asBoolean());
        assertEquals("2025-06-18", JSON.readTree(lines.get(0)).at("/result/protocolVersion").asText());
        assertEquals(17, JSON.readTree(lines.get(1)).at("/result/tools").size());
        assertFalse(JSON.readTree(lines.get(2)).at("/result/isError").asBoolean());
        var exported = JSON.readTree(JSON.readTree(lines.get(3)).at("/result/content/0/text").asText());
        assertEquals(4, exported.at("/result/snapshot/tables/t_diagram/rows").size());
        assertTrue(JSON.readTree(lines.get(4)).at("/result/isError").asBoolean());
        assertFalse(JSON.readTree(lines.get(5)).at("/result/isError").asBoolean());
        assertTrue(JSON.readTree(lines.get(6)).at("/result/isError").asBoolean());
        assertFalse(Files.exists(temp.resolve("outside.qea")));
    }

    private Path generate(String extension) throws Exception {
        Path project = temp.resolve("project." + extension);
        call("generate", PROJECT.toString(), template(extension).toString(), project.toString(), "--json").ok();
        return project;
    }

    private Path template(String extension) throws Exception {
        Path base = temp.resolve("base.qea");
        seedSqlite(base);
        if (!"eap".equals(extension)) return base;
        Path jet = temp.resolve("base.eapx");
        seedJet(base, jet);
        return jet;
    }

    private Path write(String name, Object value) throws IOException {
        Path path = temp.resolve(name);
        JSON.writeValue(path.toFile(), value);
        return path;
    }

    private static JsonNode findRow(JsonNode snapshot, String table, String key, String value) {
        for (JsonNode row : snapshot.at("/snapshot/tables/" + table + "/rows")) {
            if (value.equals(row.path(key).asText())) return row;
        }
        throw new AssertionError("Row not found in " + table + ": " + value);
    }
}
