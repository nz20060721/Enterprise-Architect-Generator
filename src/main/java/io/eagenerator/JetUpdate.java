package io.eagenerator;

import com.fasterxml.jackson.databind.JsonNode;
import com.healthmarketscience.jackcess.Row;
import com.healthmarketscience.jackcess.Table;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.util.*;

import static io.eagenerator.CliFailure.Code.*;
import static io.eagenerator.StructuralUpdate.*;

/** Jackcess has no transactions. Stage a complete copy and publish it only after a full read-back. */
final class JetUpdate {
    static Result run(Path file, JsonNode input, Path backup, boolean dryRun, boolean undo) throws IOException {
        Path project = file.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(project) || !Files.isRegularFile(project)) throw conflict("Use a real Jet project file.");
        if (!dryRun && backup == null) throw new CliFailure(USAGE, "A structural update requires --backup FILE.");
        if (backup != null) backup = backup.toAbsolutePath().normalize();
        if (backup != null && Files.exists(backup, LinkOption.NOFOLLOW_LINKS)) throw new CliFailure(OUTPUT_EXISTS, "Backup already exists.");
        String name = project.getFileName().toString();
        if (Files.exists(project.resolveSibling(name.substring(0, name.lastIndexOf('.')) + ".ldb"))) {
            throw conflict("Close the Jet project before updating it.");
        }
        Path lockFile = project.resolveSibling("." + name + ".ea-update.lock");
        try (var guard = FileChannel.open(lockFile, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                StandardOpenOption.DELETE_ON_CLOSE)) {
            return stage(project, input, backup, dryRun, undo);
        } catch (FileAlreadyExistsException ex) {
            throw conflict("Jet project is being updated or backup exists.");
        }
    }

    private static Result stage(Path project, JsonNode input, Path backup, boolean dryRun, boolean undo) throws IOException {
        Path copy = Files.createTempFile(project.getParent(), ".ea-update-", ".eap");
        try {
            ProjectSnapshot before;
            ProjectSnapshot after;
            List<Change> observed;
            try (var channel = FileChannel.open(project, StandardOpenOption.READ, StandardOpenOption.WRITE);
                 var lock = channel.tryLock()) {
                if (lock == null) throw conflict("Jet project is locked.");
                try (var out = Files.newOutputStream(copy)) {
                    java.nio.channels.Channels.newInputStream(channel).transferTo(out);
                }
                before = ProjectSnapshot.read(copy);
                var changes = plan(before, input, undo, dryRun, Map.of());
                apply(copy, changes);
                after = ProjectSnapshot.read(copy);
                observed = verify(before, after, changes, undo);
                SharedRepository.read(after);
                if (undo && !after.revision().equals(input.path("restoredRevision").asText())) {
                    throw conflict("Rollback did not recover the recorded revision.");
                }
                if (dryRun) return new Result(before.revision(), null, true, observed, null, null);
                channel.position(0);
                try (var out = Files.newOutputStream(backup, StandardOpenOption.CREATE_NEW)) {
                    java.nio.channels.Channels.newInputStream(channel).transferTo(out);
                }
            }
            if (!new EapGenerator().snapshot(backup).revision().equals(before.revision()) || Files.mismatch(project, backup) != -1) {
                throw conflict("Jet project changed during staging.");
            }
            Files.move(copy, project, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return new Result(before.revision(), after.revision(), false, observed, backup,
                    new Undo(2, after.revision(), before.revision(), observed.stream().map(Change::inverse).toList()));
        } catch (OverlappingFileLockException ex) {
            throw conflict("Jet project is locked.");
        } catch (IllegalArgumentException ex) {
            throw conflict("Jet rejected a row: " + ex.getMessage());
        } finally {
            Files.deleteIfExists(copy);
        }
    }

    private static void apply(Path copy, List<Change> changes) throws IOException {
        try (var channel = FileChannel.open(copy, StandardOpenOption.READ, StandardOpenOption.WRITE);
             var db = EapGenerator.open(EapGenerator.database(copy).setChannel(channel), INVALID_PROJECT)) {
            for (String table : ORDER) {
                var selected = changes.stream().filter(c -> c.table().equals(table) && nullValue(c.after()) != null).toList();
                if (!selected.isEmpty()) mutate(db.getTable(table), table, selected);
            }
            for (int i = ORDER.size() - 1; i >= 0; i--) {
                String table = ORDER.get(i);
                var selected = changes.stream().filter(c -> c.table().equals(table) && nullValue(c.after()) == null).toList();
                if (!selected.isEmpty()) mutate(db.getTable(table), table, selected);
            }
        }
    }

    private static void mutate(Table table, String name, List<Change> changes) throws IOException {
        if (table == null) throw conflict("Missing Jet table " + name);
        table.setAllowAutoNumberInsert(true);
        var rows = new HashMap<Key, Row>();
        for (Row row : table) {
            var data = ModelInput.JSON.createObjectNode();
            row.forEach((column, value) -> data.set(ProjectSnapshot.lower(column), ProjectSnapshot.scalar(value)));
            rows.put(key(name, data), row);
        }
        for (Change change : changes) {
            Row current = rows.get(change.key());
            JsonNode before = nullValue(change.before()), after = nullValue(change.after());
            if (after == null) {
                table.deleteRow(current);
                continue;
            }
            var fields = new LinkedHashMap<String, Object>();
            for (var column : table.getColumns()) {
                String field = ProjectSnapshot.lower(column.getName());
                if (!after.has(field) || before != null && same(before.get(field), after.get(field))) continue;
                fields.put(column.getName(), value(after.get(field)));
            }
            if (before == null) table.addRowFromMap(fields);
            else {
                current.putAll(fields);
                table.updateRow(current);
            }
        }
    }
}
