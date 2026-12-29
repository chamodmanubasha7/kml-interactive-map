package com.kmlmap.platform.exchange;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.Polygon;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** Writes features as a KML 2.2 document. Coordinates are written with all their digits. */
public final class KmlBuilder {

    private final XMLStreamWriter w;

    private KmlBuilder(XMLStreamWriter w) {
        this.w = w;
    }

    static byte[] write(String documentName, String note, List<Imported.Feature> features) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            XMLStreamWriter w = XMLOutputFactory.newFactory().createXMLStreamWriter(out, StandardCharsets.UTF_8.name());
            KmlBuilder b = new KmlBuilder(w);
            w.writeStartDocument("UTF-8", "1.0");
            w.writeStartElement("kml");
            w.writeDefaultNamespace("http://www.opengis.net/kml/2.2");
            w.writeStartElement("Document");
            b.element("name", documentName);
            b.element("description", note);
            for (Imported.Feature f : features) {
                w.writeStartElement("Placemark");
                b.element("name", f.name());
                b.element("description", f.description());
                if (!f.attributes().isEmpty()) {
                    w.writeStartElement("ExtendedData");
                    for (Map.Entry<String, String> a : f.attributes().entrySet()) {
                        if (a.getValue() != null) {
                            w.writeStartElement("Data");
                            w.writeAttribute("name", clean(a.getKey()));
                            w.writeStartElement("value");
                            w.writeCharacters(clean(a.getValue()));
                            w.writeEndElement();
                            w.writeEndElement();
                        }
                    }
                    w.writeEndElement();
                }
                b.geometry(f.geometry());
                w.writeEndElement();
            }
            w.writeEndElement();
            w.writeEndElement();
            w.writeEndDocument();
            w.close();
        } catch (XMLStreamException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    private void element(String name, String text) throws XMLStreamException {
        if (text != null && !text.isBlank()) {
            w.writeStartElement(name);
            w.writeCharacters(clean(text));
            w.writeEndElement();
        }
    }

    private void geometry(Geometry g) throws XMLStreamException {
        switch (g) {
            case Point p -> {
                w.writeStartElement("Point");
                coordinates(p.getCoordinates());
                w.writeEndElement();
            }
            case LineString l -> {
                w.writeStartElement("LineString");
                coordinates(l.getCoordinates());
                w.writeEndElement();
            }
            case Polygon p -> {
                w.writeStartElement("Polygon");
                if (Double.isFinite(p.getCoordinate().getZ())) {
                    element("altitudeMode", "absolute");
                }
                ring("outerBoundaryIs", p.getExteriorRing());
                for (int i = 0; i < p.getNumInteriorRing(); i++) {
                    ring("innerBoundaryIs", p.getInteriorRingN(i));
                }
                w.writeEndElement();
            }
            case GeometryCollection c -> {
                w.writeStartElement("MultiGeometry");
                for (int i = 0; i < c.getNumGeometries(); i++) {
                    geometry(c.getGeometryN(i));
                }
                w.writeEndElement();
            }
            default -> throw new IllegalArgumentException(g.getGeometryType());
        }
    }

    private void ring(String name, LineString ring) throws XMLStreamException {
        w.writeStartElement(name);
        w.writeStartElement("LinearRing");
        coordinates(ring.getCoordinates());
        w.writeEndElement();
        w.writeEndElement();
    }

    private void coordinates(Coordinate[] list) throws XMLStreamException {
        StringBuilder s = new StringBuilder();
        for (Coordinate c : list) {
            s.append(s.isEmpty() ? "" : " ").append(number(c.x)).append(',').append(number(c.y));
            if (Double.isFinite(c.getZ())) {
                s.append(',').append(number(c.getZ()));
            }
        }
        w.writeStartElement("coordinates");
        w.writeCharacters(s.toString());
        w.writeEndElement();
    }

    static String number(double v) {
        String s = BigDecimal.valueOf(v).toPlainString();
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    /** Without the characters XML does not allow. */
    static String clean(String s) {
        return s.replaceAll("[^\\t\\n\\r\\x20-\\uD7FF\\uE000-\\uFFFD\\x{10000}-\\x{10FFFF}]", "");
    }
}
