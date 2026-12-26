package io.eagenerator;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import static io.eagenerator.CliFailure.Code.*;
import static io.eagenerator.ModelInput.JSON;

final class UmlXmi {
    private static final String XMI = "http://www.omg.org/spec/XMI/20131001";
    private static final String UML = "http://www.omg.org/spec/UML/20161101";
    private static final String EXT = "https://github.com/nz20060721/EA-Generator/xmi/1";
    private static final Map<String, String> TYPES = Map.ofEntries(Map.entry("class", "Class"), Map.entry("enumeration", "Enumeration"), Map.entry("record", "DataType"), Map.entry("component", "Component"),
            Map.entry("interface", "Interface"), Map.entry("actor", "Actor"), Map.entry("useCase", "UseCase"), Map.entry("node", "Node"),
            Map.entry("device", "Device"), Map.entry("executionEnvironment", "ExecutionEnvironment"), Map.entry("artifact", "Artifact"));
    private static final Set<String> STRUCTURAL = Set.of("class", "component", "use-case", "deployment");
    private static final Pattern MULTIPLICITY = Pattern.compile("(0|[1-9][0-9]*|\\*)(?:\\.\\.(0|[1-9][0-9]*|\\*))?");

    private final Document document;
    private final Element model;
    private final Map<String, String> types = new LinkedHashMap<>();
    private int id;

    private UmlXmi(UmlModel source) throws ParserConfigurationException {
        document = builder().newDocument();
        Element root = document.createElementNS(XMI, "xmi:XMI");
        root.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:uml", UML);
        root.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:eg", EXT);
        root.setAttributeNS(XMI, "xmi:version", "2.5.1");
        document.appendChild(root);
        model = typed(root, "uml:Model", "Model");
        model.setAttribute("name", source.model());
        if (source.shared() == null) {
            for (var diagram : source.diagrams()) emitDiagram(diagram);
        } else {
            emitShared(source.shared());
        }
    }

    static Path write(UmlModel source, Path output) throws IOException {
        Path destination = output.toAbsolutePath().normalize();
        Path temporary = Files.createTempFile(destination.getParent(), ".ea-generator-xmi-", ".tmp");
        try {
            var factory = TransformerFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
            var transformer = factory.newTransformer();
            transformer.setOutputProperty(OutputKeys.INDENT, "yes");
            transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            try (var stream = Files.newOutputStream(temporary)) {
                transformer.transform(new DOMSource(new UmlXmi(source).document), new StreamResult(stream));
            }
            RepositoryBackend.publish(temporary, destination);
            return destination;
        } catch (FileAlreadyExistsException e) {
            throw new CliFailure(OUTPUT_EXISTS, "The XMI output already exists: " + destination);
        } catch (ParserConfigurationException | TransformerException e) {
            throw new IOException("Unable to serialize XMI: " + e.getMessage(), e);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private void emitDiagram(UmlModel.Diagram diagram) {
        if (!STRUCTURAL.contains(diagram.kind())) throw unsupported("XMI diagram kind: " + diagram.kind());
        Element pkg = typed(model, "packagedElement", "Package");
        pkg.setAttribute("name", diagram.diagram());
        var extension = extension(pkg, "diagram");
        extension.setAttribute("packageName", diagram.packageName());
        extension.setAttribute("kind", diagram.kind());
        Map<String, Element> nodes = new LinkedHashMap<>();
        for (var item : diagram.elements()) {
            if (!TYPES.containsKey(item.kind())) throw unsupported("XMI classifier: " + item.kind());
            Element node = typed(pkg, "packagedElement", TYPES.get(item.kind()));
            nodes.put(item.id(), node);
            emitClassifier(node, item);
        }
        for (var link : diagram.relationships()) {
            if (Set.of("generalization", "composition", "aggregation").contains(link.type())) {
                throw unsupported("Use IR v2 for this XMI relationship: " + link.type());
            }
            emitLink(pkg, nodes, link);
        }
    }

    private void emitClassifier(Element node, UmlModel.Element item) {
            node.setAttribute("name", item.name());
            extension(node, "element").setAttribute("sourceId", item.id());
            if (item.notes() != null) {
                var comment = typed(node, "ownedComment", "Comment");
                comment.setAttribute("annotatedElement", xmiId(node));
                append(comment, null, "body").setTextContent(item.notes());
            }
            if (item.attributes() != null) for (var member : item.attributes()) {
                if ("enumeration".equals(item.kind())) {
                    typed(node, "ownedLiteral", "EnumerationLiteral").setAttribute("name", member.name());
                } else emitMember(node, "ownedAttribute", "Property", member.name(), member.type(), null);
            }
            if (item.operations() != null) for (var method : item.operations()) {
                var op = typed(node, "ownedOperation", "Operation");
                op.setAttribute("name", method.name());
                if (method.parameters() != null) for (var param : method.parameters()) {
                    emitMember(op, "ownedParameter", "Parameter", param.name(), param.type(), "in");
                }
                emitMember(op, "ownedParameter", "Parameter", null, method.type(), "return");
            }
    }

    private void emitShared(SharedModel source) {
        var packages = new LinkedHashMap<String, Element>();
        var definitions = source.index(source.packages(), SharedModel.PackageDef::id);
        for (var p : source.packages()) emitPackage(p, packages, definitions);
        var nodes = new LinkedHashMap<String, Element>();
        for (var item : source.elements()) {
            String type = TYPES.get(item.kind());
            if (type == null || item.parent() != null) throw unsupported("XMI shared classifier: " + item.kind() + " or nested element.");
            Element node = typed(packages.get(item.packageId()), "packagedElement", type);
            nodes.put(item.id(), node);
            emitClassifier(node, item.in(null, null));
            if (Boolean.TRUE.equals(item.isAbstract())) node.setAttribute("isAbstract", "true");
        }
        for (var edge : source.relationships()) {
            emitLink(model, nodes, edge.link());
        }
        extension(model, "sharedModel").setTextContent(JSON.valueToTree(source).toString());
    }

    private Element emitPackage(SharedModel.PackageDef p, Map<String, Element> packages,
                                Map<String, SharedModel.PackageDef> definitions) {
        Element existing = packages.get(p.id());
        if (existing != null) return existing;
        Element parent = p.parent() == null ? model : emitPackage(definitions.get(p.parent()), packages, definitions);
        Element element = typed(parent, "packagedElement", "Package");
        element.setAttribute("name", p.name());
        extension(element, "element").setAttribute("sourceId", p.id());
        packages.put(p.id(), element);
        return element;
    }

    private void emitMember(Element parent, String tag, String metaclass, String name, String type, String direction) {
        Element entry = typed(parent, tag, metaclass);
        if (name != null) entry.setAttribute("name", name);
        entry.setAttribute("type", types.computeIfAbsent(type, key -> {
            Element primitive = typed(model, "packagedElement", "PrimitiveType");
            primitive.setAttribute("name", key);
            return xmiId(primitive);
        }));
        if (direction != null) entry.setAttribute("direction", direction);
    }

    private void emitLink(Element pkg, Map<String, Element> nodes, UmlModel.Relationship link) {
        Element source = nodes.get(link.from());
        Element target = nodes.get(link.to());
        String from = xmiId(source);
        String to = xmiId(target);
        Element relation = switch (link.type()) {
            case "association", "communicationPath" -> {
                var item = typed(pkg, "packagedElement", link.type().equals("association") ? "Association" : "CommunicationPath");
                var first = associationEnd(item, from, link.sourceMultiplicity());
                var second = associationEnd(item, to, link.targetMultiplicity());
                item.setAttribute("memberEnd", xmiId(first) + " " + xmiId(second));
                yield item;
            }
            case "aggregation", "composition" -> {
                var item = typed(pkg, "packagedElement", "Association");
                var first = associationEnd(item, from, link.sourceMultiplicity());
                var second = associationEnd(item, to, link.targetMultiplicity());
                second.setAttribute("aggregation", "composition".equals(link.type()) ? "composite" : "shared");
                item.setAttribute("memberEnd", xmiId(first) + " " + xmiId(second));
                yield item;
            }
            case "generalization" -> {
                var item = typed(source, "generalization", "Generalization");
                item.setAttribute("general", to);
                yield item;
            }
            case "include", "extend" -> {
                boolean include = "include".equals(link.type());
                var item = typed(source, link.type(), include ? "Include" : "Extend");
                item.setAttribute(include ? "addition" : "extendedCase", to);
                yield item;
            }
            case "dependency", "realization", "deploy" -> {
                if ("deploy".equals(link.type())) {
                    var item = typed(target, "deployment", "Deployment");
                    item.setAttribute("location", to);
                    item.setAttribute("deployedArtifact", from);
                    item.setAttribute("client", to);
                    item.setAttribute("supplier", from);
                    yield item;
                }
                boolean realization = "realization".equals(link.type());
                var item = typed(realization ? source : pkg,
                        realization ? "interfaceRealization" : "packagedElement",
                        realization ? "InterfaceRealization" : "Dependency");
                item.setAttribute("client", from);
                item.setAttribute("supplier", to);
                if (realization) item.setAttribute("contract", to);
                yield item;
            }
            default -> throw unsupported("XMI relationship: " + link.type());
        };
        if (link.name() != null) relation.setAttribute("name", link.name());
    }

    private Element associationEnd(Element association, String type, String cardinality) {
        Element end = typed(association, "ownedEnd", "Property");
        end.setAttribute("type", type);
        end.setAttribute("association", xmiId(association));
        if (cardinality != null) {
            var parts = MULTIPLICITY.matcher(cardinality);
            if (!parts.matches()) throw unsupported("XMI multiplicity: " + cardinality);
            String lower = parts.group(1);
            String upper = parts.group(2) == null ? lower : parts.group(2);
            if (("*".equals(lower) && parts.group(2) != null) || (!"*".equals(upper)
                    && new java.math.BigInteger(lower).compareTo(new java.math.BigInteger(upper)) > 0)) {
                throw unsupported("Invalid XMI multiplicity: " + cardinality);
            }
            literal(end, "lowerValue", "LiteralInteger", "*".equals(lower) ? "0" : lower);
            literal(end, "upperValue", "LiteralUnlimitedNatural", upper);
            if ("*".equals(cardinality) || (lower.equals(upper) && parts.group(2) != null)) {
                extension(end, "multiplicity").setAttribute("notation", cardinality);
            }
        }
        return end;
    }

    private void literal(Element parent, String name, String type, String value) {
        typed(parent, name, type).setAttribute("value", value);
    }

    private Element extension(Element parent, String name) {
        var extension = append(parent, XMI, "xmi:Extension");
        extension.setAttribute("extender", "EA Generator");
        return append(extension, EXT, "eg:" + name);
    }

    private Element typed(Element parent, String name, String type) {
        Element element = append(parent, name.startsWith("uml:") ? UML : null, name);
        element.setAttributeNS(XMI, "xmi:id", "x" + ++id);
        if (!name.startsWith("uml:")) element.setAttributeNS(XMI, "xmi:type", "uml:" + type);
        return element;
    }

    private Element append(Element parent, String namespace, String name) {
        Element element = document.createElementNS(namespace, name);
        parent.appendChild(element);
        return element;
    }

    static UmlModel read(Path file) throws IOException {
        try (var input = Files.newInputStream(file)) {
            var parser = builder();
            parser.setErrorHandler(new DefaultHandler() {
                @Override public void fatalError(org.xml.sax.SAXParseException error) throws SAXException {
                    throw error;
                }
            });
            Element xmi = parser.parse(input).getDocumentElement();
            if (named(xmi, "http://www.eclipse.org/uml2/5.0.0/UML", "Model")) {
                xmi = EclipseXmi.normalize(xmi, XMI, UML, EXT);
            }
            if (!named(xmi, XMI, "XMI")) throw unsupported("Expected an OMG XMI 2.5.1 document.");
            validateIds(xmi, new HashSet<>());
            List<Element> root = children(xmi);
            if (root.size() != 1 || !named(root.get(0), UML, "Model")) throw unsupported("Expected one UML Model.");
            Element model = root.get(0);
            Element shared = metadata(model, "sharedModel");
            if (shared != null) {
                var parsed = ModelInput.parse(JSON.readTree(shared.getTextContent())).model();
                if (parsed.shared() == null || !equivalent(model, new UmlXmi(parsed).model)) {
                    throw unsupported("Shared-model XMI metadata and UML content differ.");
                }
                return parsed;
            }
            Map<String, String> memberTypes = new HashMap<>();
            List<Element> packages = new ArrayList<>();
            for (Element entry : children(model)) {
                requireTag(entry, "packagedElement");
                switch (type(entry)) {
                    case "PrimitiveType" -> {
                        expectAttributes(entry, "name");
                        requireLeaf(entry);
                        memberTypes.put(xmiId(entry), required(entry, "name"));
                    }
                    case "Package" -> packages.add(entry);
                    default -> throw unsupported("Expected top-level UML packages and primitive types.");
                }
            }
            expectAttributes(model, "name");
            var diagrams = packages.stream().map(pkg -> readDiagram(pkg, memberTypes)).toList();
            return ModelInput.parse(JSON.valueToTree(new UmlModel(UmlModel.VERSION, UmlModel.PROJECT,
                    required(model, "name"), diagrams))).model();
        } catch (ParserConfigurationException | SAXException e) {
            throw new CliFailure(INVALID_MODEL, "Invalid XMI: " + e.getMessage());
        }
    }

    // The extension is lossless for our structural subset; reject edited UML whose metadata is stale.
    private static boolean equivalent(Element a, Element b) {
        if (!a.getTagName().equals(b.getTagName()) || a.getAttributes().getLength() != b.getAttributes().getLength()) return false;
        for (int i = 0; i < a.getAttributes().getLength(); i++) {
            var attribute = a.getAttributes().item(i);
            if (!attribute.getNodeValue().equals(b.getAttribute(attribute.getNodeName()))) return false;
        }
        var left = children(a);
        var right = children(b);
        if (left.size() != right.size()) return false;
        if (left.isEmpty()) return a.getTextContent().equals(b.getTextContent());
        for (int i = 0; i < left.size(); i++) if (!equivalent(left.get(i), right.get(i))) return false;
        return true;
    }

    private static UmlModel.Diagram readDiagram(Element pkg, Map<String, String> memberTypes) {
        expectAttributes(pkg, "name");
        Element metadata = metadata(pkg, "diagram");
        if (metadata != null) expectAttributes(metadata, "packageName", "kind");
        String name = required(pkg, "name");
        Map<String, String> ids = new LinkedHashMap<>();
        List<UmlModel.Element> nodes = new ArrayList<>();
        List<Element> edges = new ArrayList<>();
        for (Element entry : children(pkg)) {
            if (named(entry, XMI, "Extension")) continue;
            requireTag(entry, "packagedElement");
            String type = type(entry);
            String kind = TYPES.entrySet().stream().filter(pair -> pair.getValue().equals(type))
                    .map(Map.Entry::getKey).findFirst().orElse(null);
            if (kind == null) {
                edges.add(entry);
                continue;
            }
            Element sourceId = metadata(entry, "element");
            if (sourceId != null) expectAttributes(sourceId, "sourceId");
            String id = sourceId == null ? xmiId(entry) : required(sourceId, "sourceId");
            ids.put(xmiId(entry), id);
            nodes.add(readNode(entry, id, kind, memberTypes, edges));
        }
        String kind = metadata == null ? inferKind(nodes) : required(metadata, "kind");
        if (!STRUCTURAL.contains(kind)) throw unsupported("XMI diagram kind: " + kind);
        String packageName = metadata == null ? name : required(metadata, "packageName");
        List<UmlModel.Relationship> links = edges.stream().map(edge -> readLink(edge, ids)).toList();
        return new UmlModel.Diagram(kind, packageName, name, nodes, links);
    }

    private static String inferKind(List<UmlModel.Element> nodes) {
        var kinds = nodes.stream().map(UmlModel.Element::kind).collect(java.util.stream.Collectors.toSet());
        return STRUCTURAL.stream().map(UmlModel.DiagramKind::fromId).filter(kind -> !kinds.isEmpty()
                && kind.elementKinds.containsAll(kinds)).map(kind -> kind.id).findFirst()
                .orElseThrow(() -> unsupported("The package has mixed or unsupported UML classifiers."));
    }

    private static UmlModel.Element readNode(Element entry, String id, String kind,
                                             Map<String, String> memberTypes, List<Element> edges) {
        expectAttributes(entry, "name");
        List<UmlModel.Attribute> attributes = new ArrayList<>();
        List<UmlModel.Operation> operations = new ArrayList<>();
        String notes = null;
        for (Element child : children(entry)) {
            String tag = child.getTagName();
            if (named(child, XMI, "Extension")) continue;
            switch (tag) {
                case "ownedComment" -> {
                    expectAttributes(child, "annotatedElement");
                    var parts = children(child);
                    if (notes != null || parts.size() != 1 || !"body".equals(parts.get(0).getTagName())
                            || !xmiId(entry).equals(required(child, "annotatedElement"))) {
                        throw unsupported("Only one comment on its owning classifier is supported.");
                    }
                    expectAttributes(parts.get(0));
                    requireLeaf(parts.get(0));
                    notes = parts.get(0).getTextContent();
                }
                case "ownedLiteral" -> {
                    if (!"enumeration".equals(kind) || !"EnumerationLiteral".equals(type(child))) throw unsupported("Invalid enumeration literal.");
                    expectAttributes(child, "name");
                    requireLeaf(child);
                    attributes.add(new UmlModel.Attribute(required(child, "name"), required(entry, "name")));
                }
                case "ownedAttribute" -> {
                    expectAttributes(child, "name", "type");
                    requireLeaf(child);
                    attributes.add(new UmlModel.Attribute(required(child, "name"), ref(memberTypes, required(child, "type"))));
                }
                case "ownedOperation" -> operations.add(readOperation(child, memberTypes));
                case "include", "extend", "interfaceRealization", "deployment" -> edges.add(child);
                default -> throw unsupported("Unsupported XMI classifier property: " + tag);
            }
        }
        return new UmlModel.Element(id, kind, required(entry, "name"), notes,
                attributes.isEmpty() ? null : attributes, operations.isEmpty() ? null : operations, null, null);
    }

    private static UmlModel.Operation readOperation(Element operation, Map<String, String> types) {
        expectAttributes(operation, "name");
        List<UmlModel.Parameter> params = new ArrayList<>();
        String returns = null;
        for (Element param : children(operation)) {
            requireTag(param, "ownedParameter");
            expectAttributes(param, "name", "type", "direction");
            requireLeaf(param);
            String type = ref(types, required(param, "type"));
            String direction = param.getAttribute("direction");
            switch (direction) {
                case "return" -> {
                    if (returns != null) throw unsupported("Multiple return values.");
                    returns = type;
                }
                case "", "in" -> params.add(new UmlModel.Parameter(required(param, "name"), type));
                default -> throw unsupported("Parameter direction " + direction);
            }
        }
        if (returns == null) throw unsupported("Operations require one declared return type.");
        return new UmlModel.Operation(required(operation, "name"), returns, params.isEmpty() ? null : params);
    }

    private static UmlModel.Relationship readLink(Element edge, Map<String, String> ids) {
        String from;
        String to;
        String a = null;
        String b = null;
        String metaclass = type(edge);
        String kind = switch (metaclass) {
            case "Association" -> "association";
            case "CommunicationPath" -> "communicationPath";
            case "Dependency" -> "dependency";
            case "InterfaceRealization" -> "realization";
            case "Include" -> "include";
            case "Extend" -> "extend";
            case "Deployment" -> "deploy";
            default -> throw unsupported("Unsupported XMI relationship: " + metaclass);
        };
        switch (kind) {
            case "association", "communicationPath" -> {
                expectAttributes(edge, "name", "memberEnd");
                var ends = children(edge);
                if (ends.size() != 2) throw unsupported("Expected two owned association ends.");
                for (Element end : ends) {
                    requireTag(end, "ownedEnd");
                    expectAttributes(end, "type", "association");
                    if (!xmiId(edge).equals(required(end, "association"))) throw unsupported("Invalid association owner.");
                }
                String[] members = required(edge, "memberEnd").trim().split("\\s+");
                if (members.length != 2 || members[0].equals(members[1])) throw unsupported("Invalid association members.");
                if (members[0].equals(xmiId(ends.get(1)))) ends = List.of(ends.get(1), ends.get(0));
                if (!members[0].equals(xmiId(ends.get(0))) || !members[1].equals(xmiId(ends.get(1)))) {
                    throw unsupported("Association references an external end.");
                }
                from = required(ends.get(0), "type");
                to = required(ends.get(1), "type");
                a = cardinality(ends.get(0));
                b = cardinality(ends.get(1));
            }
            case "include", "extend" -> {
                expectAttributes(edge, "name", "include".equals(kind) ? "addition" : "extendedCase");
                requireLeaf(edge);
                from = xmiId((Element) edge.getParentNode());
                to = required(edge, "include".equals(kind) ? "addition" : "extendedCase");
            }
            case "deploy" -> {
                expectAttributes(edge, "name", "deployedArtifact", "location", "client", "supplier");
                requireLeaf(edge);
                from = required(edge, "deployedArtifact");
                to = required(edge, "location");
                if (!to.equals(xmiId((Element) edge.getParentNode()))
                        || edge.hasAttribute("client") && !to.equals(edge.getAttribute("client"))
                        || edge.hasAttribute("supplier") && !from.equals(edge.getAttribute("supplier"))) {
                    throw unsupported("Deployment references disagree.");
                }
            }
            default -> {
                if ("realization".equals(kind)) expectAttributes(edge, "name", "client", "supplier", "contract");
                else expectAttributes(edge, "name", "client", "supplier");
                requireLeaf(edge);
                from = required(edge, "client");
                to = required(edge, "supplier");
                if ("realization".equals(kind) && (!to.equals(required(edge, "contract"))
                        || !from.equals(xmiId((Element) edge.getParentNode())))) {
                    throw unsupported("Interface realization references disagree.");
                }
            }
        }
        String name = edge.hasAttribute("name") ? edge.getAttribute("name") : null;
        return new UmlModel.Relationship(kind, ref(ids, from), ref(ids, to), name, a, b, null, null, null);
    }

    private static String cardinality(Element end) {
        Element info = metadata(end, "multiplicity");
        String lower = null;
        String upper = null;
        for (Element child : children(end)) {
            if (named(child, XMI, "Extension")) continue;
            expectAttributes(child, "value");
            requireLeaf(child);
            if ("lowerValue".equals(child.getTagName()) && lower == null) lower = required(child, "value");
            else if ("upperValue".equals(child.getTagName()) && upper == null) upper = required(child, "value");
            else throw unsupported("Unsupported association end property.");
        }
        if (lower == null && upper == null) return null;
        if (lower == null) lower = "1";
        if (upper == null) upper = "1";
        if (info != null) {
            expectAttributes(info, "notation");
            String notation = required(info, "notation");
            if (notation.equals("*") && "0".equals(lower) && "*".equals(upper)) return notation;
            if (lower.equals(upper) && notation.equals(lower + ".." + upper)) return notation;
            throw unsupported("Multiplicity metadata disagrees with the UML values.");
        }
        return lower.equals(upper) ? lower : lower + ".." + upper;
    }

    private static Element metadata(Element parent, String name) {
        Element result = null;
        for (Element child : children(parent)) {
            if (!named(child, XMI, "Extension")) continue;
            var items = children(child);
            if (result != null || !"EA Generator".equals(child.getAttribute("extender")) || items.size() != 1
                    || !named(items.get(0), EXT, name)) throw unsupported("Unrecognized XMI extension on " + parent.getTagName());
            result = items.get(0);
            requireLeaf(result);
        }
        return result;
    }

    private static void validateIds(Element node, Set<String> seen) {
        for (var todo = new java.util.ArrayDeque<>(List.of(node)); !todo.isEmpty(); ) {
            Element entry = todo.removeFirst();
            if (entry.hasAttributeNS(XMI, "id") && !seen.add(xmiId(entry))) {
                throw unsupported("Duplicate XMI ID: " + xmiId(entry));
            }
            todo.addAll(children(entry));
        }
    }

    private static DocumentBuilder builder() throws ParserConfigurationException {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return factory.newDocumentBuilder();
    }

    private static List<Element> children(Element parent) {
        List<Element> children = new ArrayList<>();
        for (var node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element) children.add(element);
        }
        return children;
    }

    private static boolean named(Element value, String namespace, String name) {
        return namespace.equals(value.getNamespaceURI()) && name.equals(value.getLocalName());
    }

    private static String xmiId(Element value) {
        String id = value.getAttributeNS(XMI, "id");
        if (id.isBlank()) throw unsupported("Missing XMI ID.");
        return id;
    }

    private static String type(Element entry) {
        String label = entry.getAttributeNS(XMI, "type");
        int separator = label.indexOf(':');
        if (separator <= 0 || !UML.equals(entry.lookupNamespaceURI(label.substring(0, separator)))) {
            throw unsupported("Expected a UML metaclass on " + entry.getTagName());
        }
        return label.substring(separator + 1);
    }

    private static String required(Element element, String attribute) {
        String value = element.getAttribute(attribute);
        if (value.isBlank()) throw unsupported("Missing XMI " + attribute + " on " + element.getTagName());
        return value;
    }

    private static String ref(Map<String, String> ids, String id) {
        String value = ids.get(id);
        if (value == null) throw unsupported("Unresolved local XMI reference: " + id);
        return value;
    }

    private static void expectAttributes(Element entry, String... fields) {
        Set<String> allowed = Set.of(fields);
        var attrs = entry.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            var attr = attrs.item(i);
            String namespace = attr.getNamespaceURI();
            String local = attr.getLocalName();
            if (XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(namespace)
                    || XMI.equals(namespace) && ("id".equals(local) || "type".equals(local))
                    || namespace == null && allowed.contains(local)) continue;
            throw unsupported("Unsupported XMI attribute " + attr.getNodeName() + " on " + entry.getTagName());
        }
    }

    private static void requireLeaf(Element entry) {
        if (!children(entry).isEmpty()) throw unsupported("Unsupported nested XMI property on " + entry.getTagName());
    }

    private static void requireTag(Element entry, String tag) {
        if (entry.getNamespaceURI() != null || !tag.equals(entry.getTagName())) {
            throw unsupported("Unexpected XMI element " + entry.getTagName());
        }
    }

    static CliFailure unsupported(String message) {
        return new CliFailure(UNSUPPORTED_FEATURE, message);
    }
}
