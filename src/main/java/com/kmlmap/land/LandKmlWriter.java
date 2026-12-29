package com.kmlmap.land;

import com.kmlmap.exception.InvalidKmlException;
import org.springframework.stereotype.Component;
import org.w3c.dom.Comment;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Writes the updated KML file: the original document with the edited placemarks changed in place. Everything
 * else (styles, folders, other placemarks, their order, CDATA descriptions) stays exactly as uploaded, so the
 * placemark positions, and with them the land numbers, do not change.
 *
 * <p>For an edited placemark, its polygons are replaced by the edited ones (outer boundary and holes, with the
 * altitudes, and with extrude, tessellate and altitudeMode copied from the first original polygon). Lines or
 * points in the same placemark are kept. The name and description are only written when the user changed
 * them, and the details entered by the user are added as ExtendedData. The original file is not touched:
 * the result is a new document.</p>
 */
@Component
public class LandKmlWriter {

    /** Elements that can contain the geometries of a placemark (the same rule as the parser and the map). */
    private static final Set<String> CONTAINERS = Set.of("MultiGeometry", "MultiTrack", "gx:MultiTrack");
    private static final Set<String> GEOMETRIES = Set.of("Point", "LineString", "LinearRing", "Polygon",
            "MultiGeometry", "Model", "Track", "gx:Track", "MultiTrack", "gx:MultiTrack");

    /**
     * The change of one placemark. {@code shape} null keeps the polygons; {@code name}/{@code description}
     * null keep those elements; {@code data} entries are written as ExtendedData Data elements.
     */
    public record PlacemarkEdit(LandGeometry.Shape shape, String name, String description, Map<String, String> data) {
    }

    public byte[] write(Path original, Map<Integer, PlacemarkEdit> edits, String note) throws IOException {
        Document doc;
        try (InputStream in = Files.newInputStream(original)) {
            doc = builder().parse(in);
        } catch (SAXException e) {
            throw new InvalidKmlException("INVALID_XML", "The stored KML file could not be read again: "
                    + e.getMessage());
        }
        NodeList placemarks = doc.getElementsByTagName("Placemark");
        List<Element> list = new ArrayList<>(placemarks.getLength());
        for (int i = 0; i < placemarks.getLength(); i++) {
            list.add((Element) placemarks.item(i));
        }
        for (Map.Entry<Integer, PlacemarkEdit> e : edits.entrySet()) {
            if (e.getKey() >= 0 && e.getKey() < list.size()) {
                apply(doc, list.get(e.getKey()), e.getValue());
            }
        }
        if (note != null) {
            Comment comment = doc.createComment(" " + note.replace("--", "–") + " ");
            doc.insertBefore(comment, doc.getDocumentElement());
        }
        return serialize(doc);
    }

    private static void apply(Document doc, Element placemark, PlacemarkEdit edit) {
        String ns = placemark.getNamespaceURI();
        if (edit.name() != null) {
            setText(doc, placemark, "name", edit.name(), null);
        }
        if (edit.description() != null) {
            setText(doc, placemark, "description", edit.description(), child(placemark, "name"));
        }
        if (edit.data() != null && !edit.data().isEmpty()) {
            Element extended = child(placemark, "ExtendedData");
            if (extended == null) {
                extended = doc.createElementNS(ns, "ExtendedData");
                placemark.insertBefore(extended, firstGeometry(placemark));
            }
            for (Map.Entry<String, String> d : edit.data().entrySet()) {
                setData(doc, extended, d.getKey(), d.getValue());
            }
        }
        if (edit.shape() != null) {
            replacePolygons(doc, placemark, edit.shape());
        }
    }

    private static void replacePolygons(Document doc, Element placemark, LandGeometry.Shape shape) {
        List<Element> polygons = new ArrayList<>();
        collectPolygons(placemark, polygons);
        Element template = polygons.isEmpty() ? null : polygons.get(0);
        String ns = template != null ? template.getNamespaceURI() : placemark.getNamespaceURI();
        List<Element> created = new ArrayList<>();
        for (List<List<double[]>> section : shape.polygons()) {
            created.add(polygon(doc, ns, template, section));
        }
        if (template == null) {
            placemark.appendChild(created.size() == 1 ? created.get(0) : multi(doc, ns, created));
            return;
        }
        Node parent = template.getParentNode();
        if (created.size() == 1) {
            parent.replaceChild(created.get(0), template);
        } else if (CONTAINERS.contains(parent.getNodeName())) {
            for (Element e : created) {
                parent.insertBefore(e, template);
            }
            parent.removeChild(template);
        } else {
            parent.replaceChild(multi(doc, ns, created), template);
        }
        for (int i = 1; i < polygons.size(); i++) {
            Element old = polygons.get(i);
            old.getParentNode().removeChild(old);
        }
    }

    private static Element multi(Document doc, String ns, List<Element> children) {
        Element multi = doc.createElementNS(ns, "MultiGeometry");
        children.forEach(multi::appendChild);
        return multi;
    }

    private static Element polygon(Document doc, String ns, Element template, List<List<double[]>> rings) {
        Element polygon = doc.createElementNS(ns, "Polygon");
        if (template != null) {
            for (Node n = template.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element e && !e.getLocalName().equals("outerBoundaryIs")
                        && !e.getLocalName().equals("innerBoundaryIs")) {
                    polygon.appendChild(e.cloneNode(true)); // extrude, tessellate, altitudeMode, gx:altitudeMode
                }
            }
        }
        for (int r = 0; r < rings.size(); r++) {
            Element boundary = doc.createElementNS(ns, r == 0 ? "outerBoundaryIs" : "innerBoundaryIs");
            Element ring = doc.createElementNS(ns, "LinearRing");
            Element coordinates = doc.createElementNS(ns, "coordinates");
            coordinates.setTextContent(coordinates(LandGeometry.closedRing(rings.get(r), r > 0)));
            ring.appendChild(coordinates);
            boundary.appendChild(ring);
            polygon.appendChild(boundary);
        }
        return polygon;
    }

    /** "lon,lat[,alt] lon,lat[,alt] ...": the numbers exactly as stored, without rounding. */
    static String coordinates(List<List<Double>> ring) {
        StringBuilder out = new StringBuilder();
        for (List<Double> p : ring) {
            if (!out.isEmpty()) {
                out.append(' ');
            }
            for (int k = 0; k < p.size(); k++) {
                if (k > 0) {
                    out.append(',');
                }
                out.append(BigDecimal.valueOf(p.get(k)).toPlainString());
            }
        }
        return out.toString();
    }

    /** The polygons the map draws for this placemark: direct children of it or of a MultiGeometry inside it. */
    private static void collectPolygons(Element parent, List<Element> out) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) {
                if ("Polygon".equals(e.getNodeName())) {
                    out.add(e);
                } else if (CONTAINERS.contains(e.getNodeName())) {
                    collectPolygons(e, out);
                }
            }
        }
    }

    private static Element child(Element parent, String name) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && name.equals(e.getNodeName())) {
                return e;
            }
        }
        return null;
    }

    private static Node firstGeometry(Element placemark) {
        for (Node n = placemark.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && GEOMETRIES.contains(e.getNodeName())) {
                return e;
            }
        }
        return null;
    }

    private static void setText(Document doc, Element placemark, String name, String text, Node after) {
        Element e = child(placemark, name);
        if (e == null) {
            e = doc.createElementNS(placemark.getNamespaceURI(), name);
            Node before = after != null ? after.getNextSibling() : placemark.getFirstChild();
            placemark.insertBefore(e, before);
        }
        e.setTextContent(text); // replaces CDATA and markup with plain, escaped text
    }

    private static void setData(Document doc, Element extended, String name, String value) {
        String ns = extended.getNamespaceURI();
        Element data = null;
        for (Node n = extended.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && "Data".equals(e.getNodeName()) && name.equals(e.getAttribute("name"))) {
                data = e;
                break;
            }
        }
        if (data == null) {
            data = doc.createElementNS(ns, "Data");
            data.setAttribute("name", name);
            extended.appendChild(data);
        }
        Element v = child(data, "value");
        if (v == null) {
            v = doc.createElementNS(ns, "value");
            data.appendChild(v);
        }
        v.setTextContent(value);
    }

    /** The JDK's parser, with document type declarations and external entities refused (no XXE). */
    private static DocumentBuilder builder() {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newDefaultInstance();
            f.setNamespaceAware(true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            DocumentBuilder builder = f.newDocumentBuilder();
            builder.setErrorHandler(null);
            return builder;
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException("The XML parser cannot be configured safely.", e);
        }
    }

    private static byte[] serialize(Document doc) {
        try {
            TransformerFactory factory = TransformerFactory.newDefaultInstance();
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
            Transformer t = factory.newTransformer();
            t.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            t.setOutputProperty(OutputKeys.METHOD, "xml");
            doc.setXmlStandalone(true);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            t.transform(new DOMSource(doc), new StreamResult(out));
            return out.toByteArray();
        } catch (TransformerException e) {
            throw new IllegalStateException("The updated KML file could not be written.", e);
        }
    }
}
