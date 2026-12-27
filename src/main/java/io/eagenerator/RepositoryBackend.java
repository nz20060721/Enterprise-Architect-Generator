package io.eagenerator;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static io.eagenerator.CliFailure.Code.*;

interface RepositoryBackend {
    List<String> MODEL_TABLES = List.of(
            "t_package", "t_object", "t_connector", "t_diagram", "t_diagramobjects", "t_diagramlinks");

    List<String> CLASS_MEMBER_TABLES = List.of("t_attribute", "t_operation", "t_operationparams");
    List<String> DIAGRAM_COLUMNS = List.of("diagram_id", "package_id", "name", "diagram_type");

    enum Format {
        EAP("jet4", ".eap"), QEA("sqlite", ".qea"), QEAX("sqlite", ".qeax");

        final String backend;
        final String extension;

        Format(String backend, String extension) {
            this.backend = backend;
            this.extension = extension;
        }

        String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        RepositoryBackend open() {
            return this == EAP ? new EapGenerator() : new SqliteRepository();
        }

        static Format forPath(Path path, boolean inspecting) {
            String name = path.getFileName() == null ? "" : path.getFileName().toString().toLowerCase(Locale.ROOT);
            if (inspecting && name.endsWith(".eapx")) return EAP;
            for (Format format : values()) {
                if (name.endsWith(format.extension)) return format;
            }
            throw new CliFailure(USAGE, "Expected " + (inspecting ? ".eap, .eapx, .qea, or .qeax." : ".eap, .qea, or .qeax."));
        }

        static Format named(String value) {
            for (Format format : values()) {
                if (format.id().equals(value)) return format;
            }
            throw new CliFailure(USAGE, "Unknown format: " + value + ". Expected eap, qea, or qeax.");
        }
    }

    record DiagramSummary(long id, long packageId, String name, String eaType) {}

    record Inspection(String storageFormat, int tableCount, Map<String, Long> tables,
                      List<DiagramSummary> diagrams, Map<String, Long> modelSummary) {}

    Inspection inspect(Path file) throws IOException;

    ProjectSnapshot snapshot(Path file) throws IOException;

    void write(UmlModel model, Path template, Path temporary, LayoutReference reference) throws IOException;

    default Path generate(UmlModel model, Path template, Path output, Path layoutSource) throws IOException {
        Path destination = output.toAbsolutePath().normalize();
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
            throw new CliFailure(OUTPUT_EXISTS, "The output already exists: " + destination);
        }
        if (!Files.isDirectory(destination.getParent())) {
            throw new IOException("The output directory does not exist: " + destination.getParent());
        }
        if (!Files.isRegularFile(template)) {
            throw new CliFailure(INVALID_TEMPLATE, "The template must be an existing file: " + template);
        }
        TemplateCheck.before(this, model, template);
        LayoutReference reference = layoutSource == null ? LayoutReference.EMPTY
                : LayoutReference.read(ProjectSnapshot.read(layoutSource));
        Path temporary;
        try {
            temporary = Files.createTempFile(destination.getParent(), ".ea-generator-", ".tmp");
        } catch (IOException ex) {
            throw new CliFailure(IO_ERROR, "Cannot create output in " + destination.getParent() + ": " + ex.getMessage());
        }
        try {
            write(model, template, temporary, reference);
            ModelCheck.generated(snapshot(temporary), model);
            publish(temporary, destination);
            return destination;
        } catch (FileAlreadyExistsException e) {
            throw new CliFailure(OUTPUT_EXISTS, "The output already exists: " + destination);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static void publish(Path temporary, Path destination) throws IOException {
        try {
            // A hard link publishes the complete file in one operation and fails if the name already exists.
            Files.createLink(destination, temporary);
        } catch (FileAlreadyExistsException e) {
            throw e;
        } catch (UnsupportedOperationException | IOException e) {
            if (!System.getProperty("os.name", "").startsWith("Windows")) {
                throw new IOException("Unable to publish the output without replacing an existing file.", e);
            }
            // Windows can also move a same-directory file without replacing the destination.
            Files.move(temporary, destination);
        }
    }
}
