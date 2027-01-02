package io.eagenerator;

import java.util.*;
import java.util.stream.Collectors;
import static io.eagenerator.DiagramLayout.Bounds;
import static io.eagenerator.RenderScene.*;
import static io.eagenerator.RenderRouting.center;
import static io.eagenerator.UmlModel.*;

/** UML semantics are resolved once, before choosing an output device. */
final class RenderDiagram {
    private final RenderInput input;
    private final int index;
    private final Diagram diagram;
    private final RenderScene scene;
    private final Theme theme;
    private final Map<String,String> options;
    private final Map<String,String> kinds=new LinkedHashMap<>(),parents=new HashMap<>();
    private final Set<String> pinned=new HashSet<>();
    private final Map<String,List<Row>> rows=new HashMap<>();
    private final boolean sequence;
    private Map<String,Bounds> boxes;
    long layoutNanos,routingNanos,diagnosticNanos;

    RenderDiagram(RenderInput input,int index,Map<String,String> options) {
        this.input=input;
        this.index=index;
        this.options=options;
        diagram=input.model.diagrams().get(index);
        theme=Theme.of(options.get("theme"));
        scene=new RenderScene(input.id(index),diagram.diagram(),input.folder(index),theme);
        sequence=diagram.kind().equals("sequence");
    }
    private record Row(String text,boolean header,boolean italic,boolean underline) {}
    private static String typed(String name,String type) { return name+(type==null||type.isBlank()?"":" : "+type); }
    private void member(List<Row> lines,String id,String name,int width) {
        for(String hidden:options.getOrDefault("hide","").split(","))
            if(!hidden.isBlank()&&(hidden.equals(name)||name.startsWith(hidden+"(")||name.startsWith(hidden+" : "))) return;
        String access=switch(input.detail(id,"scope")) {
            case "Private" -> "− ";
            case "Public" -> "+ ";
            case "Protected" -> "# ";
            case "Package" -> "~ ";
            default -> "";
        };
        for(String line:wrap(access+name,width))
            lines.add(new Row(line,false,input.flag(id,"abstract"),input.flag(id,"static")||input.flag(id,"isstatic")));
    }
    private Element measure(Element e) {
        String id=e.id(),kind=e.kind();
        kinds.put(id,kind);
        var def=input.definitions.get(id);
        if(def!=null&&def.parent()!=null) parents.put(id,def.parent());
        if(e.lane()!=null) parents.put(id,e.lane());
        Layout hint=options.get("layout").equals("auto")?null:e.layout();
        Integer x=hint==null?null:hint.x(),y=hint==null?null:hint.y();
        if(x!=null) pinned.add(id);
        Integer w=hint==null?null:hint.width(),h=hint==null?null:hint.height();
        if(x!=null&&(Math.abs((long)x)>10000000||Math.abs((long)y)>10000000)||w!=null&&w>1000000||h!=null&&h>1000000)
            throw new CliFailure(CliFailure.Code.INVALID_MODEL,"invalidGeometry: excessive coordinates");
        boolean classifier=diagram.kind().equals("class");
        int limit=w==null?classifier?440:kind.equals("action")?142:260:Math.max(50,w-24);
        var lines=new ArrayList<Row>();
        rows.put(id,lines);
        if(e.notes()!=null&&e.notes().length()>16384)
            throw new CliFailure(CliFailure.Code.INVALID_MODEL,"Render notes exceed 16384 UTF-16 units");
        String stereo=input.detail(id,"stereotype");
        if(stereo.isBlank()&&List.of("interface","enumeration","record","device","executionEnvironment","artifact").contains(kind)) stereo=kind;
        if(!stereo.isBlank()) lines.add(new Row("«"+stereo+"»",true,false,false));
        for(String name:wrap(e.name(),limit)) lines.add(new Row(name,true,def!=null&&Boolean.TRUE.equals(def.isAbstract()),false));
        if(classifier) {
            boolean empty=!options.containsKey("compact");
            if(empty||e.attributes()!=null) lines.add(null);
            if(e.attributes()!=null) for(int i=0;i<e.attributes().size();i++) {
                Attribute a=e.attributes().get(i);
                member(lines,def==null?"":def.attributes().get(i).id(),typed(a.name(),a.type()),limit);
            }
            if(empty||e.operations()!=null) lines.add(null);
            if(e.operations()!=null) for(int i=0;i<e.operations().size();i++) {
                Operation op=e.operations().get(i);
                String params=op.parameters()==null?"":op.parameters().stream().map(p->typed(p.name(),p.type())).collect(Collectors.joining(", "));
                member(lines,def==null?"":def.operations().get(i).id(),typed(op.name()+"("+params+")",op.type()),limit);
            }
            if(e.notes()!=null&&!e.notes().isBlank()) {
                lines.add(null);
                for(String note:wrap(e.notes(),limit)) lines.add(new Row(note,false,true,false));
            }
        }
        int widest=lines.stream().filter(Objects::nonNull).mapToInt(row->width(row.text())).max().orElse(0);
        if(w==null) {
            if(classifier) w=Math.max(170,widest+28);
            else if(sequence) w=Math.max(160,widest+36);
            else if(kind.equals("actor")) w=Math.max(90,widest+20);
            else if(kind.equals("useCase")) w=Math.max(174,widest+64);
            else if(kind.equals("interface")) w=Math.max(170,widest+28);
            else if(kind.equals("component")) w=Math.max(196,widest+70);
        }
        if(h==null) {
            if(classifier) h=24+lines.size()*20;
            else if(kind.equals("actor")&&!sequence) h=80+lines.size()*20;
            else if(kind.equals("useCase")) h=56+lines.size()*22;
            else if(kind.equals("action")&&lines.size()>2) h=24+lines.size()*20;
        }
        return new Element(id,kind,e.name(),e.notes(),e.attributes(),e.operations(),e.lane(),new Layout(x,y,w,h));
    }
    RenderScene build() {
        long start=System.nanoTime();
        if(diagram.elements().size()>2500||diagram.relationships().size()>3000)
            throw new CliFailure(CliFailure.Code.UNSUPPORTED_FEATURE,"Split diagrams above 2500 elements or 3000 links");
        scene.shared=input.model.shared()!=null;
        input.warnings(index,scene);
        var measured=new Diagram(diagram.kind(),diagram.packageName(),diagram.diagram(),
                diagram.elements().stream().map(this::measure).toList(),diagram.relationships());
        var kind=DiagramKind.fromId(diagram.kind());
        boxes=diagram.elements().isEmpty()?new LinkedHashMap<>():switch(kind) {
            case CLASS_DIAGRAM,COMPONENT_DIAGRAM,USE_CASE_DIAGRAM -> DiagramLayout.arrange(measured,kind,Map.of());
            default -> BehaviorLayout.arrange(measured,kind,Map.of());
        };
        parents.entrySet().removeIf(p->!boxes.containsKey(p.getValue()));
        var ordered=new ArrayList<>(diagram.elements());
        ordered.sort(Comparator.comparingInt(e->depth(e.id())));
        var containers=new HashSet<>(parents.values());
        var reverse=new ArrayList<>(ordered);
        Collections.reverse(reverse);
        for(Element e:reverse) if(containers.contains(e.id())&&!pinned.contains(e.id())&&!e.kind().equals("partition")) enclose(e.id());
        int top=boxes.values().stream().mapToInt(Bounds::y).max().orElse(0)+106;
        int[] times=new int[diagram.relationships().size()];
        int bottom=top;
        if(sequence) for(int i=0;i<times.length;i++) {
            var edge=diagram.relationships().get(i);
            int distance=Math.abs(center(boxes.get(edge.from())).x()-center(boxes.get(edge.to())).x());
            int count=wrap(RenderRouting.caption(edge),Math.max(90,Math.min(340,distance-21))).size();
            bottom+=18*(count-1);
            times[i]=bottom;
            bottom+=60;
        }
        for(Element e:ordered) draw(e,containers.contains(e.id()),bottom);
        long routed=System.nanoTime();
        var router=new RenderRouting(scene,boxes,kinds,parents,options.get("routing"));
        for(int i=0;i<diagram.relationships().size();i++) {
            String id=input.edge(index,i);
            router.connect(diagram.relationships().get(i),id,times[i],input.detail(id,"direction"),
                    input.detail(id,"sourcerole"),input.detail(id,"destrole"));
        }
        long checked=System.nanoTime();
        check(ordered);
        scene.fit(Integer.parseInt(options.getOrDefault("margin","32")));
        layoutNanos=routed-start;
        routingNanos=checked-routed;
        diagnosticNanos=System.nanoTime()-checked;
        return scene;
    }
    private int depth(String id) {
        int d=0;
        while((id=parents.get(id))!=null) if(++d>64) throw new CliFailure(CliFailure.Code.INVALID_MODEL,"Nesting exceeds 64 levels");
        return d;
    }
    private boolean ancestor(String parent,String child) {
        while((child=parents.get(child))!=null) if(parent.equals(child)) return true;
        return false;
    }
    private void enclose(String id) {
        int l=Integer.MAX_VALUE,t=l,r=Integer.MIN_VALUE,b=r;
        for(var pair:parents.entrySet()) if(pair.getValue().equals(id)) {
            Bounds child=boxes.get(pair.getKey());
            l=Math.min(l,child.x()); t=Math.min(t,child.y());
            r=Math.max(r,child.right()); b=Math.max(b,child.bottom());
        }
        boxes.put(id,new Bounds(l-24,t-66,Math.max(boxes.get(id).width(),r-l+48),b-t+90));
    }
    private void check(List<Element> elements) {
        for(int i=0;i<elements.size();i++) {
            String id=elements.get(i).id();
            Bounds a=boxes.get(id);
            if(a.width()<6||a.height()<6) scene.warn("invalidGeometry",center(a),"Tiny shape","Enlarge placement",id);
            if(parents.containsKey(id)&&!boxes.get(parents.get(id)).padded(1).contains(a.padded(0)))
                scene.warn("outOfBounds",center(a),"Outside parent","Expand parent",id,parents.get(id));
            for(int j=0;j<i;j++) {
                String other=elements.get(j).id();
                if(a.padded(0).intersects(boxes.get(other).padded(0))&&!ancestor(other,id))
                    scene.warn("overlappingElements",center(a),"Placements overlap","Try auto layout",id,other);
            }
        }
    }
    private void draw(Element e,boolean container,int bottom) {
        String id=e.id(),kind=e.kind();
        Bounds b=boxes.get(id);
        int x=b.x(),y=b.y(),w=b.width(),h=b.height(),cx=x+w/2,cy=y+h/2;
        var g=new Group(id,kind,e.name()+(e.notes()==null?"":"\n"+e.notes()));
        (container||kind.equals("partition")||kind.equals("boundary")?scene.frames:scene.nodes).add(g);
        String fill=theme.surface(),line=theme.line();
        var lines=rows.get(id);
        int baseline=container||kind.equals("partition")?y+22:cy+5-(lines.size()-1)*10;
        if(sequence) {
            scene.frames.add(g);
            scene.nodes.remove(g);
            g.line(true,new Point(cx,y+(kind.equals("actor")?92:56)),new Point(cx,Math.max(bottom,b.bottom())));
            if(!kind.equals("actor")) {
                g.box(x,y,w,56,5,theme.tint());
                baseline=y+33-(lines.size()-1)*10;
            }
        }
        if(!sequence||kind.equals("actor")) switch(kind) {
            case "actor" -> {
                g.oval(cx-10,y,20,20,fill);
                g.line(false,new Point(cx,y+20),new Point(cx,y+45));
                g.line(false,new Point(cx-21,y+29),new Point(cx+21,y+29));
                g.line(false,new Point(cx-17,y+65),new Point(cx,y+45),new Point(cx+17,y+65));
                baseline=y+84;
            }
            case "useCase" -> g.oval(x,y,w,h,fill);
            case "initial","final" -> {
                g.oval(x,y,w,h,kind.equals("initial")?line:fill);
                if(kind.equals("final")&&w>8&&h>8) g.oval(x+4,y+4,w-8,h-8,line);
                return;
            }
            case "decision","merge" -> {
                g.polygon(theme.tint(),new Point(cx,y),new Point(x+w,cy),new Point(cx,y+h),new Point(x,cy));
                for(var row:lines) {
                    g.text(kind.equals("merge")?x-width(row.text())/2-8:x+w+width(row.text())/2+8,baseline,row.text(),true);
                    baseline+=20;
                }
                return;
            }
            case "fork","join" -> { g.box(x,y,w,h,1,line); return; }
            case "node","device","executionEnvironment" -> {
                g.polygon(theme.tint(),new Point(x,y),new Point(x+13,y-11),new Point(x+w+13,y-11),
                        new Point(x+w+13,y+h-11),new Point(x+w,y+h));
                g.line(false,new Point(x+w,y),new Point(x+w+13,y-11));
                g.box(x,y,w,h,0,fill);
            }
            case "component" -> {
                g.box(x,y,w,h,3,fill);
                g.box(x+w-27,y+9,17,23,0,theme.tint());
                for(int dy:new int[]{13,23}) g.box(x+w-31,y+dy,9,5,0,fill);
            }
            case "port" -> { g.box(x,y,w,h,0,fill); g.box(x-6,cy-6,12,12,0,theme.tint()); }
            case "artifact" -> {
                g.polygon(fill,new Point(x,y),new Point(x+w-18,y),new Point(x+w,y+18),new Point(x+w,y+h),new Point(x,y+h));
                g.line(false,new Point(x+w-18,y),new Point(x+w-18,y+18),new Point(x+w,y+18));
            }
            default -> g.box(x,y,w,h,List.of("state","action").contains(kind)?15:0,fill);
        }
        if(diagram.kind().equals("class")) {
            int n=0;
            while(n<lines.size()&&lines.get(n)!=null&&lines.get(n).header()) n++;
            g.box(x,y,w,n*20+12,0,theme.tint());
            baseline=y+22;
        }
        for(Row row:lines) {
            if(row==null) g.line(false,new Point(x,baseline-10),new Point(x+w,baseline-10));
            else {
                int size=width(row.text());
                int tx=row.header()?cx:x+12+size/2;
                g.text(tx,baseline,row.text(),row.header(),row.italic(),row.underline());
                if(size>w-8) scene.warn("textOverflow",new Point(tx,baseline),"Line wider than box","Increase width or use auto",id);
                if(baseline>y+h||baseline<y+12) scene.warn("clippedLabels",new Point(tx,baseline),"Label exceeds height","Increase height or use auto",id);
            }
            baseline+=20;
        }
    }
}
