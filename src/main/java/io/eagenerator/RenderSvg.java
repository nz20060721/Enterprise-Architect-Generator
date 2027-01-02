package io.eagenerator;

import java.nio.charset.StandardCharsets;
import java.util.*;
import static io.eagenerator.RenderScene.*;

final class RenderSvg {
    static String escape(String text) {
        return text.replaceAll("[\\x00-\\x08\\x0b\\x0c\\x0e-\\x1f\\ufffe\\uffff]","�")
                .replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
                .replace("\"","&quot;").replace("'","&apos;");
    }
    private static String attr(String name,Object value) { return " "+name+"=\""+escape(value.toString())+"\""; }
    private static String token(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
    static String write(RenderScene s,Map<String,String> opts) {
        var b=s.canvas;
        double scale=Double.parseDouble(opts.getOrDefault("scale","1"));
        String paper=opts.getOrDefault("background",s.theme.paper());
        StringBuilder out=new StringBuilder("<svg xmlns=\"http://www.w3.org/2000/svg\" role=\"img\"");
        out.append(attr("viewBox",b.x()+" "+b.y()+" "+b.width()+" "+b.height()))
                .append(attr("width",opts.getOrDefault("width",""+Math.round(b.width()*scale))))
                .append(attr("height",opts.getOrDefault("height",""+Math.round(b.height()*scale))))
                .append(attr("data-diagram",s.id)).append(s.shared?" data-shared=\"true\"":"").append(attr("stroke",s.theme.line()))
                .append(" stroke-width=\"1.6\" stroke-linejoin=\"round\" stroke-linecap=\"round\" fill=\"none\">")
                .append("<title>").append(escape(s.title)).append("</title>\n")
                .append("<style>text{font-family:'Microsoft YaHei','PingFang SC','Noto Sans CJK SC','Source Han Sans',sans-serif;font-size:14px;text-anchor:middle}</style>\n");
        if(!opts.containsKey("transparent")) out.append("<rect").append(attr("x",b.x())).append(attr("y",b.y()))
                .append(attr("width",b.width())).append(attr("height",b.height())).append(attr("fill",paper)).append(" stroke=\"none\"/>\n");
        int n=0;
        for(Group g:s.groups()) {
            out.append("<g").append(attr("id","g-"+token(s.id)+"-"+(++n)+"-"+token(g.id())))
                    .append(attr("data-kind",g.kind())).append(attr("data-id",g.id()));
            if(SharedModel.nativeGuid(g.id())) out.append(attr("data-ea-guid",g.id()));
            if(g.from()!=null) out.append(attr("data-from",g.from())).append(attr("data-to",g.to()));
            out.append("><title>").append(escape(g.title())).append("</title>");
            for(Shape sh:g.shapes()) {
                if(sh instanceof Box box) {
                    var r=box.rect();
                    if(box.ellipse()) out.append("<ellipse").append(attr("cx",r.x()+r.width()/2.0))
                            .append(attr("cy",r.y()+r.height()/2.0)).append(attr("rx",r.width()/2.0)).append(attr("ry",r.height()/2.0));
                    else out.append("<rect").append(attr("x",r.x())).append(attr("y",r.y())).append(attr("width",r.width()))
                            .append(attr("height",r.height())).append(attr("rx",box.radius()));
                    out.append(attr("fill",box.fill())).append("/>");
                } else if(sh instanceof Path p) {
                    out.append(p.closed()?"<polygon points=\"":"<polyline points=\"");
                    for(Point pt:p.points()) out.append(pt.x()).append(',').append(pt.y()).append(' ');
                    out.append('"').append(attr("fill",p.fill()));
                    if(p.dashed()) out.append(" stroke-dasharray=\"7 5\"");
                    out.append("/>");
                } else if(sh instanceof Text t) {
                    out.append("<text").append(attr("x",t.at().x())).append(attr("y",t.at().y()))
                            .append(attr("fill",s.theme.ink())).append(" stroke=\"none\"");
                    if(t.bold()) out.append(" font-weight=\"bold\"");
                    if(t.italic()) out.append(" font-style=\"italic\"");
                    if(t.underline()) out.append(" text-decoration=\"underline\"");
                    if(g.kind().equals("caption")&&!opts.containsKey("transparent"))
                        out.append(" style=\"paint-order:stroke;stroke:").append(paper).append(";stroke-width:5\"");
                    out.append('>').append(escape(t.value())).append("</text>");
                }
            }
            out.append("</g>\n");
        }
        return out.append("</svg>\n").toString();
    }

    static String html(List<RenderScene> scenes,Map<String,String> options) {
        var out=new StringBuilder("""
                <!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                <meta http-equiv="Content-Security-Policy" content="default-src 'none';style-src 'unsafe-inline';script-src 'unsafe-inline'">
                <title>UML · EA Generator</title><style>
                body{margin:0;font:14px system-ui;color:#183350;background:#edf2f7;display:grid;grid-template-rows:auto 1fr auto;height:100dvh}
                header,footer{display:flex;gap:8px;flex-wrap:wrap;align-items:center;padding:10px}
                button,input,select{padding:8px;border:1px solid #9aafc6;border-radius:6px;max-width:40vw;background:white;color:#14365d}
                main{overflow:hidden;touch-action:none;position:relative}svg{position:absolute;transform-origin:0 0;cursor:grab}
                g{cursor:pointer}g.hit{stroke:#ed781b;stroke-width:3}g.hit text{fill:#db6400}
                .night{background:#101727;color:white}.night svg{filter:invert(1) hue-rotate(180deg)}
                footer{max-height:18vh;overflow:auto;white-space:pre-wrap} [hidden]{display:none}
                </style><header><strong>UML</strong><select aria-label="Diagram" id="views">
                """);
        for(var s:scenes) out.append("<option>").append(escape(s.folder+" / "+s.title)).append("</option>");
        out.append("""
                </select><input id="query" aria-label="Search" placeholder="Search elements">
                <button id="fit">Fit</button><button id="reset">100%</button><button id="theme">Light / dark</button>
                <button id="save">SVG ↓</button></header><main>
                """);
        for(var s:scenes) out.append(write(s,options));
        return out.append("""
                </main><footer></footer><script>
                const $=s=>document.querySelector(s), main=$('main'), views=$('#views'), footer=$('footer');
                const all=Array.from(main.children), original=all.map(v=>new XMLSerializer().serializeToString(v));
                let svg,z,x,y,drag;
                function move(){svg.style.transform='translate('+x+'px,'+y+'px) scale('+z+')'}
                function fit(scale){z=scale||Math.min(main.clientWidth/svg.width.baseVal.value,main.clientHeight/svg.height.baseVal.value);
                  x=(main.clientWidth-svg.width.baseVal.value*z)/2;y=(main.clientHeight-svg.height.baseVal.value*z)/2;move()}
                function select(i){views.selectedIndex=i;svg=all[i];all.forEach(v=>v.style.display=v===svg?'block':'none');footer.replaceChildren();fit();search()}
                function search(){let q=$('#query').value.toLowerCase();for(let g of svg.querySelectorAll('g'))
                  g.classList.toggle('hit',!!q&&g.textContent.toLowerCase().includes(q))}
                function focusNode(g){
                  const id=g.dataset.id;for(let a of svg.querySelectorAll('g'))a.classList.toggle('hit',[a.dataset.id,a.dataset.from,a.dataset.to].includes(id));
                  footer.textContent=[g.querySelector('title').textContent,...Array.from(g.querySelectorAll('text'),t=>t.textContent)].join(' · ');
                  if(!g.dataset.eaGuid&&!svg.hasAttribute("data-shared"))return;
                  all.forEach((v,i)=>{if(v!==svg)for(let a of v.querySelectorAll('g'))if(a.dataset.id===id){
                    let btn=document.createElement('button');btn.textContent=views.options[i].textContent;
                    btn.onclick=()=>{select(i);focusNode(a)};footer.append(btn)}})}
                main.onclick=e=>{let g=e.target.closest('g');if(g)focusNode(g)};
                main.onwheel=e=>{e.preventDefault();const r=main.getBoundingClientRect(),a=e.clientX-r.left,b=e.clientY-r.top;
                  let next=Math.max(.01,Math.min(20,z*Math.exp(-e.deltaY*.001)));x=a-(a-x)*next/z;y=b-(b-y)*next/z;z=next;move()};
                main.onpointerdown=e=>{drag=[e.clientX-x,e.clientY-y];e.target.setPointerCapture(e.pointerId)};
                main.onpointermove=e=>{if(drag){x=e.clientX-drag[0];y=e.clientY-drag[1];move()}};
                main.onpointerup=main.onpointercancel=()=>drag=null;
                views.onchange=()=>select(views.selectedIndex);$('#query').oninput=search;$('#fit').onclick=()=>fit();$('#reset').onclick=()=>fit(1);
                $('#theme').onclick=()=>document.body.classList.toggle('night');
                $('#save').onclick=()=>{let a=document.createElement('a');a.download='diagram.svg';
                  a.href=URL.createObjectURL(new Blob([original[views.selectedIndex]],{type:'image/svg+xml'}));a.click();setTimeout(()=>URL.revokeObjectURL(a.href),2000)};
                select(0);window.onresize=()=>fit();
                </script></html>
                """).toString();
    }
}
