package io.eagenerator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthmarketscience.jackcess.DatabaseBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static io.eagenerator.CliTest.call;
import static io.eagenerator.DiagramLayout.Bounds;
import static io.eagenerator.ModelInput.JSON;
import static io.eagenerator.RepositoryTest.*;
import static org.junit.jupiter.api.Assertions.*;

final class LayoutTest {
    private static final Path EXAMPLE = Path.of("examples/layout-comparison.json");
    @TempDir Path temp;

    @Test
    void laysOutEachDiagramKindAndReducesCrossingsDeterministically() throws Exception {
        Path base = template("qea");
        Path first = generate(EXAMPLE, base, "first.qea", null);
        Path second = generate(EXAMPLE, base, "second.qea", null);
        var snapshot = ProjectSnapshot.read(first);
        var boxes = placements(snapshot);
        assertEquals(boxes, placements(ProjectSnapshot.read(second)));
        assertEquals(List.of("Customer", "Operator", "Warehouse clerk"), List.of("Customer", "Operator", "Warehouse clerk")
                .stream().sorted(java.util.Comparator.comparingInt(name -> boxes.get("Order tasks/" + name).y())).toList());
        for (String name : List.of("Order tasks", "Order records", "Order services")) assertNoCollisions(boxes, name);
        assertTrue(boxes.get("Order tasks/Submit order").y() < boxes.get("Order tasks/Review exception").y());
        assertTrue(boxes.get("Order tasks/Review exception").y() < boxes.get("Order tasks/Dispatch order").y());
        assertTrue(boxes.get("Order records/Order").y() < boxes.get("Order records/OrderItem").y());
        assertTrue(boxes.get("Order records/OrderItem").y() < boxes.get("Order records/Product").y());
        assertTrue(boxes.get("Order services/Order portal").x() < boxes.get("Order services/Order service").x());
        assertTrue(boxes.get("Order services/Order service").x() < boxes.get("Order services/Stock service").x());
        assertTrue(boxes.get("Order services/Stock service").x() < boxes.get("Order services/Stock API").x());
        long useCasesId = snapshot.rows("t_diagram").stream().filter(row -> row.path("name").asText().equals("Order tasks"))
                .findFirst().orElseThrow().path("diagram_id").asLong();
        assertEquals(3, snapshot.rows("t_diagramlinks").stream().filter(row -> row.path("diagramid").asLong() == useCasesId
                && row.path("style").asText().startsWith("Mode=1;")).count());
    }

    @Test
    void behaviorDiagramsRespectPinnedCoordinatesAndReuseSavedRectangles() throws Exception {
        Path base = template("qea");
        var model = (ObjectNode) JSON.readTree(Path.of("examples/order-fulfilment.json").toFile());
        var names = new java.util.ArrayList<String>();
        for (JsonNode entry : model.withArray("diagrams")) {
            ObjectNode element = (ObjectNode) entry.path("elements").get(0);
            names.add(entry.path("diagram").asText() + "/" + element.path("name").asText());
            element.putObject("layout").put("x", 1000).put("y", 50).put("width", 155).put("height", 280);
        }
        Path pinned = generate(write("behavior-pinned.json", model), base, "behavior-pinned.qea", null);
        var rectangles = placements(ProjectSnapshot.read(pinned));
        for (String name : names) assertEquals(new Bounds(1000, 50, 155, 280), rectangles.get(name));
        for (JsonNode entry : model.withArray("diagrams")) ((ObjectNode) entry.path("elements").get(0)).remove("layout");
        Path reused = generate(write("behavior-reuse.json", model), base, "behavior-reuse.qea", pinned);
        assertEquals(rectangles, placements(ProjectSnapshot.read(reused)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"eap", "qea", "qeax"})
    void preservesEditedLayoutAndHonorsIndependentExplicitFields(String extension) throws Exception {
        Path base = template(extension);
        Path previous = generate(EXAMPLE, base, "previous." + extension, null);
        moveOrder(previous, extension);
        byte[] prior = Files.readAllBytes(previous);
        JsonNode project = JSON.readTree(EXAMPLE.toFile());
        ((ObjectNode) project.at("/diagrams/1/elements/4")).put("name", "Purchase order");
        ((ObjectNode) project.at("/diagrams/1/elements/4")).putObject("layout").put("width", 265);
        ((ObjectNode) project.at("/diagrams/1/elements/3")).putObject("layout").put("x", 1200).put("y", 150);
        ((ObjectNode) project.at("/diagrams/1")).withArray("elements").addObject().put("id", "invoice")
                .put("kind", "class").put("name", "Invoice");
        ((ObjectNode) project.at("/diagrams/1")).withArray("relationships").addObject().put("type", "association")
                .put("from", "order").put("to", "invoice");
        Path model = write("next.json", project);
        Path regenerated = generate(model, base, "regenerated." + extension, previous);
        var old = placements(ProjectSnapshot.read(previous));
        var next = placements(ProjectSnapshot.read(regenerated));
        assertArrayEquals(prior, Files.readAllBytes(previous));
        assertEquals(new Bounds(68, 30, 265, 184), next.get("Order records/Purchase order"));
        assertEquals(new Bounds(1200, 150, old.get("Order records/Product").width(), old.get("Order records/Product").height()),
                next.get("Order records/Product"));
        assertEquals(old.get("Order records/OrderItem"), next.get("Order records/OrderItem"));
        assertEquals(old.get("Order services/Stock API"), next.get("Order services/Stock API"));
        assertNoCollisions(next, "Order records");
        assertTrue(call("diff", regenerated.toString(), model.toString(), "--json").ok().path("equal").asBoolean());
        call("generate", model.toString(), "--template", base.toString(), "--output", previous.toString(),
                "--layout-from", previous.toString(), "--json").error(5, "OUTPUT_EXISTS");
        assertArrayEquals(prior, Files.readAllBytes(previous));

        Path exported = write("exported.json", call("export", previous.toString(), "--ir", "--json").ok());
        Path fromGuids = generate(exported, base, "from-guids." + extension, previous);
        assertEquals(old, placements(ProjectSnapshot.read(fromGuids)));
    }

    @Test
    void layersComponentsThroughTheInterfacesTheyProvide() throws Exception {
        var model = JSON.readTree("""
                {"irVersion":1,"kind":"component","model":"Services","packageName":"Services","diagram":"Services",
                 "elements":[{"id":"api","kind":"interface","name":"API"},
                   {"id":"provider","kind":"component","name":"Provider"},
                   {"id":"consumer","kind":"component","name":"Consumer"}],
                 "relationships":[{"type":"realization","from":"provider","to":"api"},
                   {"type":"dependency","from":"consumer","to":"api"}]}
                """);
        var boxes = placements(ProjectSnapshot.read(generate(write("service.json", model), template("qea"), "service.qea", null)));
        assertTrue(boxes.get("Services/Consumer").x() < boxes.get("Services/Provider").x());
        assertTrue(boxes.get("Services/Provider").x() < boxes.get("Services/API").x());
    }

    @Test
    void keepsFullyPinnedRectanglesAndRoutesAroundAnObstruction() throws Exception {
        var model = JSON.readTree("""
                {"irVersion":1,"kind":"class","model":"Routing","packageName":"Routing","diagram":"Routing",
                 "elements":[
                   {"id":"a","kind":"class","name":"Start","layout":{"x":-80,"y":400,"width":120,"height":80}},
                   {"id":"b","kind":"class","name":"Middle","layout":{"x":160,"y":385,"width":180,"height":110}},
                   {"id":"c","kind":"class","name":"End","layout":{"x":460,"y":400,"width":120,"height":80}},
                   {"id":"d","kind":"class","name":"Overlay","layout":{"x":170,"y":400,"width":150,"height":80}}
                 ],"relationships":[{"type":"association","from":"a","to":"c"}]}
                """);
        var snapshot = ProjectSnapshot.read(generate(write("pinned.json", model), template("qea"), "pinned.qea", null));
        assertEquals(Map.of("Routing/Start", new Bounds(-80, 400, 120, 80), "Routing/Middle", new Bounds(160, 385, 180, 110),
                "Routing/End", new Bounds(460, 400, 120, 80), "Routing/Overlay", new Bounds(170, 400, 150, 80)),
                placements(snapshot));
        assertTrue(snapshot.rows("t_diagramlinks").get(0).path("style").asText().startsWith("Mode=2;"));
    }

    @Test
    void respectsPinnedObstaclesWithLegacyInputAndPacksSizeOnlyNode() throws Exception {
        var legacy = JSON.readTree(CliTest.LEGACY.toFile());
        ((ObjectNode) legacy.at("/actors/0")).putObject("layout").put("x", 294).put("y", 70).put("width", 360).put("height", 500);
        ((ObjectNode) legacy.at("/useCases/0")).putObject("layout").put("height", 140);
        Path model = write("legacy.json", legacy);
        var canonical = call("validate", model.toString(), "--json").ok().path("model");
        assertEquals(360, canonical.at("/elements/0/layout/width").asInt());
        assertTrue(canonical.at("/elements/2/layout/x").isMissingNode());
        var boxes = placements(ProjectSnapshot.read(generate(model, template("qea"), "legacy.qea", null)));
        String diagram = canonical.path("diagram").asText();
        assertEquals(new Bounds(294, 70, 360, 500), boxes.get(diagram + "/" + legacy.at("/actors/0/name").asText()));
        assertEquals(140, boxes.get(diagram + "/" + legacy.at("/useCases/0/name").asText()).height());
        assertNoCollisions(boxes, diagram);
    }

    @ParameterizedTest
    @CsvSource(value = {
            "null|", "{}|", "{'x':70}|/y", "{'y':70}|/x", "{'width':0}|/width", "{'height':'80'}|/height",
            "{'width':1.25}|/width", "{'width':2147483648}|/width", "{'depth':80}|/depth",
            "{'x':2147483647,'y':0,'width':1}|/width"
    }, delimiter = '|', quoteCharacter = '\"')
    void rejectsInvalidLayoutWithItsJsonPointer(String input, String pointer) throws Exception {
        var model = JSON.readTree(EXAMPLE.toFile());
        ((ObjectNode) model.at("/diagrams/0/elements/0")).set("layout", JSON.readTree(input.replace('\'', '\"')));
        var error = call("validate", write("invalid.json", model).toString(), "--json").error(3, "INVALID_MODEL");
        assertEquals("/diagrams/0/elements/0/layout" + (pointer == null ? "" : pointer), error.path("path").asText());
    }

    private Path template(String extension) throws Exception {
        Path source = temp.resolve("blank.qea");
        seedSqlite(source);
        if (!"eap".equals(extension)) return source;
        Path jet = temp.resolve("blank.eapx");
        seedJet(source, jet);
        return jet;
    }

    private Path generate(Path model, Path template, String name, Path previous) throws Exception {
        Path output = temp.resolve(name);
        var args = new java.util.ArrayList<>(List.of("generate", model.toString(), "--template", template.toString(),
                "--output", output.toString(), "--json"));
        if (previous != null) args.addAll(List.of("--layout-from", previous.toString()));
        call(args.toArray(String[]::new)).ok();
        return output;
    }

    private Path write(String name, JsonNode model) throws Exception {
        Path file = temp.resolve(name);
        JSON.writeValue(file.toFile(), model);
        return file;
    }

    private static void moveOrder(Path project, String extension) throws Exception {
        if ("eap".equals(extension)) {
            try (var db = new DatabaseBuilder(project).open()) {
                var node = db.getTable("t_object").stream().filter(row -> "Order".equals(row.getString("Name")))
                        .findFirst().orElseThrow();
                var placements = db.getTable("t_diagramobjects");
                var rectangle = placements.stream().filter(row -> row.getInt("Object_ID").equals(node.getInt("Object_ID")))
                        .findFirst().orElseThrow();
                rectangle.put("RectLeft", 68);
                rectangle.put("RectRight", 348);
                rectangle.put("RectTop", -30);
                rectangle.put("RectBottom", -214);
                placements.updateRow(rectangle);
            }
        } else {
            try (var db = sqlite(project); var query = db.createStatement()) {
                assertEquals(1, query.executeUpdate("""
                        UPDATE t_diagramobjects SET RectLeft = 68, RectRight = 348, RectTop = -30, RectBottom = -214
                        WHERE Object_ID = (SELECT Object_ID FROM t_object WHERE Name = 'Order')
                        """));
            }
        }
    }

    private static Map<String, Bounds> placements(ProjectSnapshot snapshot) {
        Map<Long, String> objects = new HashMap<>();
        Map<Long, String> diagrams = new HashMap<>();
        var result = new HashMap<String, Bounds>();
        for (var row : snapshot.rows("t_object")) objects.put(row.path("object_id").asLong(), row.path("name").asText());
        for (var row : snapshot.rows("t_diagram")) diagrams.put(row.path("diagram_id").asLong(), row.path("name").asText());
        for (var row : snapshot.rows("t_diagramobjects")) {
            String key = diagrams.get(row.path("diagram_id").asLong()) + "/" + objects.get(row.path("object_id").asLong());
            int x = row.path("rectleft").asInt();
            int y = -row.path("recttop").asInt();
            result.put(key, new Bounds(x, y, row.path("rectright").asInt() - x, -row.path("rectbottom").asInt() - y));
        }
        return result;
    }

    private static void assertNoCollisions(Map<String, Bounds> boxes, String diagram) {
        var entries = boxes.entrySet().stream().filter(entry -> entry.getKey().startsWith(diagram + "/")).toList();
        for (int i = 0; i < entries.size(); i++) {
            for (int j = i + 1; j < entries.size(); j++) {
                var first = entries.get(i);
                var second = entries.get(j);
                assertFalse(first.getValue().padded(0).intersects(second.getValue().padded(0)),
                        first.getKey() + " overlaps " + second.getKey());
            }
        }
    }
}
