package io.eagenerator;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import static io.eagenerator.UmlModel.*;
import static io.eagenerator.RenderScene.Point;

/** Keep database-only display hints separate from the portable UML graph. */
final class RenderInput {
    final UmlModel model;
    final Map<String,SharedModel.Definition> definitions=new HashMap<>();
    final Map<String,SharedModel.PackageDef> folders=new HashMap<>();
    final Map<String,JsonNode> details=new HashMap<>();
    final Map<String,List<JsonNode>> links=new HashMap<>();
    final boolean project;

    RenderInput(Path file) throws IOException {
        project=!file.toString().toLowerCase(Locale.ROOT).endsWith(".json");
        if (!Files.isRegularFile(file)) throw new IOException("Expected regular input file.");
        if (!project) {
            if(Files.size(file)>32L*1024*1024) throw new IOException("JSON exceeds 32 MiB");
            model=ModelInput.read(file).model();
        } else {
            byte[] original=digest(file);
            var snapshot=ProjectSnapshot.read(file);
            if(!Arrays.equals(original,digest(file))) throw new IOException("Project changed during snapshot.");
            model=SharedRepository.read(snapshot).expand();
            for (String table:List.of("t_object","t_attribute","t_operation","t_connector"))
                for(var row:snapshot.rows(table)) details.put(row.path("ea_guid").asText(),row);
            var ids=new HashMap<Long,String>();
            for(var row:snapshot.rows("t_diagram")) ids.put(row.path("diagram_id").asLong(),row.path("ea_guid").asText());
            for(var row:snapshot.rows("t_diagramlinks"))
                links.computeIfAbsent(ids.get(row.path("diagramid").asLong()),k->new ArrayList<>()).add(row);
        }
        if(model.shared()!=null) {
            for(var d:model.shared().elements()) definitions.put(d.id(),d);
            for(var p:model.shared().packages()) folders.put(p.id(),p);
        }
    }
    private static byte[] digest(Path path) throws IOException {
        try(var in=new DigestInputStream(Files.newInputStream(path),MessageDigest.getInstance("SHA-256"))) {
            in.transferTo(java.io.OutputStream.nullOutputStream());
            return in.getMessageDigest().digest();
        } catch(NoSuchAlgorithmException ex) { throw new AssertionError(ex); }
    }
    String detail(String id,String key) {
        return details.containsKey(id)?details.get(id).path(key).asText(""):"";
    }
    boolean flag(String id,String key) {
        return details.containsKey(id)&&RepositoryModel.truth(details.get(id).path(key));
    }
    SharedModel.View view(int i) { return model.shared()==null?null:model.shared().diagrams().get(i); }
    String id(int i) { return view(i)==null?"diagram-"+(i+1):view(i).id(); }
    String edge(int i,int j) { return view(i)==null?id(i)+"-edge-"+(j+1):view(i).relationships().get(j); }
    String folder(int i) {
        if(view(i)==null) return model.diagrams().get(i).packageName();
        var names=new ArrayDeque<String>();
        var f=folders.get(view(i).packageId());
        while(f!=null&&names.size()<=folders.size()) {
            names.addFirst(f.name());
            f=folders.get(f.parent());
        }
        return String.join(" / ",names);
    }
    void warnings(int i,RenderScene s) {
        Point origin=new Point(0,0);
        for(var row:links.getOrDefault(id(i),List.of())) {
            String ref=row.path("connectorid").asText();
            if(RepositoryModel.truth(row.path("hidden")))
                s.warn("hiddenElements",origin,"Hidden diagram link","Unhide in the source if required",ref);
            else if(!row.path("path").asText("").isBlank()||!row.path("geometry").asText("").isBlank())
                s.warn("unsupportedElements",origin,"EA connector geometry rerouted","Check generated bends",ref);
        }
        if(view(i)!=null) for(var p:view(i).placements()) if(p.style()!=null&&!p.style().isBlank())
            s.warn("unsupportedElements",origin,"EA-specific style replaced by theme","Review occurrence",p.element());
    }
}
