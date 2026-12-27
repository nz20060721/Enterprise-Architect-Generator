package io.eagenerator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static io.eagenerator.CliTest.call;
import static io.eagenerator.RepositoryTest.seedSqlite;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

final class ReliabilityTest {
    @TempDir Path root;

    private static final String MODEL = "examples/shared-library.json";

    @ParameterizedTest
    @ValueSource(strings = {
            "DROP TABLE t_operationparams",
            "ALTER TABLE t_object RENAME COLUMN ea_guid TO missing_guid",
            "DROP TABLE t_diagramobjects; CREATE TABLE t_diagramobjects (Diagram_ID TEXT, Object_ID INTEGER, Sequence INTEGER, RectTop INTEGER, RectBottom INTEGER, RectLeft INTEGER, RectRight INTEGER, ObjectStyle TEXT)",
            "UPDATE t_package SET Parent_ID=42",
            "UPDATE t_package SET ea_guid='invalid'",
            "CREATE TABLE extra (id INTEGER REFERENCES t_package(Package_ID)); INSERT INTO extra VALUES (12345)"
    })
    void rejectsBrokenTemplatesBeforePublishing(String sql) throws Exception {
        var blank = root.resolve("blank.qea");
        seedSqlite(blank);
        try (var db = SqliteRepository.connect(blank, "rw"); var statement = db.createStatement()) {
            for (String part : sql.split(";")) statement.execute(part);
        }
        var original = Files.readAllBytes(blank);
        call("generate", MODEL, blank.toString(), root.resolve("out.qea").toString(), "--json").error(4, "INVALID_TEMPLATE");
        assertArrayEquals(original, Files.readAllBytes(blank));
        try (var entries = Files.list(root)) {
            assertEquals(List.of(blank), entries.toList());
        }
    }

    @Test void rejectsMislabelledAndTruncatedDatabases() throws Exception {
        var blank = root.resolve("wrong.eap");
        seedSqlite(blank);
        var output = root.resolve("out.qea");
        call("generate", MODEL, blank.toString(), output.toString(), "--json").error(4, "INVALID_TEMPLATE");
        var broken = root.resolve("broken.qea");
        Files.write(broken, java.util.Arrays.copyOf(Files.readAllBytes(blank), 512));
        call("generate", MODEL, broken.toString(), output.toString(), "--json").error(4, "INVALID_TEMPLATE");
        assertFalse(Files.exists(output));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE t_attribute SET ea_guid=lower((SELECT ea_guid FROM t_operation LIMIT 1))",
            "UPDATE t_object SET Package_ID=99999",
            "UPDATE t_object SET PDATA1='99999' WHERE Object_Type='Package'",
            "UPDATE t_object SET ea_guid='invalid' WHERE Name='Library'",
            "UPDATE t_diagramobjects SET Diagram_ID=99999",
            "UPDATE t_diagramobjects SET RectRight=RectLeft",
            "UPDATE t_diagramobjects SET Object_ID=99999",
            "UPDATE t_connector SET End_Object_ID=99999",
            "UPDATE t_attribute SET Object_ID=99999",
            "UPDATE t_operation SET Object_ID=99999",
            "UPDATE t_operationparams SET OperationID=99999"
    })
    void checksNativeReferencesAndIdentities(String sql) throws Exception {
        var base = root.resolve("blank.qea");
        seedSqlite(base);
        var output = root.resolve("project.qea");
        call("generate", MODEL, base.toString(), output.toString(), "--json").ok();
        var check = call("check", output.toString(), "--json").ok();
        assertEquals(4, check.at("/modelCounts/elements").asInt());
        assertEquals(2, check.at("/modelCounts/diagrams").asInt());
        try (var db = SqliteRepository.connect(output, "rw"); var statement = db.createStatement()) {
            assertTrue(statement.executeUpdate(sql) > 0);
        }
        var failure = call("check", output.toString(), "--json").error(4, "INVALID_PROJECT");
        assertEquals("error", failure.path("status").asText());
    }

    @Test void supportsEmptyModelsAndPreservesUnicodeOnRepeatedGeneration() throws Exception {
        var base = root.resolve("blank.qea");
        seedSqlite(base);
        var model = root.resolve("empty.json");
        Files.writeString(model, """
                {"irVersion":2,"kind":"project","projectId":"empty","model":"Empty",
                "packages":[],"elements":[],"relationships":[],"diagrams":[]}
                """);
        var first = root.resolve("first.qea");
        var empty = root.resolve("empty.qea");
        call("generate", model.toString(), base.toString(), empty.toString(), "--json").ok();
        assertEquals(0, call("check", empty.toString(), "--json").ok().at("/modelCounts/elements").asInt());
        var second = root.resolve("second.qea");
        for (var output : List.of(first, second)) call("generate", MODEL, base.toString(), output.toString(), "--json").ok();
        var a = call("query", first.toString(), "--json").ok().path("model");
        var b = call("query", second.toString(), "--json").ok().path("model");
        assertEquals(a.path("elements"), b.path("elements"));
        assertEquals(a.path("diagrams"), b.path("diagrams"));
        assertTrue(a.toString().contains("图书 Book"));
    }

    @Test void javaOverloadsRespectLocalTypesAndGenericBounds() throws Exception {
        Files.writeString(root.resolve("Service.java"), """
                package example;
                interface Store {}
                class Service<T extends Store> {
                    void use(int n) {}
                    void use(String s) {}
                    void run() { String value = "x"; use(value); }
                }
                """);
        var result = call("analyze", root.toString(), "--language", "java", "--json").ok();
        assertEquals("example.Service#use(String)", result.at("/calls/0/callee").asText());
        assertTrue(result.at("/model/relationships").findValuesAsText("type").contains("dependency"));
    }

    @Test void pythonResolvesReexportsAndDoesNotGuessFreeFunctions() throws Exception {
        if (System.getenv("EA_GENERATOR_PYTHON") == null) assumeTrue(SourceParsers.available("python"));
        Files.writeString(root.resolve("store.py"), "class Store:\n    def save(self): pass\n");
        Files.writeString(root.resolve("api.py"), "from store import Store as Base\n");
        Files.writeString(root.resolve("service.py"), """
                from api import Base as Parent
                class Service(Parent):
                    def save(self): pass
                    def run(self):
                        store = Parent()
                        store.save()
                        save()
                """);
        var result = call("analyze", root.toString(), "--language", "python", "--json").ok();
        assertEquals(3, result.path("parsedFiles").asInt());
        assertEquals(1, result.path("calls").size());
        assertEquals("store.Store#save()", result.at("/calls/0/callee").asText());
        assertTrue(result.at("/model/relationships").findValuesAsText("type").contains("generalization"));
        assertTrue(result.path("diagnostics").findValuesAsText("code").contains("UNRESOLVED_CALL"));
    }

    @Test void typescriptHandlesDecoratorsDefaultExportsAndOverloads() throws Exception {
        if (System.getenv("EA_GENERATOR_BABEL") == null) assumeTrue(SourceParsers.available("typescript"));
        Files.writeString(root.resolve("base.ts"), "export default abstract class Base<T> {}");
        Files.writeString(root.resolve("api.ts"), "export {default as Parent} from './base';");
        Files.writeString(root.resolve("service.ts"), """
                import {Parent as Alias} from './api';
                @decorator()
                class Service extends Alias<string> {
                    use(value: string): void;
                    use(value?: string): void {}
                    run() { const service: Service = this; service.use("x"); }
                }
                """);
        var result = call("analyze", root.toString(), "--language", "typescript", "--json").ok();
        assertEquals(3, result.path("parsedFiles").asInt());
        assertTrue(result.at("/model/relationships").findValuesAsText("type").contains("generalization"));
        assertEquals("service.Service#use(string)", result.at("/calls/0/callee").asText());
        assertTrue(result.path("diagnostics").findValuesAsText("code").contains("OVERLOAD_DECLARATION"));
    }
}
