package com.kmlmap.service;

import com.kmlmap.dto.Bounds;
import com.kmlmap.entity.GeometryType;
import com.kmlmap.exception.InvalidKmlException;
import com.kmlmap.service.KmlCoordinates.PointReader;
import com.kmlmap.service.KmlCoordinates.PositionStats;
import com.kmlmap.service.KmlCoordinates.TextCapture;
import com.kmlmap.service.KmlCoordinates.TextSink;
import com.kmlmap.service.KmlCoordinates.TupleReader;
import org.springframework.stereotype.Component;

import javax.xml.XMLConstants;
import javax.xml.stream.Location;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads a KML file safely and summarises it: its placemarks with their names,
 * kinds and extents, and the data that could not be used.
 *
 * <p><b>Security.</b> A document type declaration ({@code <!DOCTYPE>}) is
 * refused, DTDs and external entities are never processed and nothing is ever
 * downloaded, so the parser is not open to XXE (XML external entity) attacks or
 * "billion laughs" entity bombs. The file is read as a stream, so even large
 * files need little memory, and very deep nesting is refused.</p>
 *
 * <p><b>Same result as the map.</b> The browser draws KML files with the
 * toGeoJSON library and then skips coordinates outside the valid range. This
 * class follows exactly the same rules, so the counts the server stores match
 * what the map shows. The relevant toGeoJSON rules:</p>
 * <ul>
 *   <li>features are the {@code <Placemark>} elements, in file order;</li>
 *   <li>name and description are the first {@code <name>} / {@code <description>} inside the placemark;</li>
 *   <li>geometries are the direct children of the placemark (or of a {@code <MultiGeometry>}):
 *       Point, LineString, LinearRing, Polygon, gx:Track;</li>
 *   <li>a geometry's coordinates are in its first {@code <coordinates>} element.</li>
 * </ul>
 */
@Component
public class KmlParser {

    /** Deeper nesting is refused (normal KML files use fewer than 20 levels). */
    static final int MAX_DEPTH = 200;
    static final int MAX_NAME_LENGTH = 255;
    static final int MAX_DESCRIPTION_LENGTH = 1_000;
    private static final int MAX_ATTRIBUTES = 200;
    private static final int MAX_ATTRIBUTE_LENGTH = 4_000;
    private static final int MAX_CAPTURED_TEXT = 20_000;
    private static final int MAX_TRACK_COORDINATE_TEXT = 1_000;
    private static final int MAX_ERROR_LENGTH = 300;
    private static final String NAMESPACE_ERROR = "http://www.w3.org/TR/1999/REC-xml-names-19990114#";

    /** The namespaces of the prefixes that KML files use. */
    private static final Map<String, String> KNOWN_NAMESPACES = Map.of(
            "gx", "http://www.google.com/kml/ext/2.2",
            "kml", "http://www.opengis.net/kml/2.2",
            "atom", "http://www.w3.org/2005/Atom",
            "xal", "urn:oasis:names:tc:ciq:xsdschema:xAL:2.0",
            "xsi", "http://www.w3.org/2001/XMLSchema-instance");

    /** Reads the KML file at {@code file}; see {@link #parse(InputStream, int)}. */
    public KmlSummary parse(Path file, int maxPlacemarks) throws IOException {
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file), 64 * 1024)) {
            return parse(in, maxPlacemarks);
        }
    }

    /**
     * Reads a KML document.
     *
     * @throws InvalidKmlException when the content is not usable KML (with a message for the user)
     */
    public KmlSummary parse(InputStream in, int maxPlacemarks) {
        XMLStreamReader reader = null;
        try {
            reader = newFactory().createXMLStreamReader(in);
            return new Walker(reader, maxPlacemarks, false).walk();
        } catch (XMLStreamException e) {
            throw new InvalidKmlException("INVALID_XML", "The file is not valid XML: " + describe(e));
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (XMLStreamException e) {
                    // Closing only releases the parser; the result has already been decided.
                }
            }
        }
    }

    /**
     * Reads the polygons of a KML file with all their coordinates, the attributes (ExtendedData) and the
     * altitude mode: one {@link LandShape} per placemark that contains at least one polygon. The rules for
     * coordinates and rings are those of {@link #parse}, so the land is exactly what the map draws.
     */
    public List<LandShape> parseLands(Path file, int maxPlacemarks) throws IOException {
        XMLStreamReader reader = null;
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file), 64 * 1024)) {
            reader = newFactory().createXMLStreamReader(in);
            Walker walker = new Walker(reader, maxPlacemarks, true);
            walker.walk();
            return walker.lands();
        } catch (XMLStreamException e) {
            throw new InvalidKmlException("INVALID_XML", "The file is not valid XML: " + describe(e));
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (XMLStreamException e) {
                    // Closing only releases the parser.
                }
            }
        }
    }

    private static XMLInputFactory newFactory() {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory(); // the JDK's own parser
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        factory.setProperty(XMLInputFactory.IS_COALESCING, false);
        return factory;
    }

    /** "The element type ... must be terminated ... (line 3, column 5)." plus a hint for common problems. */
    static String describe(XMLStreamException e) {
        String message = e.getMessage() == null ? "" : e.getMessage();
        int marker = message.indexOf("Message: ");
        if (marker >= 0) {
            message = message.substring(marker + "Message: ".length());
        }
        message = message.strip();
        String unboundPrefix = null;
        if (message.startsWith(NAMESPACE_ERROR)) {
            // The JDK reports namespace errors only as a key with arguments: "...#ElementPrefixUnbound?gx&gx:Track".
            String[] parts = message.substring(NAMESPACE_ERROR.length()).split("[?&]", -1);
            if ("ElementPrefixUnbound".equals(parts[0]) && parts.length >= 3) {
                unboundPrefix = parts[1];
                message = "The prefix \"" + shortName(parts[1]) + "\" of the element <" + shortName(parts[2])
                        + "> is not declared";
            } else if ("AttributePrefixUnbound".equals(parts[0]) && parts.length >= 4) {
                unboundPrefix = parts[3];
                message = "The prefix \"" + shortName(parts[3]) + "\" of the attribute \"" + shortName(parts[2])
                        + "\" on the element <" + shortName(parts[1]) + "> is not declared";
            } else {
                message = "XML namespace error (" + shortName(parts[0]) + ")";
            }
        }
        message = KmlText.name(message, MAX_ERROR_LENGTH);
        if (message == null) {
            message = "unknown problem";
        } else if (message.endsWith(".")) {
            message = message.substring(0, message.length() - 1);
        }
        Location location = e.getLocation();
        if (location != null && location.getLineNumber() > 0) {
            message += " (line " + location.getLineNumber() + ", column " + location.getColumnNumber() + ")";
        }
        message += ".";
        if (message.contains("UTF-8")) {
            message += " Save the file as UTF-8, or declare its real encoding in the first line, for example "
                    + "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?>.";
        } else if (unboundPrefix != null) {
            String namespace = KNOWN_NAMESPACES.get(unboundPrefix);
            message += namespace != null
                    ? " Declare it on the <kml> element: xmlns:" + unboundPrefix + "=\"" + namespace + "\"."
                    : " Declare it on the <kml> element with xmlns:" + shortName(unboundPrefix)
                            + "=\"...\" (the namespace address that the prefix stands for).";
        }
        return message;
    }

    /** Element and attribute names come from the file, so they are shortened before they appear in a message. */
    private static String shortName(String name) {
        String shortened = KmlText.name(name, 60);
        return shortened == null ? "" : shortened;
    }

    // ---------------------------------------------------------------------------------------------

    /** One pass through the document. */
    private static final class Walker {
        private final XMLStreamReader reader;
        private final int maxPlacemarks;
        private final ArrayDeque<Frame> stack = new ArrayDeque<>();
        private final List<TextSink> activeSinks = new ArrayList<>();
        private final List<PlacemarkBuilder> placemarks = new ArrayList<>();
        private final List<PlacemarkBuilder> openPlacemarks = new ArrayList<>();
        private final Counters counters = new Counters();
        private TextCapture documentName;
        private boolean documentNameTaken;
        private int groundOverlays;
        private int networkLinks;
        /** True when the coordinates and attributes of polygons are kept (parseLands). */
        private final boolean keepPolygons;

        Walker(XMLStreamReader reader, int maxPlacemarks, boolean keepPolygons) {
            this.keepPolygons = keepPolygons;
            this.reader = reader;
            this.maxPlacemarks = maxPlacemarks;
        }

        KmlSummary walk() throws XMLStreamException {
            while (reader.hasNext()) {
                switch (reader.next()) {
                    case XMLStreamConstants.DTD -> throw new InvalidKmlException("UNSAFE_KML",
                            "The file contains a document type declaration (<!DOCTYPE ...>). KML files never need one, "
                                    + "and it is refused for security reasons because it can be used for "
                                    + "XML external entity (XXE) attacks.");
                    case XMLStreamConstants.START_ELEMENT -> startElement();
                    case XMLStreamConstants.END_ELEMENT -> endElement();
                    case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE -> text();
                    default -> {
                        // comments and processing instructions carry no map data
                    }
                }
            }
            return summarize();
        }

        private void startElement() {
            if (stack.size() >= MAX_DEPTH) {
                throw new InvalidKmlException("INVALID_KML",
                        "The file is nested more than " + MAX_DEPTH + " levels deep, which is not supported.");
            }
            String local = reader.getLocalName();
            String prefix = reader.getPrefix();
            String qname = prefix == null || prefix.isEmpty() ? local : prefix + ":" + local;
            Frame parent = stack.peek();
            Frame frame = new Frame(qname, local);
            if (parent == null) {
                if (!"kml".equals(local)) {
                    throw new InvalidKmlException("NOT_KML", "The file is XML but not KML: its main element is <"
                            + shortName(qname) + "> instead of <kml>.");
                }
            } else {
                frame.inShape = parent.shape != null ? parent.shape : parent.inShape;
                frame.inRing = parent.ring != null ? parent.ring : parent.inRing;
            }

            switch (qname) {
                case "Placemark" -> startPlacemark(frame);
                case "GroundOverlay" -> groundOverlays++;
                case "NetworkLink" -> networkLinks++;
                case "name", "description" -> startNameOrDescription(frame, parent);
                default -> {
                    // other elements matter only inside geometries (below)
                }
            }
            if (parent != null && parent.container != null) {
                startGeometry(frame, parent.container);
            }
            if (frame.shape == null && frame.inShape != null) {
                startInsideGeometry(frame);
            }
            if (keepPolygons && parent != null && !openPlacemarks.isEmpty()) {
                startAttribute(frame, parent);
            }
            stack.push(frame);
        }

        /** ExtendedData ({@code <Data name><value>} and {@code <SimpleData name>}) and a polygon's altitudeMode. */
        private void startAttribute(Frame frame, Frame parent) {
            PlacemarkBuilder placemark = openPlacemarks.get(openPlacemarks.size() - 1);
            String name = null;
            switch (frame.localName) {
                case "Data" -> frame.attributeName = reader.getAttributeValue(null, "name");
                case "SimpleData" -> name = reader.getAttributeValue(null, "name");
                case "value" -> name = parent.attributeName;
                case "altitudeMode" -> {
                    if (frame.inShape instanceof PolygonShape && placemark.altitudeMode == null) {
                        TextCapture capture = new TextCapture(60);
                        addSink(frame, capture);
                        frame.onEnd = () -> placemark.altitudeMode = KmlText.name(capture.value(), 40);
                    }
                }
                default -> {
                    // not an attribute
                }
            }
            if (name != null && placemark.attributes.size() < MAX_ATTRIBUTES) {
                String key = KmlText.name(name, MAX_NAME_LENGTH);
                TextCapture capture = new TextCapture(MAX_ATTRIBUTE_LENGTH);
                addSink(frame, capture);
                frame.onEnd = () -> placemark.attributes.putIfAbsent(key == null ? "(no name)" : key,
                        capture.value().strip());
            }
        }

        /** The placemarks that contain polygons, with their coordinates. */
        List<LandShape> lands() {
            List<LandShape> lands = new ArrayList<>();
            for (PlacemarkBuilder placemark : placemarks) {
                LandShape land = placemark.buildLand();
                if (land != null) {
                    lands.add(land);
                }
            }
            return lands;
        }

        private void endElement() {
            Frame frame = stack.pop();
            for (int i = 0; i < frame.sinkCount; i++) {
                activeSinks.remove(activeSinks.size() - 1);
            }
            if (frame.onEnd != null) {
                frame.onEnd.run();
            }
            if (frame.shape != null) {
                frame.shape.finish(counters);
            }
            if (frame.placemark != null) {
                openPlacemarks.remove(openPlacemarks.size() - 1);
            }
        }

        private void text() {
            if (activeSinks.isEmpty()) {
                return;
            }
            char[] chars = reader.getTextCharacters();
            int start = reader.getTextStart();
            int length = reader.getTextLength();
            for (TextSink sink : activeSinks) {
                sink.text(chars, start, length);
            }
        }

        private void startPlacemark(Frame frame) {
            if (placemarks.size() >= maxPlacemarks) {
                throw new InvalidKmlException("TOO_MANY_PLACEMARKS", "The file contains more than " + maxPlacemarks
                        + " placemarks, which is more than this application can show safely. "
                        + "Split it into smaller files.");
            }
            PlacemarkBuilder placemark = new PlacemarkBuilder(placemarks.size());
            placemarks.add(placemark);
            openPlacemarks.add(placemark);
            frame.placemark = placemark;
            frame.container = placemark;
        }

        /** The first name/description inside each open placemark, and the document's own name. */
        private void startNameOrDescription(Frame frame, Frame parent) {
            TextCapture capture = null;
            for (PlacemarkBuilder placemark : openPlacemarks) {
                if (placemark.claim(frame.qname)) {
                    if (capture == null) {
                        capture = new TextCapture(MAX_CAPTURED_TEXT);
                    }
                    placemark.set(frame.qname, capture);
                }
            }
            if ("name".equals(frame.qname) && !documentNameTaken && parent != null && "Document".equals(parent.qname)) {
                documentNameTaken = true;
                if (capture == null) {
                    capture = new TextCapture(MAX_CAPTURED_TEXT);
                }
                documentName = capture;
            }
            if (capture != null) {
                addSink(frame, capture);
            }
        }

        /** Direct children of a placemark or a MultiGeometry can be geometries. */
        private void startGeometry(Frame frame, PlacemarkBuilder owner) {
            switch (frame.qname) {
                case "MultiGeometry", "MultiTrack", "gx:MultiTrack" -> frame.container = owner;
                case "Point" -> frame.shape = owner.add(new PointShape());
                case "LineString", "LinearRing" -> frame.shape = owner.add(new LineShape());
                case "Polygon" -> frame.shape = owner.add(new PolygonShape(keepPolygons));
                case "Track", "gx:Track" -> frame.shape = owner.add(new TrackShape());
                default -> {
                    // not a geometry
                }
            }
        }

        /** Coordinates, polygon rings and track points inside a geometry. */
        private void startInsideGeometry(Frame frame) {
            switch (frame.inShape) {
                case PolygonShape polygon -> {
                    if ("LinearRing".equals(frame.qname)) {
                        frame.ring = polygon.newRing();
                    } else if ("coordinates".equals(frame.qname) && frame.inRing != null
                            && frame.inRing.claimCoordinates()) {
                        TupleReader tuples = new TupleReader(frame.inRing.stats);
                        addSink(frame, tuples);
                        frame.onEnd = tuples::finish;
                    }
                }
                case PointShape point -> {
                    if ("coordinates".equals(frame.qname) && point.reader == null) {
                        point.reader = new PointReader();
                        addSink(frame, point.reader);
                    }
                }
                case LineShape line -> {
                    if ("coordinates".equals(frame.qname) && line.claimCoordinates()) {
                        TupleReader tuples = new TupleReader(line.stats);
                        addSink(frame, tuples);
                        frame.onEnd = tuples::finish;
                    }
                }
                case TrackShape track -> {
                    if ("coord".equals(frame.localName)) {
                        TextCapture capture = new TextCapture(MAX_TRACK_COORDINATE_TEXT);
                        boolean unprefixed = "coord".equals(frame.qname);
                        addSink(frame, capture);
                        frame.onEnd = () -> track.add(capture.value(), unprefixed);
                    }
                }
            }
        }

        private void addSink(Frame frame, TextSink sink) {
            activeSinks.add(sink);
            frame.sinkCount++;
        }

        private KmlSummary summarize() {
            if (placemarks.isEmpty()) {
                throw new InvalidKmlException("NO_PLACEMARKS", "The file contains no placemarks, so there is "
                        + "nothing to show on the map." + unsupportedContentNote());
            }
            List<KmlFeatureSummary> features = new ArrayList<>(placemarks.size());
            int points = 0;
            int lines = 0;
            int polygons = 0;
            int mixed = 0;
            int noLocation = 0;
            Bounds bounds = null;
            for (PlacemarkBuilder placemark : placemarks) {
                KmlFeatureSummary feature = placemark.build();
                features.add(feature);
                switch (feature.geometryType()) {
                    case POINT -> points++;
                    case LINE -> lines++;
                    case POLYGON -> polygons++;
                    case MIXED -> mixed++;
                    case NONE -> noLocation++;
                }
                bounds = bounds == null ? feature.bounds() : bounds.union(feature.bounds());
            }
            if (noLocation == placemarks.size()) {
                throw new InvalidKmlException("NO_VALID_COORDINATES", "None of the " + plural(placemarks.size(),
                        "placemark", "placemarks") + " in the file has usable coordinates, so there is nothing "
                        + "to show on the map.");
            }
            String docName = documentName == null ? null : KmlText.name(documentName.value(), MAX_NAME_LENGTH);
            return new KmlSummary(docName, List.copyOf(features), points, lines, polygons, mixed, noLocation,
                    counters.invalidCoordinates, counters.skippedShapes, counters.skippedRings,
                    groundOverlays, networkLinks, bounds, warnings(noLocation));
        }

        private String unsupportedContentNote() {
            List<String> parts = new ArrayList<>();
            if (groundOverlays > 0) {
                parts.add(plural(groundOverlays, "ground overlay image", "ground overlay images"));
            }
            if (networkLinks > 0) {
                parts.add(plural(networkLinks, "network link", "network links"));
            }
            return parts.isEmpty() ? "" : " It only contains " + String.join(" and ", parts) + ", which are not supported.";
        }

        private List<String> warnings(int noLocation) {
            List<String> warnings = new ArrayList<>();
            if (counters.invalidCoordinates > 0) {
                warnings.add(plural(counters.invalidCoordinates, "coordinate", "coordinates")
                        + " could not be used (unreadable, or longitude/latitude outside the valid range) and "
                        + (counters.invalidCoordinates == 1 ? "was" : "were") + " skipped.");
            }
            if (counters.skippedShapes > 0) {
                warnings.add(plural(counters.skippedShapes, "shape", "shapes")
                        + " could not be drawn because too few usable coordinates remained.");
            }
            if (counters.skippedRings > 0) {
                warnings.add(plural(counters.skippedRings, "polygon ring", "polygon rings")
                        + " (for example a hole) could not be drawn because too few usable coordinates remained.");
            }
            if (noLocation > 0) {
                warnings.add(plural(noLocation, "placemark has", "placemarks have")
                        + " no usable location and " + (noLocation == 1 ? "is" : "are") + " not shown on the map.");
            }
            if (groundOverlays > 0) {
                warnings.add(plural(groundOverlays, "ground overlay image is", "ground overlay images are")
                        + " not supported and not shown.");
            }
            if (networkLinks > 0) {
                warnings.add(plural(networkLinks, "network link to another file is", "network links to other files are")
                        + " not followed; only the content of this file is shown.");
            }
            return List.copyOf(warnings);
        }
    }

    static String plural(int count, String singular, String plural) {
        return count + " " + (count == 1 ? singular : plural);
    }

    /** One open XML element. */
    private static final class Frame {
        final String qname;
        final String localName;
        PlacemarkBuilder placemark;
        /** Set when the direct children of this element may be geometries of this placemark. */
        PlacemarkBuilder container;
        Shape shape;
        Shape inShape;
        Ring ring;
        Ring inRing;
        int sinkCount;
        Runnable onEnd;
        /** The name of a {@code <Data>} element. */
        String attributeName;

        Frame(String qname, String localName) {
            this.qname = qname;
            this.localName = localName;
        }
    }

    private static final class Counters {
        int invalidCoordinates;
        int skippedShapes;
        int skippedRings;
    }

    /** Collects one placemark while it is being read. */
    private static final class PlacemarkBuilder {
        private final int index;
        private final List<Shape> shapes = new ArrayList<>(1);
        private TextCapture name;
        private TextCapture description;
        private boolean nameClaimed;
        private boolean descriptionClaimed;
        final Map<String, String> attributes = new LinkedHashMap<>();
        String altitudeMode;

        PlacemarkBuilder(int index) {
            this.index = index;
        }

        /** True for the first name (or description) element met inside this placemark. */
        boolean claim(String qname) {
            if ("name".equals(qname)) {
                boolean first = !nameClaimed;
                nameClaimed = true;
                return first;
            }
            boolean first = !descriptionClaimed;
            descriptionClaimed = true;
            return first;
        }

        void set(String qname, TextCapture capture) {
            if ("name".equals(qname)) {
                name = capture;
            } else {
                description = capture;
            }
        }

        <S extends Shape> S add(S shape) {
            shapes.add(shape);
            return shape;
        }

        LandShape buildLand() {
            List<LandShape.Section> sections = new ArrayList<>();
            int skipped = 0;
            for (Shape shape : shapes) {
                if (shape instanceof PolygonShape polygon) {
                    for (Ring ring : polygon.rings) {
                        skipped += ring.stats.invalid;
                    }
                    if (polygon.drawn) {
                        sections.add(polygon.section());
                    }
                }
            }
            return sections.isEmpty() ? null : new LandShape(index,
                    name == null ? null : KmlText.name(name.value(), MAX_NAME_LENGTH),
                    description == null ? null : KmlText.plainText(description.value(), MAX_DESCRIPTION_LENGTH),
                    altitudeMode, attributes, sections, skipped);
        }

        KmlFeatureSummary build() {
            Set<GeometryType> kinds = EnumSet.noneOf(GeometryType.class);
            Bounds bounds = null;
            int parts = 0;
            int coordinates = 0;
            double[] firstPoint = null;
            for (Shape shape : shapes) {
                if (!shape.drawn) {
                    continue;
                }
                parts++;
                coordinates += shape.usable;
                kinds.add(shape.kind);
                bounds = bounds == null ? shape.bounds : bounds.union(shape.bounds);
                if (shape.kind == GeometryType.POINT && firstPoint == null) {
                    firstPoint = shape.point;
                }
            }
            GeometryType type = kinds.isEmpty() ? GeometryType.NONE
                    : kinds.size() == 1 ? kinds.iterator().next() : GeometryType.MIXED;
            Double latitude = null;
            Double longitude = null;
            if (type == GeometryType.POINT && parts == 1 && firstPoint != null) {
                longitude = firstPoint[0];
                latitude = firstPoint[1];
            } else if (bounds != null) {
                longitude = bounds.centerLongitude();
                latitude = bounds.centerLatitude();
            }
            return new KmlFeatureSummary(index,
                    name == null ? null : KmlText.name(name.value(), MAX_NAME_LENGTH),
                    description == null ? null : KmlText.plainText(description.value(), MAX_DESCRIPTION_LENGTH),
                    type, parts, coordinates, bounds, latitude, longitude);
        }
    }

    /** A geometry of a placemark; after finish() it knows whether the map draws it. */
    private abstract static sealed class Shape permits PointShape, LineShape, PolygonShape, TrackShape {
        boolean drawn;
        GeometryType kind;
        int usable;
        Bounds bounds;
        double[] point;

        abstract void finish(Counters counters);
    }

    /** {@code <Point>}: one coordinate. */
    private static final class PointShape extends Shape {
        PointReader reader;

        @Override
        void finish(Counters counters) {
            kind = GeometryType.POINT;
            double[] values = reader == null ? new double[0] : reader.finish();
            if (values.length >= 2 && KmlCoordinates.isUsable(values[0], values[1])) {
                drawn = true;
                usable = 1;
                point = values;
                bounds = new Bounds(values[0], values[1], values[0], values[1]);
            } else {
                if (reader != null && reader.sawText()) {
                    counters.invalidCoordinates++;
                }
                counters.skippedShapes++;
            }
        }
    }

    /** {@code <LineString>} or a {@code <LinearRing>} outside a polygon: drawn with 2 or more coordinates. */
    private static final class LineShape extends Shape {
        final PositionStats stats = new PositionStats();
        private boolean coordinatesClaimed;

        boolean claimCoordinates() {
            boolean first = !coordinatesClaimed;
            coordinatesClaimed = true;
            return first;
        }

        @Override
        void finish(Counters counters) {
            kind = GeometryType.LINE;
            counters.invalidCoordinates += stats.invalid;
            if (stats.usable >= 2) {
                drawn = true;
                usable = stats.usable;
                bounds = stats.bounds();
            } else {
                counters.skippedShapes++;
            }
        }
    }

    /** One {@code <LinearRing>} of a polygon. */
    private static final class Ring {
        final PositionStats stats = new PositionStats();
        private boolean coordinatesClaimed;

        boolean claimCoordinates() {
            boolean first = !coordinatesClaimed;
            coordinatesClaimed = true;
            return first;
        }

        /** toGeoJSON keeps a ring that has at least 4 coordinates once it is closed. */
        boolean keptByToGeoJson() {
            return stats.entries > 0 && stats.entries + (stats.entriesClosed() ? 0 : 1) >= 4;
        }

        /** The map keeps it when that is still true after removing coordinates outside the valid range. */
        boolean drawable() {
            return stats.usable > 0 && stats.usable + (stats.usableClosed() ? 0 : 1) >= 4;
        }
    }

    /** {@code <Polygon>}: the first kept ring is the outline, the others are holes. */
    private static final class PolygonShape extends Shape {
        private final List<Ring> rings = new ArrayList<>(1);
        private final boolean keep;

        PolygonShape(boolean keep) {
            this.keep = keep;
        }

        /** The kept rings (outline first), without the repeated last coordinate. */
        LandShape.Section section() {
            List<LandShape.Ring> kept = new ArrayList<>(rings.size());
            for (Ring ring : rings) {
                if (ring.keptByToGeoJson() && ring.drawable()) {
                    List<double[]> points = ring.stats.kept;
                    double[] first = points.get(0);
                    double[] last = points.get(points.size() - 1);
                    boolean closed = first[0] == last[0] && first[1] == last[1];
                    kept.add(new LandShape.Ring(closed ? points.subList(0, points.size() - 1) : points, closed));
                }
            }
            return new LandShape.Section(kept);
        }

        Ring newRing() {
            Ring ring = new Ring();
            if (keep) {
                ring.stats.kept = new ArrayList<>();
            }
            rings.add(ring);
            return ring;
        }

        @Override
        void finish(Counters counters) {
            kind = GeometryType.POLYGON;
            Ring outline = null;
            for (Ring ring : rings) {
                counters.invalidCoordinates += ring.stats.invalid;
                if (outline == null && ring.keptByToGeoJson()) {
                    outline = ring;
                }
            }
            if (outline == null || !outline.drawable()) {
                counters.skippedShapes++;
                return;
            }
            drawn = true;
            for (Ring ring : rings) {
                if (ring.keptByToGeoJson() && ring.drawable()) {
                    usable += ring.stats.usable;
                    bounds = bounds == null ? ring.stats.bounds() : bounds.union(ring.stats.bounds());
                } else {
                    counters.skippedRings++;
                }
            }
        }
    }

    /** {@code <gx:Track>}: one point per {@code <gx:coord>}; a line from 2 points. */
    private static final class TrackShape extends Shape {
        private final PositionStats anyPrefix = new PositionStats();
        private final PositionStats unprefixed = new PositionStats();

        void add(String text, boolean isUnprefixed) {
            double[] values = KmlCoordinates.parseTrackCoordinate(text);
            anyPrefix.trackEntry(values);
            if (isUnprefixed) {
                unprefixed.trackEntry(values);
            }
        }

        @Override
        void finish(Counters counters) {
            // toGeoJSON uses the <coord> elements without prefix if there are any, otherwise all of them.
            PositionStats stats = unprefixed.entries > 0 ? unprefixed : anyPrefix;
            counters.invalidCoordinates += stats.invalid;
            kind = stats.entries == 1 ? GeometryType.POINT : GeometryType.LINE;
            boolean enough = stats.entries == 1 ? stats.usable == 1 : stats.usable >= 2;
            if (stats.entries == 0 || !enough) {
                counters.skippedShapes++;
                return;
            }
            drawn = true;
            usable = stats.usable;
            bounds = stats.bounds();
            if (kind == GeometryType.POINT) {
                point = stats.firstUsable();
            }
        }
    }
}
