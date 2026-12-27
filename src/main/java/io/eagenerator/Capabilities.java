package io.eagenerator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static io.eagenerator.CliFailure.Code.IO_ERROR;
import static io.eagenerator.ModelInput.JSON;

/** Static support describes the implemented subset. Availability is checked on the active backend. */
final class Capabilities {
    static JsonNode contract() {
        try (var input = Main.class.getResourceAsStream(ModelInput.SCHEMA)) {
            if (input == null) throw new IOException("Missing packaged model schema.");
            var contract = JSON.readTree(input).path("x-ea-contract");
            if (contract.path("version").asInt() != 1) throw new IOException("Missing or incompatible capability contract.");
            return contract;
        } catch (IOException ex) {
            throw new CliFailure(IO_ERROR, ex.getMessage());
        }
    }

    static List<String> languages() {
        var languages = new ArrayList<String>();
        contract().path("languages").properties().forEach(entry -> languages.add(entry.getKey()));
        return List.copyOf(languages);
    }

    static String runtime() {
        return SourceAnalyzer.nativeRuntime() ? "native-image" : "jvm";
    }

    static Map<String, Object> support(JsonNode contract) {
        String level = contract.path("runtime").path(runtime()).asText();
        var formats = contract.path("formats").deepCopy();
        var features = contract.path("features").deepCopy();
        var clients = contract.path("clientEvidence").deepCopy();
        if (SourceAnalyzer.nativeRuntime()) {
            formats.forEach(Capabilities::experimental);
            experimental(features);
            clients.forEach(row -> row.properties().forEach(entry -> {
                if (entry.getValue().asText().equals("Client-Verified")) {
                    ((ObjectNode) row).put(entry.getKey(), "Database-Tested");
                }
            }));
        }
        return Map.of("runtime", level, "formats", formats, "features", features,
                "clientEvidence", clients, "evidenceScope", "See docs/compatibility.md.");
    }

    private static void experimental(JsonNode row) {
        row.properties().forEach(entry -> {
            if (entry.getValue().asText().equals("Stable")) {
                ((ObjectNode) row).put(entry.getKey(), "Experimental");
            }
        });
    }
}
