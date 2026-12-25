package io.eagenerator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static io.eagenerator.CliTest.call;
import static io.eagenerator.ModelInput.JSON;
import static io.eagenerator.RepositoryTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

final class SourceAnalyzerTest {
    @TempDir Path temp;

    @ParameterizedTest
    @CsvSource({"java,eap", "java,qea", "python,eap", "python,qea", "python,qeax", "typescript,eap", "typescript,qea", "typescript,qeax", "javascript,qea"})
    void sourceToNativeDatabase(String language, String format) throws Exception {
        if (!language.equals("java")) {
            String configured = System.getenv(language.equals("python") ? "EA_GENERATOR_PYTHON" : "EA_GENERATOR_BABEL");
            if (configured != null) assertTrue(SourceParsers.available(language), "Configured parser must be usable");
            else assumeTrue(SourceParsers.available(language), "Configure trusted parser runtime for this adapter");
        }
        Path model = temp.resolve("模型.json");
        var analysis = call("analyze", "examples/source/" + language, "--language", language, "--output", model.toString(), "--json").ok();
        assertEquals(2, analysis.path("files").asInt());
        assertEquals(4, analysis.at("/model/elements").size());
        assertTrue(analysis.path("symbols").size() >= 4);
        assertTrue(analysis.at("/model/relationships").size() >= 2);
        assertTrue(analysis.at("/model/diagrams").size() >= 3);
        var second = call("analyze", "examples/source/" + language, "--language", language, "--json").ok();
        assertEquals(analysis.path("model"), second.path("model"));
        call("validate", model.toString(), "--json").ok();
        var base = temp.resolve("blank.qea"); seedSqlite(base);
        if (format.equals("eap")) { var jet = temp.resolve("blank.eapx"); seedJet(base, jet); base = jet; }
        var out = temp.resolve("项目." + format);
        call("generate", model.toString(), base.toString(), out.toString(), "--json").ok();
        var nativeModel = call("query", out.toString(), "--json").ok().path("model");
        assertEquals(4, nativeModel.path("elements").size());
        assertTrue(call("check", out.toString(), "--json").ok().path("valid").asBoolean());
        var header = Files.readAllBytes(out);
        if (format.equals("eap")) assertTrue(new String(header, 4, 15, java.nio.charset.StandardCharsets.US_ASCII).startsWith("Standard Jet DB"));
        else assertTrue(new String(header, 0, 15, java.nio.charset.StandardCharsets.US_ASCII).startsWith("SQLite format 3"));
        if (language.equals("python")) assertTrue(nativeModel.toString().contains("图书馆"));
        assertTrue(nativeModel.toString().contains(analysis.at("/symbols/0/guid").asText()));
    }

    @Test void sourceSyncPreservesManualEditsAndRollback() throws Exception {
        Path source = temp.resolve("src"); Files.createDirectory(source);
        Path file = source.resolve("A.java"); Files.writeString(file, "class A { int old; }");
        Path baseline = temp.resolve("baseline.json");
        call("analyze", source.toString(), "--language", "java", "--output", baseline.toString(), "--json").ok();
        Path base = temp.resolve("base.qea"); seedSqlite(base);
        Path project = temp.resolve("out.qea"); call("generate", baseline.toString(), base.toString(), project.toString(), "--json").ok();
        try (var connection = sqlite(project); var statement = connection.createStatement()) {
            statement.execute("UPDATE t_diagramobjects SET RectLeft=1000, RectRight=1250 WHERE Object_ID IN (SELECT Object_ID FROM t_object WHERE Name='A')");
        }
        var old = ProjectSnapshot.read(project);
        Files.writeString(file, "class A { long old; int added; } class B { A dependency; }");
        var preview = call("sync", source.toString(), "--language", "java", "--baseline", baseline.toString(), "--project", project.toString(), "--dry-run", "--json").ok();
        assertTrue(preview.path("changed").asBoolean());
        assertEquals(old, ProjectSnapshot.read(project));
        Path patch = temp.resolve("patch.json"); JSON.writeValue(patch.toFile(), preview.path("patch"));
        Path backup = temp.resolve("backup.qea");
        var receipt = call("update", project.toString(), patch.toString(), "--backup", backup.toString(), "--json").ok();
        assertEquals(old, ProjectSnapshot.read(backup));
        assertTrue(call("query", project.toString(), "--json").ok().toString().contains("added"));
        assertTrue(ProjectSnapshot.read(project).rows("t_diagramobjects").stream().anyMatch(r -> r.path("rectleft").asInt() == 1000));
        Path undo = temp.resolve("receipt.json"); JSON.writeValue(undo.toFile(), receipt);
        call("rollback", project.toString(), undo.toString(), "--backup", temp.resolve("undo.qea").toString(), "--json").ok();
        assertEquals(old, ProjectSnapshot.read(project));
        Files.writeString(file, "class Renamed {} ");
        call("sync", source.toString(), "--language", "java", "--baseline", baseline.toString(), "--project", project.toString(), "--dry-run", "--json").error(7, "CONFLICT");
        assertEquals(old, ProjectSnapshot.read(project));
    }

    @Test void aBoundedReadRejectsMalformedOrOversizedSources() throws Exception {
        Files.writeString(temp.resolve("A.java"), "class A {");
        call("analyze", temp.toString(), "--language", "java", "--json").error(3, "INVALID_MODEL");
        Files.writeString(temp.resolve("A.java"), "class A {}");
        Files.writeString(temp.resolve("B.java"), "class B {}");
        call("analyze", temp.toString(), "--language", "java", "--max-files", "1", "--json").error(3, "INVALID_MODEL");
        assertEquals(1, call("analyze", temp.toString(), "--language", "java", "--exclude", "B.java", "--json").ok().path("files").asInt());
        Path ignored = temp.resolve("node_modules"); Files.createDirectory(ignored); Files.writeString(ignored.resolve("Bad.java"), "invalid");
        assertEquals(2, call("analyze", temp.toString(), "--language", "java", "--json").ok().path("files").asInt());
    }

    @Test void pythonNeverExecutesModuleCode() throws Exception {
        assumeTrue(SourceParsers.available("python"));
        Files.writeString(temp.resolve("unsafe.py"), "raise RuntimeError('must not execute')\nclass Safe:\n    value: int\n");
        assertEquals(2, call("analyze", temp.toString(), "--language", "python", "--json").ok().at("/model/elements").size());
    }

    @Test void mcpSourceAnalysisRemainsWorkspaceBound() throws Exception {
        Files.createDirectory(temp.resolve("src"));
        Files.writeString(temp.resolve("src/A.java"), "class A {} ");
        String requests = """
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}
                {"jsonrpc":"2.0","method":"notifications/initialized"}
                {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"ea_analyze","arguments":{"source":"src","language":"java","output":"model.json"}}}
                {"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"ea_analyze","arguments":{"source":"../outside","language":"java"}}}
                {"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"ea_analyze","arguments":{"source":"src","language":"java","output":"../outside.json"}}}
                """;
        var bytes = new java.io.ByteArrayOutputStream();
        McpServer.serve(temp, new java.io.ByteArrayInputStream(requests.getBytes(java.nio.charset.StandardCharsets.UTF_8)), bytes);
        var replies = bytes.toString(java.nio.charset.StandardCharsets.UTF_8).lines().toList();
        assertEquals(4, replies.size());
        assertFalse(JSON.readTree(replies.get(1)).at("/result/isError").asBoolean());
        assertTrue(Files.isRegularFile(temp.resolve("model.json")));
        assertTrue(JSON.readTree(replies.get(2)).at("/result/isError").asBoolean());
        assertTrue(JSON.readTree(replies.get(3)).at("/result/isError").asBoolean());
    }

    @Test void writesSyntheticNativeFixturesOnlyWhenRequested() throws Exception {
        String directory = System.getProperty("ea.native.fixtures");
        assumeTrue(directory != null);
        Path root = Path.of(directory); Files.createDirectories(root);
        Path qea = root.resolve("blank.qea"); seedSqlite(qea); seedJet(qea, root.resolve("blank.eapx"));
    }
}
