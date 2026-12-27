package io.eagenerator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import static io.eagenerator.SourceAnalyzer.*;
import static io.eagenerator.SharedModel.*;

/** Read only the explicit declarations in the bounded scan. No build, network or environment resolution. */
final class SourceConfiguration {
    static boolean accepts(String name) {
        return name.equals("pom.xml") || name.matches("(docker-)?compose\\.ya?ml");
    }

    static void read(ObjectNode parsed, List<Source> configs, Path root) throws IOException {
        var compose = new ArrayList<Source>();
        for (Source file : configs) {
            if (file.path().endsWith("pom.xml")) readPom(parsed, file);
            else compose.add(file);
        }
        if (compose.isEmpty()) return;
        if (!SourceParsers.available("compose", root)) {
            for (var file : compose) warning(parsed, file, "Install PyYAML in the trusted parser environment to read Compose.");
            return;
        }
        var result = SourceParsers.parse("compose", compose, root);
        parsed.set("manifests", result.path("manifests"));
        result.path("diagnostics").forEach(d -> parsed.withArray("diagnostics").add(d));
    }

    private static void warning(ObjectNode parsed, Source source, String message) {
        parsed.withArray("diagnostics").addObject().put("code", "UNRESOLVED_CONFIG").put("path", source.path())
                .put("line", 0).put("message", message);
    }

    private static List<Element> children(Element parent, String tag) {
        var result = new ArrayList<Element>();
        if (parent != null) for (var child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element e && tag.equals(e.getLocalName())) result.add(e);
        }
        return result;
    }

    private static Element child(Element parent, String tag) {
        return children(parent, tag).stream().findFirst().orElse(null);
    }

    private static String value(Element parent, String tag) {
        Element element = child(parent, tag);
        return element == null ? "" : element.getTextContent().strip();
    }

    private static String coordinate(Element item) {
        String group = value(item, "groupId");
        if (group.isEmpty()) group = value(child(item, "parent"), "groupId");
        String artifact = value(item, "artifactId");
        String name = group + ":" + artifact;
        return name.matches("[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+") ? name : "";
    }

    private static void readPom(ObjectNode parsed, Source file) throws IOException {
        try {
            var factory = DocumentBuilderFactory.newDefaultNSInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler());
            var project = builder.parse(new InputSource(new StringReader(file.text()))).getDocumentElement();
            String name = coordinate(project);
            if (!"project".equals(project.getLocalName()) || name.isEmpty()) {
                warning(parsed, file, "Missing or interpolated Maven coordinate.");
                return;
            }
            var pom = parsed.withArray("poms").addObject().put("name", name).put("path", file.path());
            for (Element dependency : children(child(project, "dependencies"), "dependency")) {
                String target = coordinate(dependency);
                if (target.isEmpty()) warning(parsed, file, "Unresolved Maven dependency.");
                else pom.withArray("dependencies").add(target);
            }
        } catch (ParserConfigurationException | SAXException ex) {
            warning(parsed, file, "Invalid or unsupported Maven configuration.");
        }
    }

    static void add(ObjectNode parsed, List<PackageDef> packages, List<Definition> elements, Map<String, Edge> edges,
                    List<View> views, List<Map<String, Object>> diagnostics) {
        if (parsed.path("poms").isEmpty() && parsed.path("manifests").isEmpty()) return;
        String pkg = "source-config";
        packages.add(new PackageDef(pkg, "Build and deployment", "source-root"));
        var artifacts = new LinkedHashMap<String, String>();
        for (JsonNode pom : parsed.path("poms")) {
            String name = pom.path("name").asText();
            if (artifacts.put(name, pom.path("path").asText()) != null) {
                throw new CliFailure(CliFailure.Code.CONFLICT, "Ambiguous Maven artifact: " + name);
            }
        }
        for (JsonNode pom : parsed.path("poms")) for (JsonNode dependency : pom.path("dependencies")) {
            String target = dependency.asText();
            artifacts.putIfAbsent(target, "Declared Maven dependency");
            edge(edges, "dependency", id("maven", pom.path("name").asText()), id("maven", target));
        }
        var shown = new LinkedHashSet<String>();
        for (var entry : artifacts.entrySet()) {
            String key = id("maven", entry.getKey());
            elements.add(new Definition(key, pkg, "component", clean(entry.getKey()), entry.getValue(), null, null, null, null));
            shown.add(key);
            if (shown.size() > MAX_TYPES) throw limit("Maven components", MAX_TYPES);
        }
        if (!shown.isEmpty()) views.add(view("maven-view", pkg, "component", "Maven dependencies", shown, edges.values()));
        for (JsonNode manifest : parsed.path("manifests")) {
            String path = manifest.path("path").asText();
            var services = new LinkedHashMap<String, String>();
            var nodes = new LinkedHashSet<String>();
            for (JsonNode service : manifest.path("services")) {
                String name = service.path("name").asText();
                String key = id("service", path + ":" + name);
                services.put(name, key);
                nodes.add(key);
                elements.add(new Definition(key, pkg, "executionEnvironment", clean(name), path, null, null, null, null));
                String image = service.path("image").asText();
                if (!image.isBlank() && !image.contains("$")) {
                    String artifact = id("image", path + ":" + image);
                    if (nodes.add(artifact)) {
                        elements.add(new Definition(artifact, pkg, "artifact", clean(image), path, null, null, null, null));
                    }
                    edge(edges, "deploy", artifact, key);
                } else diagnostic(diagnostics, "UNRESOLVED_IMAGE", path, 0, "No literal image or build context: " + name);
            }
            for (JsonNode service : manifest.path("services")) for (JsonNode dependency : service.path("dependencies")) {
                String target = services.get(dependency.asText());
                if (target == null) diagnostic(diagnostics, "UNRESOLVED_SERVICE", path, 0, dependency.asText());
                else edge(edges, "communicationPath", services.get(service.path("name").asText()), target);
            }
            if (elements.size() > MAX_MEMBERS) throw limit("source graph elements", MAX_MEMBERS);
            if (!nodes.isEmpty()) views.add(view(id("deploy-view", path), pkg, "deployment", clean(path), nodes, edges.values()));
        }
    }
}
