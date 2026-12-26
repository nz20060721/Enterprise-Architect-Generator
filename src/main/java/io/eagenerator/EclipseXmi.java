package io.eagenerator;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import javax.xml.XMLConstants;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import static io.eagenerator.UmlXmi.unsupported;

/** Normalize the serialization differences of Eclipse UML2 5 before the ordinary XMI checks. */
final class EclipseXmi {
    private static final String EMF = "http://www.omg.org/XMI";
    private static final String ECLIPSE = "http://www.eclipse.org/uml2/5.0.0/UML";
    private static final Map<String, String> IMPLIED = Map.of(
            "ownedComment", "Comment", "ownedAttribute", "Property", "ownedOperation", "Operation",
            "ownedParameter", "Parameter", "ownedLiteral", "EnumerationLiteral", "generalization", "Generalization",
            "interfaceRealization", "InterfaceRealization", "ownedEnd", "Property", "deployment", "Deployment");

    static Element normalize(Element model, String xmi, String uml, String extension) {
        Document doc = model.getOwnerDocument();
        Element root = doc.createElementNS(xmi, "xmi:XMI");
        root.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:uml", uml);
        root.setAttributeNS(xmi, "xmi:version", "2.5.1");
        root.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:eg", extension);
        if (!"2.0".equals(model.getAttributeNS(EMF, "version"))) throw unsupported("Expected Eclipse XMI 2.0.");
        var pending = new java.util.ArrayDeque<Element>();
        pending.add(model);
        while (!pending.isEmpty()) {
            Element item = pending.removeFirst();
            String namespace = item.getNamespaceURI();
            String local = item.getLocalName();
            if (item == model) {
                if (!ECLIPSE.equals(item.lookupNamespaceURI("uml"))) throw unsupported("Expected the Eclipse UML namespace.");
                item.removeAttributeNS(EMF, "version");
            } else if (xmi.equals(namespace) && "Extension".equals(local)) {
                doc.renameNode(item, xmi, "xmi:Extension");
            } else if (extension.equals(namespace)) {
                doc.renameNode(item, extension, "eg:" + local);
            } else if (namespace != null) throw unsupported("Unknown Eclipse UML element: " + local);
            String id = item.getAttributeNS(EMF, "id");
            if (!id.isEmpty()) {
                item.removeAttributeNS(EMF, "id");
                item.setAttributeNS(xmi, "xmi:id", id);
            }
            String type = item.getAttributeNS(XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI, "type");
            if (!type.isEmpty()) {
                int separator = type.indexOf(':');
                if (separator < 1 || !ECLIPSE.equals(item.lookupNamespaceURI(type.substring(0, separator)))) {
                    throw unsupported("Unknown Eclipse metaclass: " + type);
                }
                item.removeAttributeNS(XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI, "type");
                item.setAttributeNS(xmi, "xmi:type", "uml:" + type.substring(separator + 1));
            } else if (IMPLIED.containsKey(local)) {
                item.setAttributeNS(xmi, "xmi:type", "uml:" + IMPLIED.get(local));
            }
            if ("ownedParameter".equals(local) && !item.hasAttribute("direction")) item.setAttribute("direction", "in");
            List<Element> children = new ArrayList<>();
            for (var child = item.getFirstChild(); child != null; child = child.getNextSibling()) {
                if (child instanceof Element element) children.add(element);
            }
            pending.addAll(children);
            // EMF writes properties in metamodel order. Generated numeric IDs retain the original order.
            if (children.stream().allMatch(e -> e.getAttributeNS(EMF, "id").matches("x[1-9][0-9]{0,8}")
                    || xmi.equals(e.getNamespaceURI()) && "Extension".equals(e.getLocalName()))) {
                children.sort(Comparator.comparingInt(e -> {
                    String key = e.getAttributeNS(EMF, "id");
                    return key.isEmpty() ? (item == model ? Integer.MAX_VALUE : 0) : Integer.parseInt(key.substring(1));
                }));
                children.forEach(item::appendChild);
            }
        }
        for (int i = model.getAttributes().getLength() - 1; i >= 0; i--) {
            var attr = model.getAttributes().item(i);
            if (XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(attr.getNamespaceURI())) model.removeAttributeNode((org.w3c.dom.Attr) attr);
        }
        root.appendChild(doc.renameNode(model, uml, "uml:Model"));
        return root;
    }
}
