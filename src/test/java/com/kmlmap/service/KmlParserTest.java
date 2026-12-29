package com.kmlmap.service;

import com.kmlmap.dto.Bounds;
import com.kmlmap.exception.InvalidKmlException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static com.kmlmap.entity.GeometryType.LINE;
import static com.kmlmap.entity.GeometryType.MIXED;
import static com.kmlmap.entity.GeometryType.NONE;
import static com.kmlmap.entity.GeometryType.POINT;
import static com.kmlmap.entity.GeometryType.POLYGON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class KmlParserTest {

    private static final String KML_START = "<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document>";
    private static final String KML_END = "</Document></kml>";

    private final KmlParser parser = new KmlParser();

    private KmlSummary parse(String resource, int maxPlacemarks) {
        try (InputStream in = getClass().getResourceAsStream("/kml/" + resource)) {
            assertThat(in).as("test file %s", resource).isNotNull();
            return parser.parse(in, maxPlacemarks);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private KmlSummary parse(String resource) {
        return parse(resource, 100_000);
    }

    private KmlSummary parseBytes(byte[] content) {
        return parser.parse(new ByteArrayInputStream(content), 100_000);
    }

    private InvalidKmlException refusal(String resource) {
        return assertThrows(InvalidKmlException.class, () -> parse(resource));
    }

    private InvalidKmlException refusalOf(byte[] content) {
        return assertThrows(InvalidKmlException.class, () -> parseBytes(content));
    }

    @Test
    void readsPointsPolygonsNamesAndDescriptions() {
        KmlSummary summary = parse("world-landmarks.kml");

        assertThat(summary.documentName()).isEqualTo("World Landmarks");
        assertThat(summary.featureCount()).isEqualTo(10);
        assertThat(summary.pointCount()).isEqualTo(8);
        assertThat(summary.polygonCount()).isEqualTo(2);
        assertThat(summary.lineCount()).isZero();
        assertThat(summary.mixedCount()).isZero();
        assertThat(summary.noLocationCount()).isZero();
        assertThat(summary.warnings()).isEmpty();
        assertThat(summary.bounds()).isEqualTo(new Bounds(-74.0445004, -33.8567844, 151.2152967, 51.5194133));

        KmlFeatureSummary eiffel = summary.features().get(0);
        assertThat(eiffel.index()).isZero();
        assertThat(eiffel.name()).isEqualTo("Eiffel Tower");
        assertThat(eiffel.geometryType()).isEqualTo(POINT);
        assertThat(eiffel.longitude()).isEqualTo(2.2944813);
        assertThat(eiffel.latitude()).isEqualTo(48.8583701);
        assertThat(eiffel.description()).isEqualTo("Wrought-iron lattice tower on the Champ de Mars, Paris. Wikipedia");

        KmlFeatureSummary centralPark = summary.features().get(8);
        assertThat(centralPark.index()).isEqualTo(8);
        assertThat(centralPark.name()).isEqualTo("Central Park");
        assertThat(centralPark.geometryType()).isEqualTo(POLYGON);
        assertThat(centralPark.coordinateCount()).isEqualTo(5);
        assertThat(centralPark.bounds()).isEqualTo(new Bounds(-73.9812, 40.7644, -73.9495, 40.8006));
    }

    @Test
    void readsLinesTracksHolesAndMultiGeometries() {
        KmlSummary summary = parse("routes-and-areas.kml");

        assertThat(summary.documentName()).isEqualTo("Routes and Areas");
        assertThat(summary.features()).extracting(KmlFeatureSummary::name).containsExactly(
                "Colombo to Kandy (A1)", "Thames walk (GPS track)", "Galle Fort", "Harbour zone with beacon");
        assertThat(summary.features()).extracting(KmlFeatureSummary::geometryType)
                .containsExactly(LINE, LINE, POLYGON, MIXED);
        assertThat(summary.lineCount()).isEqualTo(2);
        assertThat(summary.polygonCount()).isEqualTo(1);
        assertThat(summary.mixedCount()).isEqualTo(1);
        assertThat(summary.warnings()).isEmpty();
        assertThat(summary.features().get(0).coordinateCount()).isEqualTo(8);
        assertThat(summary.features().get(1).coordinateCount()).isEqualTo(4);   // gx:Track with 4 gx:coord
        assertThat(summary.features().get(2).coordinateCount()).isEqualTo(11);  // outline 6 + hole 5
        assertThat(summary.features().get(3).partCount()).isEqualTo(2);         // polygon + point
    }

    @Test
    void skipsAndReportsUnusableCoordinates() {
        KmlSummary summary = parse("bad-coordinates.kml");

        assertThat(summary.featureCount()).isEqualTo(7);
        assertThat(summary.features()).extracting(KmlFeatureSummary::geometryType)
                .containsExactly(POINT, NONE, NONE, NONE, LINE, POLYGON, NONE);
        assertThat(summary.invalidCoordinates()).isEqualTo(10);
        assertThat(summary.skippedShapes()).isEqualTo(3);
        assertThat(summary.skippedRings()).isEqualTo(1);
        assertThat(summary.noLocationCount()).isEqualTo(4);
        assertThat(summary.features().get(4).coordinateCount()).isEqualTo(3);
        assertThat(summary.features().get(5).coordinateCount()).isEqualTo(6);
        assertThat(summary.features().get(6).description()).isEqualTo("Only a name and a description.");
        assertThat(summary.warnings()).containsExactly(
                "10 coordinates could not be used (unreadable, or longitude/latitude outside the valid range) "
                        + "and were skipped.",
                "3 shapes could not be drawn because too few usable coordinates remained.",
                "1 polygon ring (for example a hole) could not be drawn because too few usable coordinates remained.",
                "4 placemarks have no usable location and are not shown on the map.");
    }

    @Test
    void refusesExternalEntities() {
        InvalidKmlException e = refusal("xxe.kml");
        assertThat(e.getCode()).isEqualTo("UNSAFE_KML");
        assertThat(e.getMessage()).contains("DOCTYPE").doesNotContain("root:");
    }

    @Test
    void refusesEntityBombsQuickly() {
        InvalidKmlException e = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> refusal("billion-laughs.kml"));
        assertThat(e.getCode()).isEqualTo("UNSAFE_KML");
    }

    @Test
    void refusesBrokenXmlWithTheLineNumber() {
        InvalidKmlException e = refusal("broken.kml");
        assertThat(e.getCode()).isEqualTo("INVALID_XML");
        assertThat(e.getMessage()).contains("Placemark").contains("line 8");
    }

    @Test
    void refusesXmlThatIsNotKml() {
        InvalidKmlException e = refusal("not-kml.kml");
        assertThat(e.getCode()).isEqualTo("NOT_KML");
        assertThat(e.getMessage()).contains("<gpx>");
    }

    @Test
    void refusesKmlWithoutPlacemarks() {
        assertThat(refusal("no-placemarks.kml").getCode()).isEqualTo("NO_PLACEMARKS");
    }

    @Test
    void explainsUndeclaredPrefixes() {
        InvalidKmlException e = refusal("unbound-prefix.kml");
        assertThat(e.getCode()).isEqualTo("INVALID_XML");
        assertThat(e.getMessage())
                .isEqualTo("The file is not valid XML: The prefix \"gx\" of the element <gx:Track> is not declared "
                        + "(line 7, column 17). Declare it on the <kml> element: "
                        + "xmlns:gx=\"http://www.google.com/kml/ext/2.2\".");
    }

    @Test
    void explainsUndeclaredAttributePrefixes() {
        String kml = "<kml xmlns=\"http://www.opengis.net/kml/2.2\" xsi:schemaLocation=\"x\"><Document><Placemark>"
                + "<Point><coordinates>80.7597806,7.9569581</coordinates></Point></Placemark>" + KML_END;
        InvalidKmlException e = refusalOf(kml.getBytes(StandardCharsets.UTF_8));
        assertThat(e.getCode()).isEqualTo("INVALID_XML");
        assertThat(e.getMessage())
                .contains("The prefix \"xsi\" of the attribute \"xsi:schemaLocation\" on the element <kml>")
                .contains("xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"")
                .doesNotContain("REC-xml-names");
    }

    @Test
    void refusesExternalDtdsWithoutDownloadingThem() {
        // Port 1 on this machine: a download attempt would fail with a connection error, not UNSAFE_KML.
        String kml = "<?xml version=\"1.0\"?><!DOCTYPE kml SYSTEM \"http://127.0.0.1:1/evil.dtd\">" + KML_START
                + "<Placemark><Point><coordinates>80.7597806,7.9569581</coordinates></Point></Placemark>" + KML_END;
        assertThat(refusalOf(kml.getBytes(StandardCharsets.UTF_8)).getCode()).isEqualTo("UNSAFE_KML");
    }

    @Test
    void shortensNamesFromTheFileInMessages() {
        InvalidKmlException notKml = refusalOf(("<" + "x".repeat(500) + "/>").getBytes(StandardCharsets.UTF_8));
        assertThat(notKml.getCode()).isEqualTo("NOT_KML");
        assertThat(notKml.getMessage()).hasSizeLessThan(200).contains("…");

        // The XML parser itself refuses names longer than 1000 characters; its message is shortened as well.
        InvalidKmlException tooLong = refusalOf(("<" + "x".repeat(5_000) + "/>").getBytes(StandardCharsets.UTF_8));
        assertThat(tooLong.getCode()).isEqualTo("INVALID_XML");
        assertThat(tooLong.getMessage()).hasSizeLessThan(400);
    }

    @Test
    void refusesMorePlacemarksThanAllowed() {
        InvalidKmlException e = assertThrows(InvalidKmlException.class, () -> parse("world-landmarks.kml", 5));
        assertThat(e.getCode()).isEqualTo("TOO_MANY_PLACEMARKS");
    }

    @Test
    void refusesEmptyInput() {
        assertThat(refusalOf(new byte[0]).getCode()).isEqualTo("INVALID_XML");
    }

    @Test
    void refusesFilesWhereNoPlacemarkHasCoordinates() {
        String kml = KML_START + "<Placemark><name>Sigiriya</name><address>Sigiriya, Sri Lanka</address></Placemark>"
                + KML_END;
        assertThat(refusalOf(kml.getBytes(StandardCharsets.UTF_8)).getCode()).isEqualTo("NO_VALID_COORDINATES");
    }

    @Test
    void refusesVeryDeepNesting() {
        String kml = KML_START + "<Folder>".repeat(250)
                + "<Placemark><Point><coordinates>80.7597806,7.9569581</coordinates></Point></Placemark>"
                + "</Folder>".repeat(250) + KML_END;
        assertThat(refusalOf(kml.getBytes(StandardCharsets.UTF_8)).getCode()).isEqualTo("INVALID_KML");
    }

    @Test
    void readsTheDeclaredEncoding() {
        String kml = "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?>" + KML_START
                + "<Placemark><name>Champs-Élysées</name><Point><coordinates>2.3075,48.8698</coordinates></Point>"
                + "</Placemark>" + KML_END;
        KmlSummary summary = parseBytes(kml.getBytes(StandardCharsets.ISO_8859_1));
        assertThat(summary.features().get(0).name()).isEqualTo("Champs-Élysées");
    }

    @Test
    void explainsAWrongEncoding() {
        String kml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" + KML_START
                + "<Placemark><name>Champs-Élysées</name><Point><coordinates>2.3075,48.8698</coordinates></Point>"
                + "</Placemark>" + KML_END;
        InvalidKmlException e = refusalOf(kml.getBytes(StandardCharsets.ISO_8859_1));
        assertThat(e.getCode()).isEqualTo("INVALID_XML");
        assertThat(e.getMessage()).contains("Save the file as UTF-8");
    }

    @Test
    void acceptsAUtf8ByteOrderMark() {
        byte[] body = (KML_START + "<Placemark><name>Sigiriya</name><Point><coordinates>80.7597806,7.9569581"
                + "</coordinates></Point></Placemark>" + KML_END).getBytes(StandardCharsets.UTF_8);
        byte[] withBom = new byte[body.length + 3];
        withBom[0] = (byte) 0xEF;
        withBom[1] = (byte) 0xBB;
        withBom[2] = (byte) 0xBF;
        System.arraycopy(body, 0, withBom, 3, body.length);
        assertThat(parseBytes(withBom).pointCount()).isEqualTo(1);
    }

    @Test
    void usesTheFirstCoordinatesElementLikeToGeoJson() {
        // toGeoJSON reads only the first <coordinates> of a Point; a later one is ignored.
        String kml = KML_START + "<Placemark><name>Sigiriya</name><Point>"
                + "<coordinates>80.7597806,7.9569581</coordinates><coordinates>0,0</coordinates></Point></Placemark>"
                + KML_END;
        KmlFeatureSummary feature = parseBytes(kml.getBytes(StandardCharsets.UTF_8)).features().get(0);
        assertThat(feature.longitude()).isEqualTo(80.7597806);
        assertThat(feature.latitude()).isEqualTo(7.9569581);
    }
}
