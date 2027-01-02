package io.eagenerator;

import java.awt.*;
import java.awt.font.FontRenderContext;
import java.awt.font.TextLayout;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.*;
import javax.imageio.ImageIO;
import static io.eagenerator.RenderScene.*;

/** Optional headless JDK backend. PDF text is outlined so it needs no reader-side font. */
final class RenderPrint {
    private static final FontRenderContext METRICS=new FontRenderContext(null,true,true);
    private final Map<String,String> options;
    private final List<Font> fonts=new ArrayList<>();
    RenderPrint(Map<String,String> options) throws IOException {
        this.options=options;
        if(options.containsKey("font")) {
            try(var in=Files.newInputStream(java.nio.file.Path.of(options.get("font")))) {
                fonts.add(Font.createFont(Font.TRUETYPE_FONT,in));
            } catch(FontFormatException ex) { throw new IOException("Expected a TrueType/OpenType font"); }
        }
        for(String name:List.of("SansSerif","Microsoft YaHei","PingFang SC","Noto Sans CJK SC","Source Han Sans"))
            fonts.add(new Font(name,Font.PLAIN,14));
    }
    Font font(String text) {
        for(Font f:fonts) if(f.canDisplayUpTo(text)<0) return f;
        return null;
    }
    void verify(RenderScene s) {
        for(Group g:s.groups()) for(var sh:g.shapes()) if(sh instanceof Text t&&font(t.value())==null)
            s.warn("missingFonts",t.at(),"No font covers label","Install CJK fonts or supply --font",g.id());
    }
    interface Sink { void fill(java.awt.Shape shape,String color); }
    private void paint(RenderScene s,Sink sink) {
        if(!options.containsKey("transparent")) sink.fill(s.canvas.padded(0),options.getOrDefault("background",s.theme.paper()));
        var solid=new BasicStroke(1.6f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND);
        var dash=new BasicStroke(1.6f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND,10,new float[]{7,5},0);
        for(Group g:s.groups()) for(var sh:g.shapes()) {
            java.awt.Shape shape;
            String color;
            BasicStroke stroke=solid;
            if(sh instanceof Text t) {
                Font f=font(t.value());
                if(f==null) throw new CliFailure(CliFailure.Code.UNSUPPORTED_FEATURE,"Missing glyphs. Install CJK fonts or pass --font.");
                var text=new TextLayout(t.value(),f.deriveFont((t.bold()?Font.BOLD:0)|(t.italic()?Font.ITALIC:0),14f),METRICS);
                double x=t.at().x()-text.getAdvance()/2;
                var outline=text.getOutline(AffineTransform.getTranslateInstance(x,t.at().y()));
                sink.fill(outline,s.theme.ink());
                if(t.underline()) sink.fill(new Rectangle2D.Double(x,t.at().y()+2,text.getAdvance(),1),s.theme.ink());
                continue;
            } else if(sh instanceof Box box) {
                var r=box.rect();
                shape=box.ellipse()?new Ellipse2D.Double(r.x(),r.y(),r.width(),r.height()):
                        new RoundRectangle2D.Double(r.x(),r.y(),r.width(),r.height(),2*box.radius(),2*box.radius());
                color=box.fill();
            } else {
                var path=(RenderScene.Path)sh;
                var poly=new Path2D.Double();
                for(var p:path.points()) {
                    if(poly.getCurrentPoint()==null) poly.moveTo(p.x(),p.y()); else poly.lineTo(p.x(),p.y());
                }
                if(path.closed()) poly.closePath();
                color=path.fill();
                shape=poly;
                if(path.dashed()) stroke=dash;
            }
            if(!color.equals("none")) sink.fill(shape,color);
            sink.fill(stroke.createStrokedShape(shape),s.theme.line());
        }
    }
    byte[] png(RenderScene s) throws IOException {
        double scale=Double.parseDouble(options.getOrDefault("scale","1"))*Double.parseDouble(options.getOrDefault("dpi","96"))/96;
        var b=s.canvas;
        double sw=options.containsKey("width")?Double.parseDouble(options.get("width"))/b.width():Double.POSITIVE_INFINITY;
        double sy=options.containsKey("height")?Double.parseDouble(options.get("height"))/b.height():Double.POSITIVE_INFINITY;
        if(Double.isFinite(Math.min(sw,sy))) scale=Math.min(sw,sy);
        int w=Integer.parseInt(options.getOrDefault("width",""+Math.round(b.width()*scale)));
        int h=Integer.parseInt(options.getOrDefault("height",""+Math.round(b.height()*scale)));
        if(w<1||h<1||w>50000||h>50000||(long)w*h>16000000) throw new IOException("PNG exceeds 16 megapixels or invalid size");
        var image=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g=image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.translate((w-b.width()*scale)/2,(h-b.height()*scale)/2);
            g.scale(scale,scale);
            g.translate(-b.x(),-b.y());
            paint(s,(shape,c)->{g.setColor(Color.decode(c));g.fill(shape);});
        } finally { g.dispose(); }
        var bytes=new ByteArrayOutputStream();
        ImageIO.write(image,"png",bytes);
        return bytes.toByteArray();
    }
    private static String num(double value) { return java.math.BigDecimal.valueOf(Math.round(value*1000),3).stripTrailingZeros().toPlainString()+" "; }
    private static void vector(StringBuilder out,java.awt.Shape shape,String color) {
        Color c=Color.decode(color);
        out.append(num(c.getRed()/255.)+num(c.getGreen()/255.)+num(c.getBlue()/255.)+"rg\n");
        double[] p=new double[6];
        double x=0,y=0;
        var it=shape.getPathIterator(null);
        for(;!it.isDone();it.next()) {
            int kind=it.currentSegment(p);
            switch(kind) {
                case PathIterator.SEG_MOVETO -> out.append(num(p[0])+num(p[1])+"m\n");
                case PathIterator.SEG_LINETO -> out.append(num(p[0])+num(p[1])+"l\n");
                case PathIterator.SEG_QUADTO -> out.append(num((x+2*p[0])/3)+num((y+2*p[1])/3)
                        +num((p[2]+2*p[0])/3)+num((p[3]+2*p[1])/3)+num(p[2])+num(p[3])+"c\n");
                case PathIterator.SEG_CUBICTO -> out.append(num(p[0])+num(p[1])+num(p[2])+num(p[3])+num(p[4])+num(p[5])+"c\n");
                case PathIterator.SEG_CLOSE -> out.append("h\n");
            }
            int end=kind==3?4:kind==2?2:0;
            x=p[end]; y=p[end+1];
        }
        out.append(it.getWindingRule()==PathIterator.WIND_EVEN_ODD?"f*\n":"f\n");
        if(out.length()>32_000_000) throw new CliFailure(CliFailure.Code.UNSUPPORTED_FEATURE,"Split large PDF pages");
    }
    byte[] pdf(List<RenderScene> pages) {
        boolean a3="a3".equals(options.get("page"));
        int w=a3?842:595,h=a3?1191:842;
        if(options.containsKey("landscape")) {int tmp=w;w=h;h=tmp;}
        var objects=new ArrayList<String>();
        objects.add("<< /Type /Catalog /Pages 2 0 R >>");
        objects.add("");
        var kids=new StringBuilder();
        int page=0;
        long bytes=0;
        for(var s:pages) {
            var b=s.canvas;
            double k=Math.min((w-36.)/b.width(),(h-56.)/b.height());
            var stream=new StringBuilder("q\n"+num(k)+"0 0 "+num(-k)+num((w-b.width()*k)/2-b.x()*k)+num((h+b.height()*k)/2+b.y()*k)+"cm\n");
            paint(s,(shape,color)->vector(stream,shape,color));
            stream.append("Q\n");
            page++;
            if(options.containsKey("titles")) {
                String title=page+"   "+s.title;
                Font f=font(title);
                if(f==null) throw new CliFailure(CliFailure.Code.UNSUPPORTED_FEATURE,"Provide --font for the title");
                stream.append("q 1 0 0 -1 18 "+(h-20)+" cm\n");
                vector(stream,new TextLayout(title,f.deriveFont(12f),METRICS).getOutline(null),"#111111");
                stream.append("Q\n");
            }
            bytes+=stream.length();
            if(bytes>64000000) throw new CliFailure(CliFailure.Code.UNSUPPORTED_FEATURE,"Split PDF above 64 MB");
            int id=objects.size()+1;
            kids.append(id+" 0 R ");
            objects.add("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 "+w+" "+h+"] /Resources << >> /Contents "+(id+1)+" 0 R >>");
            objects.add("<< /Length "+stream.length()+" >>\nstream\n"+stream+"endstream");
        }
        objects.set(1,"<< /Type /Pages /Count "+pages.size()+" /Kids ["+kids+"] >>");
        var file=new StringBuilder("%PDF-1.4\n");
        var refs=new StringBuilder("xref\n0 "+(objects.size()+1)+"\n0000000000 65535 f \n");
        int id=1;
        for(String obj:objects) {
            refs.append(String.format(Locale.ROOT,"%010d 00000 n \n",file.length()));
            file.append(id++).append(" 0 obj\n").append(obj).append("\nendobj\n");
        }
        int offset=file.length();
        return file.append(refs).append("trailer\n<< /Size "+id+" /Root 1 0 R >>\nstartxref\n"+offset+"\n%%EOF\n")
                .toString().getBytes(StandardCharsets.US_ASCII);
    }
}
