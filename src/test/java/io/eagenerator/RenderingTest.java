package io.eagenerator;

import java.nio.file.Path;
import java.nio.file.Files;
import java.util.*;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;
import static io.eagenerator.CliTest.call;
import static io.eagenerator.ModelInput.JSON;
import static io.eagenerator.RepositoryTest.*;
import static io.eagenerator.RenderScene.*;

class RenderingTest {
    @TempDir Path tmp;
    static final String SAMPLE="examples/dealership-service.json";

    @Test void hiddenLinksAndStrictMode() throws Exception {
        Path base=tmp.resolve("base.qea"), project=tmp.resolve("views.qea");
        seedSqlite(base);
        call("generate","examples/shared-library.json",base.toString(),project.toString(),"--json").ok();
        try(var connection=sqlite(project);var sql=connection.createStatement()) {
            sql.executeUpdate("UPDATE t_diagramlinks SET Hidden=1");
        }
        var report=call("render-check",project.toString(),"--json").ok();
        assertEquals(0,report.path("connectorCount").asInt());
        assertEquals(2,report.at("/layout/hiddenElements").asInt());
        call("render",project.toString(),"--strict","--output",tmp.resolve("strict.html").toString(),"--json").error(3,"INVALID_MODEL");
        assertFalse(Files.exists(tmp.resolve("strict.html")));
    }

    @Test void contracts() throws Exception {
        var caps=call("capabilities","--json").ok();
        assertEquals(caps.at("/contract/rendering"),caps.path("rendering"));
        for(var kind:UmlModel.DiagramKind.values()) {
            var entry=caps.at("/rendering/uml/"+kind.id);
            assertEquals(kind.elementKinds,Set.of(JSON.convertValue(entry.path("elements"),String[].class)));
            assertEquals(kind.relationshipTypes,Set.of(JSON.convertValue(entry.path("relationships"),String[].class)));
            for(String doc:List.of("README.md","README.zh-CN.md"))
                assertTrue(Files.readString(Path.of(doc)).contains("docs/rendered/"+kind.id+".svg"));
        }
        for(String fmt:List.of("svg","png","pdf","html"))
            assertTrue(Files.readString(Path.of("docs/compatibility.md")).contains("| "+fmt+" |"));
    }

    @ParameterizedTest @ValueSource(strings={"use-case","class","component","activity","state-machine","deployment","sequence"})
    void generatedVariants(String kind) throws Exception {
        var model=JSON.readTree(Path.of(SAMPLE).toFile());
        var d=java.util.stream.StreamSupport.stream(model.path("diagrams").spliterator(),false)
                .filter(v->v.path("kind").asText().equals(kind)).findFirst().orElseThrow();
        String simple=switch(kind) {
            case "use-case" -> "actor";
            case "sequence" -> "lifeline";
            case "activity" -> "action";
            case "state-machine" -> "state";
            case "deployment" -> "node";
            default -> kind;
        };
        for(String mode:List.of("minimal","regular","complex","unicode","boundary")) {
            var root=JSON.createObjectNode().put("irVersion",1).put("kind","project").put("model","UML");
            var array=root.putArray("diagrams");
            var view=(com.fasterxml.jackson.databind.node.ObjectNode)d.deepCopy();
            array.add(view);
            if(mode.equals("minimal")) {
                view.putArray("elements").addObject().put("kind",simple).put("name","One").put("id","one");
                if(kind.equals("use-case")) view.withArray("elements").addObject()
                        .put("kind","useCase").put("name","Search").put("id","two");
                view.putArray("relationships");
            }
            if(mode.equals("complex")) {
                for(int n=0;n<5;n++) ((com.fasterxml.jackson.databind.node.ArrayNode)view.path("elements"))
                        .addObject().put("kind",simple).put("name","Extra "+n).put("id","extra"+n);
            }
            if(mode.equals("unicode")||mode.equals("boundary")) {
                var first=(com.fasterxml.jackson.databind.node.ObjectNode)view.path("elements").get(0);
                first.put("name",mode.equals("unicode")?"订单 & 服务 Order":"Identifier".repeat(25));
                if(mode.equals("boundary")) first.putObject("layout").put("x",-80).put("y",-70).put("width",45).put("height",20);
            }
            var file=tmp.resolve(mode+".json");
            JSON.writeValue(file.toFile(),root);
            var output=tmp.resolve(mode+".svg");
            var report=call("render",file.toString(),"--output",output.toString(),"--json").ok();
            assertEquals(view.path("elements").size(),report.path("elementCount").asInt());
            assertTrue(Files.readString(output).contains("<svg"));
        }
    }

    @Test void geometryAndMetrics() {
        var box=new DiagramLayout.Bounds(10,20,80,60);
        assertEquals(new Point(90,50),RenderRouting.boundary(box,"useCase",new Point(300,50)));
        assertEquals(new Point(70,65),RenderRouting.boundary(box,"decision",new Point(90,80)));
        assertTrue(width("订单")>width("ii"));
        String mixed="读者😀List<订单> & 信息";
        assertEquals(mixed,String.join("",wrap(mixed,25)));
        assertTrue(RenderRouting.crosses(List.of(new Point(0,0),new Point(5,5)),List.of(new Point(0,5),new Point(5,0))));
        assertTrue(RenderRouting.through(List.of(new Point(0,50),new Point(110,50)),box));
    }

    @ParameterizedTest @ValueSource(strings={"classic","modern","monochrome","dark"})
    void sevenStructuralGoldens(String theme) throws Exception {
        var source=ModelInput.read(Path.of(SAMPLE)).model();
        var report=call("render",SAMPLE,"--theme",theme,"--output",tmp.toString(),"--json").ok();
        assertEquals(7,report.path("diagramCount").asInt());
        assertEquals(0,report.at("/layout/overlappingElements").asInt());
        assertEquals(0,report.at("/layout/textOverflow").asInt());
        assertTrue(Files.exists(tmp.resolve("manifest.json")));
        for(int i=0;i<7;i++) {
            var d=source.diagrams().get(i);
            var path=tmp.resolve("diagram-"+(i+1)+".svg");
            var dom=DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(path.toFile());
            assertTrue(dom.getDocumentElement().hasAttribute("viewBox"));
            var groups=dom.getElementsByTagName("g");
            assertEquals(d.elements().size()+2*d.relationships().size(),groups.getLength(),d.kind());
            var ids=new HashSet<String>();
            for(int n=0;n<groups.getLength();n++) assertTrue(ids.add(groups.item(n).getAttributes().getNamedItem("id").getNodeValue()));
            var xml=Files.readString(path);
            for(var node:d.elements()) assertTrue(xml.contains("data-id=\""+node.id()+"\""));
            for(var link:d.relationships()) assertTrue(xml.contains("data-from=\""+link.from()+"\" data-to=\""+link.to()+"\""));
            var copy=tmp.resolve("repeat-"+i+".svg");
            call("render",SAMPLE,"--theme",theme,"--diagram",d.diagram(),"--output",copy.toString(),"--json").ok();
            assertEquals(xml,Files.readString(copy));
        }
    }
    @ParameterizedTest @ValueSource(strings={"eap","qea","qeax"})
    void projectsKeepOccurrencesAndBytes(String ext) throws Exception {
        var template=tmp.resolve("base.qea");
        seedSqlite(template);
        if(ext.equals("eap")) {
            var jet=tmp.resolve("base.eapx");
            seedJet(template,jet);
            template=jet;
        }
        var file=tmp.resolve("视图 1."+ext);
        call("generate","examples/shared-library.json",template.toString(),file.toString(),"--json").ok();
        var original=Files.readAllBytes(file);
        var diagrams=call("list-diagrams",file.toString(),"--json").ok().path("diagrams");
        assertEquals(2,diagrams.size());
        var report=call("render",file.toString(),"--output",tmp.toString(),"--json").ok();
        assertEquals("preserve",report.path("strategy").asText());
        var first=Files.readString(tmp.resolve("diagram-1.svg"));
        var second=Files.readString(tmp.resolve("diagram-2.svg"));
        assertTrue(first.contains("图书 Book")&&second.contains("图书 Book"));
        assertTrue(first.contains("data-ea-guid")&&first.contains("x=\"60\"")&&second.contains("x=\"420\""));
        assertTrue(first.contains("borrow(")&&first.contains("readerId"));
        call("render",file.toString(),"--diagram-id",diagrams.get(0).path("id").asText(),"--output",tmp.resolve("one.svg").toString(),"--json").ok();
        call("render",file.toString(),"--output",tmp.resolve("all.html").toString(),"--json").ok();
        assertArrayEquals(original,Files.readAllBytes(file));
    }
    @Test void unsafeLabelsAndLimits() throws Exception {
        var file=tmp.resolve("input.json");
        Files.writeString(file,Files.readString(Path.of("examples/shared-library.json"))
                .replace("图书 Book","图书 </title><script>alert(1)</script> & 数据")
                .replace("readerId","中文参数").replace("String","List<书籍>"));
        var out=tmp.resolve("preview.html");
        call("render",file.toString(),"--output",out.toString(),"--json").ok();
        String html=Files.readString(out);
        assertFalse(html.contains("<script>alert"));
        assertTrue(html.contains("List&lt;书籍&gt;")&&html.contains("中文参数"));
        call("render",file.toString(),"--output",out.toString(),"--json").error(5,"OUTPUT_EXISTS");
        call("render",file.toString(),"--background","url(bad)","--output",out.toString(),"--json").error(2,"USAGE");
        call("render",SAMPLE,"--diagram-id","diagram-1","--width","50000","--height","50000","--output",tmp.resolve("bad.png").toString(),"--json").error(1,"IO_ERROR");
        call("render",file.toString(),"--output",tmp.resolve("ambiguous.svg").toString(),"--json").error(2,"USAGE");
    }
    @Test void backendsAndContract() throws Exception {
        var formats=call("capabilities","--json").ok().at("/rendering/formats");
        assertEquals("Unsupported",formats.at("/pdf/native-image").asText());
        for(String fmt:List.of("svg","png","html","pdf")) {
            assertTrue(formats.has(fmt));
            Path out=tmp.resolve("library."+fmt);
            call("render",SAMPLE,"--diagram-id","diagram-3","--output",out.toString(),"--json").ok();
            if(fmt.equals("png")) assertTrue(ImageIO.read(out.toFile()).getWidth()>100);
            if(fmt.equals("pdf")) assertTrue(new String(Files.readAllBytes(out),0,4).equals("%PDF"));
        }
        for(String file:List.of("examples/order-fulfilment.json","examples/nested-behavior.json","examples/class-extensions.json"))
            for(String route:List.of("straight","orthogonal","auto"))
                assertTrue(call("render-check",file,"--routing",route,"--json").ok().path("elementCount").asInt()>0);
    }
}
