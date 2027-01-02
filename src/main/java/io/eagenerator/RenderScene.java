package io.eagenerator;

import java.util.*;
import static io.eagenerator.DiagramLayout.Bounds;

/** Device independent display list. Every group retains its source identity. */
final class RenderScene {
    record Point(int x, int y) {
        Point plus(int dx, int dy) { return new Point(x + dx, y + dy); }
    }
    record Theme(String paper, String surface, String tint, String ink, String line) {
        static Theme of(String name) {
            return switch (name) {
                case "dark" -> new Theme("#101827","#18263b","#203957","#edf5ff","#89bcff");
                case "classic" -> new Theme("#ffffff","#fffbea","#fff0bf","#25251f","#534c36");
                case "monochrome" -> new Theme("#ffffff","#ffffff","#eeeeee","#000000","#000000");
                default -> new Theme("#f7fafd","#ffffff","#e0efff","#122948","#326397");
            };
        }
    }
    sealed interface Shape permits Box, Path, Text {}
    record Box(Bounds rect, int radius, boolean ellipse, String fill) implements Shape {}
    record Path(List<Point> points, boolean closed, boolean dashed, String fill) implements Shape {}
    record Text(Point at, String value, int width, boolean bold, boolean italic, boolean underline) implements Shape {}
    record Group(String id, String kind, String title, String from, String to, List<Shape> shapes) {
        Group(String id, String kind, String title) { this(id,kind,title,null,null,new ArrayList<>()); }
        void box(int x,int y,int w,int h,int r,String fill) {
            shapes.add(new Box(new Bounds(x,y,w,h),r,false,fill));
        }
        void oval(int x,int y,int w,int h,String fill) {
            shapes.add(new Box(new Bounds(x,y,w,h),0,true,fill));
        }
        void line(boolean dashed, Point... p) { shapes.add(new Path(List.of(p),false,dashed,"none")); }
        void polygon(String fill,Point... p) { shapes.add(new Path(List.of(p),true,false,fill)); }
        void text(int x,int y,String value,boolean bold) {
            text(x,y,value,bold,false,false);
        }
        void text(int x,int y,String value,boolean bold,boolean italic,boolean underline) {
            if (!value.isEmpty()) shapes.add(new Text(new Point(x,y),value,width(value),bold,italic,underline));
        }
    }

    final List<Group> frames = new ArrayList<>(), links = new ArrayList<>(), nodes = new ArrayList<>(), labels = new ArrayList<>();
    final String id, title, folder;
    final Theme theme;
    final Map<String,Integer> counts = new LinkedHashMap<>();
    final List<Map<String,Object>> issues = new ArrayList<>();
    Bounds canvas;
    boolean shared;
    RenderScene(String id,String title,String folder,Theme theme) {
        this.id=id;
        this.title=title;
        this.folder=folder;
        this.theme=theme;
        for (String code : List.of("overlappingElements","clippedLabels","textOverflow","connectorThroughNode",
                "edgeIntersections","invalidArrowDirection","missingEndpoints","outOfBounds","missingFonts",
                "unsupportedElements","hiddenElements","invalidGeometry")) counts.put(code,0);
    }
    List<Group> groups() {
        List<Group> result=new ArrayList<>(frames);
        result.addAll(links);
        result.addAll(nodes);
        result.addAll(labels);
        return result;
    }
    void warn(String code,Point p,String reason,String fix,String... refs) {
        counts.merge(code,1,Integer::sum);
        if (issues.size()<100) issues.add(Map.of("code",code,"severity","warning","diagramId",id,
                "elementIds",List.of(refs),"x",p.x,"y",p.y,"message",reason,"suggestion",fix));
    }
    void fit(int margin) {
        int l=Integer.MAX_VALUE,t=l,r=Integer.MIN_VALUE,b=r;
        for (Group g:groups()) for (Shape shape:g.shapes) {
            List<Point> points;
            if (shape instanceof Box box) {
                Bounds v=box.rect;
                points=List.of(new Point(v.x(),v.y()),new Point(v.right(),v.bottom()));
            } else if (shape instanceof Text text) {
                points=List.of(text.at.plus(-text.width/2,-16),text.at.plus(text.width/2,6));
            } else points=((Path)shape).points;
            for (Point p:points) {
                l=Math.min(l,p.x); t=Math.min(t,p.y); r=Math.max(r,p.x); b=Math.max(b,p.y);
            }
        }
        canvas=l>r ? new Bounds(0,0,200,100) : new Bounds(l-margin,t-margin,r-l+2*margin,b-t+2*margin);
    }

    // Conservative, platform-independent 14px advances. Never split a surrogate pair.
    static int advance(int c) {
        if (Character.getType(c)==Character.NON_SPACING_MARK) return 0;
        if (c>=0x2e80) return 16;
        if (" iIl.,:;!'|".indexOf(c)>=0) return 5;
        if ("MWmw@%".indexOf(c)>=0) return 13;
        return Character.isUpperCase(c) ? 11 : 9;
    }
    static int width(String s) { return s.codePoints().map(RenderScene::advance).sum(); }
    static List<String> wrap(String s,int max) {
        var lines=new ArrayList<String>();
        int start=0,w=0;
        for (int i=0;i<s.length();) {
            if(lines.size()>2048) throw new CliFailure(CliFailure.Code.INVALID_MODEL,"Label exceeds 2048 lines");
            int c=s.codePointAt(i);
            if (c=='\n'||(w+advance(c)>max && i>start)) {
                int split=i;
                if(c!='\n') {
                    int space=i-1;
                    while(space>start&&s.charAt(space)!=' ') space--;
                    if(space>start+(i-start)/2) split=space+1;
                }
                lines.add(s.substring(start,split));
                start=c=='\n'?i+1:split;
                w=split<i?width(s.substring(split,i)):0;
            }
            if(c!='\n') w+=advance(c);
            i+=Character.charCount(c);
        }
        lines.add(s.substring(start));
        return lines;
    }
}
