package io.eagenerator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.nio.file.Files;
import java.nio.file.Path;

import static io.eagenerator.CliTest.call;
import static io.eagenerator.ModelInput.JSON;
import static io.eagenerator.RepositoryTest.*;
import static org.junit.jupiter.api.Assertions.*;

final class SharedModelTest {
    private static final Path EXAMPLE = Path.of("examples/shared-library.json");
    @TempDir Path temp;

    @ParameterizedTest
    @ValueSource(strings = {"eap", "qea", "qeax"})
    void generatesOneNativeIdentityAndIndependentOccurrences(String format) throws Exception {
        var base = template(format);
        var project = generate(EXAMPLE, base, "first." + format);
        var second = generate(EXAMPLE, base, "second." + format);
        var model = SharedRepository.read(ProjectSnapshot.read(project));
        var regenerated = SharedRepository.read(ProjectSnapshot.read(second));
        var source = ModelInput.read(EXAMPLE).model().shared().stable();
        String book = source.elements().get(0).id();
        assertEquals(4, model.elements().size());
        assertEquals(2, model.diagrams().size());
        assertEquals(2, model.packages().size());
        var positions = model.diagrams().stream().flatMap(d -> d.placements().stream()).filter(p -> p.element().equals(book)).toList();
        assertEquals(2, positions.size());
        assertEquals(60, positions.get(0).layout().x());
        assertEquals(420, positions.get(1).layout().x());
        assertEquals(model.elements(), regenerated.elements());
        assertEquals(model.diagrams(), regenerated.diagrams());
        assertEquals("composition", model.relationships().get(0).type());
        var queried = call("query", project.toString(), "--json").ok();
        assertEquals(4, queried.at("/model/elements").size());
        var inspected = call("inspect", project.toString(), "--json").ok();
        assertEquals(4, inspected.at("/modelSummary/uniquePlacedElements").asInt());
        assertEquals(1, inspected.at("/modelSummary/sharedPlacedElements").asInt());
        assertEquals(2, call("export", project.toString(), "--ir", "--json").ok().path("irVersion").asInt());
        assertTrue(call("check", project.toString(), "--json").ok().path("valid").asBoolean());
        assertTrue(call("diff", project.toString(), EXAMPLE.toString(), "--json").ok().path("equal").asBoolean());
    }

    @ParameterizedTest
    @ValueSource(strings = {"qea", "qeax"})
    void editsSharedModelAndRollsBackExactRows(String format) throws Exception {
        var project = generate(EXAMPLE, template(format), "model." + format);
        try (var db = sqlite(project); var s = db.createStatement()) {
            s.execute("ALTER TABLE t_object ADD COLUMN FutureColumn BLOB");
            s.execute("UPDATE t_object SET FutureColumn=X'ABCD' WHERE Object_Type='Class'");
            s.execute("UPDATE sqlite_sequence SET seq=500 WHERE name='t_object'");
            s.execute("UPDATE t_diagramlinks SET Style=Style || 'CustomRenderer=preserve;'");
        }
        var before = ProjectSnapshot.read(project);
        var exported = (ObjectNode) JSON.valueToTree(SharedRepository.read(before));
        var book = (ObjectNode) exported.at("/elements/0");
        String bookId = book.path("id").asText();
        book.put("name", "新的图书");
        ((ObjectNode) book.at("/attributes/0")).put("name", "identifier");
        ((ObjectNode) book.at("/operations/0/parameters/0")).put("type", "int");
        String packageId = exported.at("/packages/1/id").asText();
        book.put("packageId", packageId);
        exported.withArray("packages").addObject().put("id", "new-package").put("name", "New package");
        exported.withArray("elements").addObject().put("id", "new-class").put("packageId", "new-package").put("kind", "class").put("name", "Review");
        exported.withArray("relationships").addObject().put("id", "new-link").put("type", "dependency").put("from", bookId).put("to", "new-class");
        var view = exported.withArray("diagrams").addObject().put("id", "new-view").put("name", "New view").put("kind", "class").put("packageId", "new-package");
        view.putArray("relationships").add("new-link");
        view.putArray("placements").addObject().put("element", bookId);
        view.withArray("placements").addObject().put("element", "new-class");
        ((ObjectNode) exported.at("/diagrams/0/placements/0/layout")).put("x", 900).put("width", 300);
        var desired = write("desired.json", exported);
        var diff = call("diff", project.toString(), desired.toString(), "--json").ok();
        var patch = write("patch.json", diff);
        var bytes = Files.readAllBytes(project);
        assertTrue(call("update", project.toString(), patch.toString(), "--dry-run", "--json").ok().path("dryRun").asBoolean());
        assertArrayEquals(bytes, Files.readAllBytes(project));
        var backup = temp.resolve("backup." + format);
        var receipt = call("update", project.toString(), patch.toString(), "--backup", backup.toString(), "--json").ok();
        assertEquals(before, ProjectSnapshot.read(backup));
        var changed = ProjectSnapshot.read(project);
        var model = SharedRepository.read(changed);
        assertEquals(5, model.elements().size());
        assertEquals(3, model.diagrams().size());
        assertTrue(changed.rows("t_object").stream().filter(r -> "Review".equals(r.path("name").asText()))
                .allMatch(r -> r.path("object_id").asInt() > 500));
        assertTrue(changed.rows("t_diagramlinks").stream().filter(r -> r.path("diagramid").asInt() <= 2)
                .allMatch(r -> r.path("style").asText().contains("CustomRenderer=preserve;")));
        assertEquals("新的图书", model.elements().stream().filter(e -> e.id().equals(bookId)).findFirst().orElseThrow().name());
        assertEquals(900, model.diagrams().get(0).placements().get(0).layout().x());
        assertEquals(before.rows("test_reference"), changed.rows("test_reference"));
        assertEquals("q80=", changed.rows("t_object").stream().filter(r -> bookId.equals(r.path("ea_guid").asText())).findFirst()
                .orElseThrow().at("/futurecolumn/$base64").asText());
        call("update", project.toString(), patch.toString(), "--dry-run", "--json").error(7, "CONFLICT");
        call("rollback", project.toString(), write("receipt.json", receipt).toString(), "--backup",
                temp.resolve("post." + format).toString(), "--json").ok();
        assertEquals(before, ProjectSnapshot.read(project));
    }

    @Test
    void sharesStructuralXmiAndRejectsBadReferences() throws Exception {
        var model = ModelInput.read(EXAMPLE).model();
        var path = temp.resolve("shared.xmi");
        UmlXmi.write(model, path);
        assertEquals(model.shared(), UmlXmi.read(path).shared());
        var bad = (ObjectNode) JSON.readTree(EXAMPLE.toFile());
        ((ObjectNode) bad.at("/diagrams/1/placements/0")).put("element", "unknown");
        assertThrows(CliFailure.class, () -> ModelInput.parse(bad));
        ObjectNode duplicate = (ObjectNode) JSON.readTree(EXAMPLE.toFile());
        ((ObjectNode) duplicate.at("/elements/1")).put("id", "BOOK");
        assertThrows(CliFailure.class, () -> ModelInput.parse(duplicate));
    }

    @Test
    void mapsNativeContainmentAndObjectFlow() throws Exception {
        var project = generate(Path.of("examples/nested-behavior.json"), template("qea"), "nested.qea");
        var snapshot = ProjectSnapshot.read(project);
        assertEquals(6, snapshot.rows("t_object").stream().filter(row -> row.path("parentid").asInt() != 0).count());
        assertTrue(snapshot.rows("t_connector").stream().anyMatch(row -> "ObjectFlow".equals(row.path("connector_type").asText())));
        assertTrue(snapshot.rows("t_connector").stream().anyMatch(row -> "Generalization".equals(row.path("connector_type").asText())));
        assertTrue(call("check", project.toString(), "--json").ok().path("valid").asBoolean());
    }

    @ParameterizedTest
    @ValueSource(strings = {"qea", "eap"})
    void storesSharedConnectorsAndPerDiagramVisibility(String format) throws Exception {
        var example = Path.of("examples/class-extensions.json");
        var project = generate(example, template(format), "relationships." + format);
        var snapshot = ProjectSnapshot.read(project);
        var model = SharedRepository.read(snapshot);
        assertEquals(5, snapshot.rows("t_connector").size());
        assertEquals(7, snapshot.rows("t_diagramlinks").size());
        assertEquals(1, snapshot.rows("t_diagramlinks").stream().filter(row -> RepositoryModel.truth(row.path("hidden"))).count());
        assertEquals(5, model.diagrams().get(0).relationships().size());
        assertEquals(1, model.diagrams().get(1).relationships().size());
        assertTrue(model.diagrams().get(0).relationships().contains(model.diagrams().get(1).relationships().get(0)));
        assertTrue(model.relationships().stream().map(SharedModel.Edge::type).toList()
                .containsAll(java.util.List.of("generalization", "aggregation", "composition", "dependency", "realization")));
        assertTrue(call("diff", project.toString(), example.toString(), "--json").ok().path("equal").asBoolean());
    }

    @Test
    void rejectsExternalDeletionReferencesAndRequiresExplicitConsent() throws Exception {
        var project = generate(EXAMPLE, template("qea"), "delete.qea");
        var original = ProjectSnapshot.read(project);
        var desired = (ObjectNode) JSON.valueToTree(SharedRepository.read(original));
        String removed = desired.at("/elements/1/id").asText();
        desired.withArray("elements").remove(1);
        desired.withArray("relationships").remove(0);
        ((ObjectNode) desired.at("/diagrams/0")).withArray("relationships").removeAll();
        ((ObjectNode) desired.at("/diagrams/0")).withArray("placements").remove(1);
        var patch = JSON.<ObjectNode>valueToTree(new StructuralUpdate.Patch(2, original.revision(),
                SharedModel.parse(desired), false));
        var file = write("delete.json", patch);
        call("update", project.toString(), file.toString(), "--dry-run", "--json").ok();
        call("update", project.toString(), file.toString(), "--backup", temp.resolve("refused.qea").toString(), "--json").error(7, "CONFLICT");
        assertEquals(original, ProjectSnapshot.read(project));
        try (var db = sqlite(project); var statement = db.prepareStatement("INSERT INTO test_reference VALUES (?)")) {
            statement.setString(1, removed);
            statement.executeUpdate();
        }
        var withReference = ProjectSnapshot.read(project);
        patch.put("baseRevision", withReference.revision()).put("allowDelete", true);
        call("update", project.toString(), write("blocked.json", patch).toString(), "--dry-run", "--json").error(7, "CONFLICT");
        assertEquals(withReference, ProjectSnapshot.read(project));
        try (var db = sqlite(project); var statement = db.prepareStatement("DELETE FROM test_reference WHERE Name=?")) {
            statement.setString(1, removed);
            statement.executeUpdate();
        }
        patch.put("baseRevision", original.revision());
        var receipt = call("update", project.toString(), write("approved.json", patch).toString(), "--backup",
                temp.resolve("before-delete.qea").toString(), "--json").ok();
        assertEquals(3, SharedRepository.read(ProjectSnapshot.read(project)).elements().size());
        call("rollback", project.toString(), write("undo-delete.json", receipt).toString(), "--backup",
                temp.resolve("after-delete.qea").toString(), "--json").ok();
        assertEquals(original, ProjectSnapshot.read(project));
    }

    private Path template(String format) throws Exception {
        var sqlite = temp.resolve("template.qea");
        seedSqlite(sqlite);
        if (!"eap".equals(format)) return sqlite;
        var jet = temp.resolve("template.eapx");
        seedJet(sqlite, jet);
        return jet;
    }
    private Path generate(Path model, Path base, String output) throws Exception {
        var project = temp.resolve(output);
        call("generate", model.toString(), base.toString(), project.toString(), "--json").ok();
        return project;
    }
    private Path write(String name, JsonNode contents) throws Exception {
        var path = temp.resolve(name);
        JSON.writeValue(path.toFile(), contents);
        return path;
    }
}
