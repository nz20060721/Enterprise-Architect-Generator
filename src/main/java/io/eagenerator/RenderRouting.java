package io.eagenerator;

import java.awt.geom.Line2D;
import java.util.*;
import static io.eagenerator.DiagramLayout.Bounds;
import static io.eagenerator.RenderScene.*;
import static io.eagenerator.UmlModel.*;

final class RenderRouting {
    private final RenderScene scene;
    private final Map<String,Bounds> boxes;
    private final Map<String,String> kinds;
    private final List<Group> routed = new ArrayList<>();
    private final Map<Set<String>,Integer> parallel = new HashMap<>();
    private final String mode;
    private final Map<String,String> parents;

    RenderRouting(RenderScene scene,Map<String,Bounds> boxes,Map<String,String> kinds,Map<String,String> parents,String mode) {
        this.parents=parents;
        this.scene=scene;
        this.boxes=boxes;
        this.kinds=kinds;
        this.mode=mode;
    }
    static Point center(Bounds b) { return new Point(b.x()+b.width()/2,b.y()+b.height()/2); }
    static Point boundary(Bounds b,String kind,Point target) {
        Point c=center(b);
        double dx=target.x()-c.x(),dy=target.y()-c.y();
        double u=Math.abs(2*dx/b.width()),v=Math.abs(2*dy/b.height());
        double k=switch(kind) {
            case "initial","final","useCase" -> Math.hypot(u,v);
            case "decision","merge" -> u+v;
            default -> Math.max(u,v);
        };
        return k==0 ? c : c.plus((int)Math.round(dx/k),(int)Math.round(dy/k));
    }
    static boolean through(List<Point> line,Bounds box) {
        for (int i=1;i<line.size();i++) {
            var p=line.get(i-1);
            var q=line.get(i);
            if (box.padded(2).intersectsLine(p.x(),p.y(),q.x(),q.y())) return true;
        }
        return false;
    }
    static boolean crosses(List<Point> a,List<Point> b) {
        for(int i=1;i<a.size();i++) for(int j=1;j<b.size();j++) {
            Point p=a.get(i-1),q=a.get(i),r=b.get(j-1),s=b.get(j);
            if(Line2D.linesIntersect(p.x(),p.y(),q.x(),q.y(),r.x(),r.y(),s.x(),s.y())) return true;
        }
        return false;
    }
    private boolean inside(String id,String ancestor) {
        while((id=parents.get(id))!=null) if(id.equals(ancestor)) return true;
        return false;
    }
    private List<String> obstacles(Group g,List<Point> path) {
        var hits=new ArrayList<String>();
        boxes.forEach((id,b)->{
            if (!id.equals(g.from())&&!id.equals(g.to())&&!List.of("boundary","partition").contains(kinds.get(id))
                    && !inside(g.from(),id)&&!inside(g.to(),id)&&through(path,b)) hits.add(id);
        });
        return hits;
    }
    private List<Point> clip(Group g,List<Point> route) {
        var points=new ArrayList<Point>();
        for(var p:route) if(points.isEmpty()||!p.equals(points.get(points.size()-1))) points.add(p);
        if(points.size()<2) return route;
        int last=points.size()-1;
        Point start=boundary(boxes.get(g.from()),kinds.get(g.from()),points.get(1));
        Point end=boundary(boxes.get(g.to()),kinds.get(g.to()),points.get(last-1));
        points.set(0,start);
        points.set(last,end);
        return points;
    }
    private List<Point> route(Group g,Bounds a,Bounds b) {
        Point p=center(a),q=center(b);
        int n=parallel.merge(new TreeSet<>(List.of(g.from(),g.to())),1,Integer::sum)-1;
        int offset=((n+1)/2)*(n%2==0?-24:24);
        if(g.from().equals(g.to())) {
            int x=a.right()+36+n*20,y=a.y()-32-n*18;
            return clip(g,List.of(p,new Point(x,p.y()),new Point(x,y),new Point(p.x(),y),p));
        }
        boolean horizontal=Math.abs(p.x()-q.x())>Math.abs(p.y()-q.y());
        int x=(p.x()+q.x())/2,y=(p.y()+q.y())/2;
        var direct=clip(g,n==0?List.of(p,q):List.of(p,new Point(x+(horizontal?0:offset),y+(horizontal?offset:0)),q));
        if(mode.equals("straight")||mode.equals("auto")&&obstacles(g,direct).isEmpty()) return direct;
        var candidates=new ArrayList<List<Point>>();
        for(int step:new int[]{0,48,-48,128,-128,240,-240}) {
            int vx=x+offset+step,vy=y+offset+step;
            var h=List.of(p,new Point(vx,p.y()),new Point(vx,q.y()),q);
            var v=List.of(p,new Point(p.x(),vy),new Point(q.x(),vy),q);
            candidates.add(horizontal?h:v);
            candidates.add(horizontal?v:h);
        }
        for(var path:candidates) {
            var clipped=clip(g,path);
            if (n>0&&clipped.size()<4) continue;
            if (obstacles(g,clipped).isEmpty()&&!through(clipped.subList(1,clipped.size()),a)
                    &&!through(clipped.subList(0,clipped.size()-1),b)) return clipped;
        }
        return mode.equals("auto")?direct:clip(g,candidates.get(0));
    }
    static String caption(Relationship r) {
        var words=new ArrayList<String>();
        if(List.of("include","extend","deploy").contains(r.type())) words.add("«"+r.type()+"»");
        if(r.name()!=null) words.add(r.name());
        if(r.event()!=null) words.add(r.event());
        if(r.guard()!=null) words.add("["+r.guard()+"]");
        if(r.effect()!=null) words.add("/ "+r.effect());
        return String.join(" ",words);
    }
    void connect(Relationship r,String id,int time,String direction,String sourceRole,String targetRole) {
        String label=caption(r);
        var g=new Group(id,r.type(),label,r.from(),r.to(),new ArrayList<>());
        Bounds a=boxes.get(r.from()),b=boxes.get(r.to());
        if(a==null||b==null) {
            scene.warn("missingEndpoints",new Point(0,0),"Missing placement","Place both endpoints",id);
            return;
        }
        List<Point> path;
        if(time!=0) {
            Point p=new Point(center(a).x(),time),q=new Point(center(b).x(),time);
            boolean self=r.from().equals(r.to());
            int side=p.x()<q.x()?-5:5;
            path=self?List.of(p,p.plus(54,0),p.plus(54,22),p.plus(5,22)):List.of(p,q.plus(side,0));
            if(!r.type().equals("reply")) g.box(q.x()-5,time-4,10,32,0,scene.theme.tint());
        } else {
            path=route(g,a,b);
            for(var hit:obstacles(g,path)) scene.warn("connectorThroughNode",center(boxes.get(hit)),
                    "Route intersects a node","Try another layout or routing mode",id,hit);
            for(var other:routed) {
                if(List.of(other.from(),other.to()).contains(r.from())||List.of(other.from(),other.to()).contains(r.to())) continue;
                if(crosses(path,((Path)other.shapes().get(0)).points()))
                    scene.warn("edgeIntersections",path.get(0),"Routes cross","Separate endpoints",id,other.id());
            }
            routed.add(g);
        }
        scene.links.add(g);
        boolean dashed=List.of("dependency","realization","include","extend","reply","deploy").contains(r.type());
        g.shapes().add(new Path(path,false,dashed,"none"));
        int last=path.size()-1;
        if(!List.of("association","communicationPath").contains(r.type())||direction.equals("Source -> Destination")||direction.equals("Bi-Directional"))
            marker(g,path.get(last-1),path.get(last));
        if(direction.equals("Destination -> Source")||direction.equals("Bi-Directional")) marker(g,path.get(1),path.get(0));
        var labels=new Group(id+"-caption","caption",label,g.from(),g.to(),new ArrayList<>());
        scene.labels.add(labels);
        Point start=path.get(0),end=path.get(last);
        endpoint(labels,start,path.get(1),sourceRole,r.sourceMultiplicity());
        endpoint(labels,end,path.get(last-1),targetRole,r.targetMultiplicity());
        if(label.isBlank()) return;
        int mid=1;
        double longest=-1;
        for(int i=1;i<=last;i++) {
            var p=path.get(i-1);
            var q=path.get(i);
            double len=Math.hypot(p.x()-q.x(),p.y()-q.y());
            if(len>longest){longest=len;mid=i;}
        }
        Point u=path.get(mid-1),v=path.get(mid);
        int x=(u.x()+v.x())/2,y=(u.y()+v.y())/2-7;
        var lines=wrap(label,Math.max(90,Math.min(340,Math.abs(u.x()-v.x())-16)));
        if(time!=0) y-=18*(lines.size()-1);
        for(String line:lines) {
            int tx=x+(u.x()==v.x()?width(line)/2+9:0);
            labels.text(tx,y,line,false);
            y+=18;
        }
    }
    private void endpoint(Group g,Point p,Point q,String role,String count) {
        String text=(role+" "+Objects.toString(count,"")).strip();
        if(text.isEmpty()) return;
        int dx=q.x()-p.x(),dy=q.y()-p.y();
        boolean vertical=Math.abs(dx)<Math.abs(dy);
        g.text(p.x()+(vertical?1:Integer.signum(dx))*(width(text)/2+10),p.y()+(vertical?Integer.signum(dy)*21:16),text,false);
    }
    private void marker(Group g,Point p,Point q) {
        double length=Math.hypot(q.x()-p.x(),q.y()-p.y());
        if(length<1) {
            scene.warn("invalidArrowDirection",q,"Zero length final segment","Separate endpoints",g.id());
            return;
        }
        double dx=(q.x()-p.x())/length,dy=(q.y()-p.y())/length;
        Point left=q.plus((int)Math.round(-12*dx-6*dy),(int)Math.round(-12*dy+6*dx));
        Point right=q.plus((int)Math.round(-12*dx+6*dy),(int)Math.round(-12*dy-6*dx));
        switch(g.kind()) {
            case "generalization","realization" -> g.polygon(scene.theme.surface(),q,left,right);
            case "aggregation","composition" -> g.polygon(g.kind().equals("composition")?scene.theme.line():scene.theme.surface(),
                    q,left,q.plus((int)Math.round(-24*dx),(int)Math.round(-24*dy)),right);
            case "message" -> g.polygon(scene.theme.line(),q,left,right);
            default -> g.line(false,left,q,right);
        }
    }
}
