package io.eagenerator;

import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static io.eagenerator.CliFailure.Code.*;
import static io.eagenerator.ModelInput.JSON;

/** Render orchestration and bounded file publication for CLI and MCP. */
final class RenderCommand {
    // Evaluated at image build time. Keep font managers and ImageIO out of native reachability.
    private static final boolean JVM=System.getProperty("org.graalvm.nativeimage.imagecode")==null;
    private static final Set<String> FLAGS=Set.of("all","strict","transparent","compact","landscape","titles","timings");
    private static final Set<String> VALUES=Set.of("format","output","theme","layout","routing","diagram","diagram-id",
            "font","width","height","scale","dpi","margin","background","hide","page");
    private static CliFailure usage(String message) { return new CliFailure(USAGE,message); }
    static Map<String,String> parse(List<String> args) {
        Map<String,String> opts=new LinkedHashMap<>();
        for(int i=0;i<args.size();i++) {
            String key=args.get(i);
            if(!key.startsWith("--")) throw usage("Expected --option");
            key=key.substring(2);
            if(opts.containsKey(key)) throw usage("Duplicate --"+key);
            if(FLAGS.contains(key)) opts.put(key,"true");
            else if(VALUES.contains(key)&&++i<args.size()&&!args.get(i).startsWith("--")&&!args.get(i).isBlank()) opts.put(key,args.get(i));
            else throw usage("Unknown or incomplete --"+key);
        }
        if(List.of("all","diagram","diagram-id").stream().filter(opts::containsKey).count()>1)
            throw usage("Choose just one diagram selector");
        opts.putIfAbsent("theme","modern");
        opts.putIfAbsent("routing","auto");
        opts.putIfAbsent("layout","hybrid");
        if(!opts.getOrDefault("background","#ffffff").matches("#[0-9a-fA-F]{6}")) throw usage("Expected #RRGGBB");
        for(String k:List.of("width","height","margin","dpi","scale")) if(opts.containsKey(k)) {
            String v=opts.get(k);
            if(!v.matches("[0-9]{1,6}")||Integer.parseInt(v)<(k.equals("margin")?0:1)
                    ||Integer.parseInt(v)>(k.equals("scale")?3:k.equals("dpi")?1200:50000)) throw usage("Invalid --"+k);
        }
        if(!opts.getOrDefault("page","a4").matches("a[34]")) throw usage("Use a3 or a4");
        var contract=Capabilities.contract().path("rendering");
        for(String k:List.of("theme","routing","layout")) {
            boolean found=false;
            for(var choice:contract.path(k+"s")) if(choice.asText().equals(opts.get(k))) found=true;
            if(!found) throw usage("Invalid --"+k);
        }
        return opts;
    }
    static Map<String,Object> run(String command,List<String> words) throws IOException {
        if(words.isEmpty()||words.get(0).startsWith("--")) throw usage("Specify an input file");
        var file=Path.of(words.get(0));
        var o=parse(words.subList(1,words.size()));
        boolean write=command.equals("render"),list=command.equals("list-diagrams");
        if(write!=o.containsKey("output")) throw usage("Only render requires --output");
        Path output=write?Path.of(o.get("output")):null;
        if(write&&output.getFileName()==null) throw usage("Choose a file or subdirectory");
        String base=write&&!Files.isDirectory(output)?output.getFileName().toString().toLowerCase(Locale.ROOT):"";
        String suffix=base.contains(".")?base.substring(base.lastIndexOf('.')+1):"";
        String fmt=o.getOrDefault("format",suffix.isEmpty()?"svg":suffix);
        if(!Capabilities.contract().at("/rendering/formats").has(fmt)) throw usage("Unknown output format");
        if(!JVM&&(fmt.equals("png")||fmt.equals("pdf")||o.containsKey("font")))
            throw new CliFailure(UNSUPPORTED_FEATURE,"Use the JAR for PNG, PDF or font files");
        if(o.containsKey("font")&&write&&!List.of("png","pdf").contains(fmt))
            throw new CliFailure(UNSUPPORTED_FEATURE,"SVG uses viewer fonts. Use --font with PNG or PDF.");
        var input=new RenderInput(file);
        if(!words.contains("--layout"))
            o.put("layout",input.project?"preserve":input.model.diagrams().stream().flatMap(d->d.elements().stream())
                    .anyMatch(e->e.layout()!=null)?"hybrid":"auto");
        var selected=new ArrayList<Integer>();
        for(int i=0;i<input.model.diagrams().size();i++) {
            var d=input.model.diagrams().get(i);
            if(o.containsKey("diagram")&&!o.get("diagram").equals(d.diagram())) continue;
            if(o.containsKey("diagram-id")&&!o.get("diagram-id").equals(input.id(i))) continue;
            selected.add(i);
        }
        if(selected.isEmpty()) throw usage("No matching diagram");
        if(selected.size()>1&&o.containsKey("diagram")) throw usage("Ambiguous name. Use --diagram-id from list-diagrams.");
        boolean directory=write&&(Files.isDirectory(output)||suffix.isEmpty()&&List.of("svg","png").contains(fmt));
        if(write&&!directory&&selected.size()>1&&!List.of("html","pdf").contains(fmt))
            throw usage("Use an output directory or select one diagram");
        if(write&&!directory&&!suffix.isEmpty()&&!suffix.equals(fmt)) throw usage("Output extension conflicts with format");
        if(directory&&Files.isSymbolicLink(output)) throw usage("Symlink output directory not allowed");
        var result=new LinkedHashMap<String,Object>();
        var diagrams=new ArrayList<Map<String,Object>>();
        var issues=new ArrayList<Map<String,Object>>();
        var totals=new TreeMap<String,Integer>();
        var pages=new ArrayList<RenderScene>();
        var files=new LinkedHashMap<Path,byte[]>();
        long layout=0,route=0,check=0,size=0;
        int nodes=0,edges=0;
        long aggregateWork=0;
        RenderPrint printer=JVM&&(fmt.equals("png")||fmt.equals("pdf")||o.containsKey("font"))?new RenderPrint(o):null;
        for(int i:selected) {
            var d=input.model.diagrams().get(i);
            var info=new LinkedHashMap<String,Object>();
            info.put("id",input.id(i)); info.put("name",d.diagram()); info.put("package",input.folder(i)); info.put("kind",d.kind());
            diagrams.add(info);
            nodes+=d.elements().size(); edges+=d.relationships().size();
            if(list) continue;
            if(nodes>10000||edges>15000) throw new CliFailure(UNSUPPORTED_FEATURE,"Select smaller groups of diagrams");
            if(Thread.currentThread().isInterrupted()) throw new IOException("Render cancelled");
            var builder=new RenderDiagram(input,i,o);
            var s=builder.build();
            layout+=builder.layoutNanos;route+=builder.routingNanos;check+=builder.diagnosticNanos;
            for(var group:s.groups()) {
                aggregateWork+=group.shapes().size();
                if(aggregateWork>200000) throw new IOException("Too many primitives. Split the diagram set.");
            }
            if(JVM&&printer!=null) printer.verify(s);
            s.counts.forEach((key,n)->totals.merge(key,n,Integer::sum));
            issues.addAll(s.issues.stream().limit(Math.max(0,100-issues.size())).toList());
            info.put("layout",s.counts);
            if(!write) continue;
            Path dest=directory?output.resolve("diagram-"+(i+1)+"."+fmt):output;
            info.put("file",dest.getFileName().toString());
            if(!directory&&(fmt.equals("html")||fmt.equals("pdf"))) pages.add(s);
            else {
                byte[] data;
                if(JVM&&fmt.equals("png")) data=printer.png(s);
                else if(JVM&&fmt.equals("pdf")) data=printer.pdf(List.of(s));
                else data=(fmt.equals("html")?RenderSvg.html(List.of(s),o):RenderSvg.write(s,o)).getBytes(StandardCharsets.UTF_8);
                size+=data.length;
                if(size>64L*1024*1024) throw new IOException("Output exceeds 64 MiB. Select a single diagram.");
                files.put(dest,data);
            }
        }
        result.put("source",file.getFileName().toString());result.put("diagramCount",diagrams.size());
        result.put("diagrams",diagrams);result.put("elementCount",nodes);result.put("connectorCount",edges);
        if(list) return result;
        result.put("layout",totals);result.put("diagnostics",issues);result.put("strategy",o.get("layout"));
        if(o.containsKey("timings")) result.put("nanoseconds",Map.of("layout",layout,"routing",route,"diagnostics",check));
        result.put("fontCheck",printer==null?"viewer-dependent":"jdk");
        result.put("diagnosticCount",totals.values().stream().mapToInt(Integer::intValue).sum());
        if(!issues.isEmpty()&&o.containsKey("strict")) throw new CliFailure(INVALID_MODEL,
                "Strict rendering rejected "+issues.get(0).get("code")+". Run render-check without --strict for details.");
        if(write) {
            if(!pages.isEmpty()) files.put(output,JVM&&fmt.equals("pdf")?printer.pdf(pages):RenderSvg.html(pages,o).getBytes(StandardCharsets.UTF_8));
            if(directory) files.put(output.resolve("manifest.json"),JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(result));
            for(Path p:files.keySet()) if(Files.exists(p,LinkOption.NOFOLLOW_LINKS)) throw new CliFailure(OUTPUT_EXISTS,"Output exists: "+p);
            if(directory) Files.createDirectories(output);
            for(var item:files.entrySet()) Files.write(item.getKey(),item.getValue(),StandardOpenOption.CREATE_NEW);
            result.put("output",output.toString());
        }
        return result;
    }
}
