package com.kmlmap.platform.exchange;

import com.kmlmap.exception.ApiException;
import com.kmlmap.platform.core.GeoJson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LinearRing;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FormatsTest {

    @TempDir
    Path folder;

    private Path file(String name, String content) throws IOException {
        return Files.writeString(folder.resolve(name), content);
    }

    private static LinearRing ring(double x, double y, double size) {
        return GeoJson.FACTORY.createLinearRing(new Coordinate[] {new Coordinate(x, y), new Coordinate(x + size, y), new Coordinate(x + size, y + size), new Coordinate(x, y + size), new Coordinate(x, y)});
    }

    private static final Geometry WITH_HOLE = GeoJson.FACTORY.createPolygon(ring(80.6, 7.2, 0.002), new LinearRing[] {ring(80.6005, 7.2005, 0.0005)});

    @Test
    void shapefileKeepsHolesAndAttributes() throws IOException {
        Path zip = folder.resolve("x.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (Map.Entry<String, byte[]> e : Shapefiles.write("lands", List.of("name"), List.of(Map.of("name", "Ünï")), List.of(WITH_HOLE)).entrySet()) {
                out.putNextEntry(new ZipEntry(e.getKey()));
                out.write(e.getValue());
            }
        }
        Imported read = Shapefiles.read(zip, null);
        assertEquals("Ünï", read.features.get(0).name());
        assertTrue(WITH_HOLE.equalsTopo(read.features.get(0).geometry()));
    }

    @Test
    void geoPackageKeepsHolesAndAttributes() throws IOException {
        Path file = folder.resolve("x.gpkg");
        GeoPackages.write(file, "lands", List.of("name"), List.of(Map.of("name", "North")), List.of(WITH_HOLE));
        Imported read = GeoPackages.read(file, null);
        assertEquals("North", read.features.get(0).name());
        assertTrue(WITH_HOLE.equalsTopo(read.features.get(0).geometry()));
    }

    @Test
    void nationalGridOfSriLankaIsConverted() {
        // SLD99 / Sri Lanka Grid 1999 (EPSG:5235); expected values from PROJ 9 (cs2cs).
        Coordinate c = Crs.of(5235).toWgs84(GeoJson.FACTORY.createPoint(new Coordinate(420000, 530000))).getCoordinate();
        assertEquals(80.04924678, c.x, 1e-6);
        assertEquals(7.27151362, c.y, 1e-6);
    }

    @Test
    void csvReadsDecimalCommasAndQuotedText() throws IOException {
        Imported read = TextFormats.csv(file("a.csv", "name;lat;lon\n\"Well; old\";7,25;80,5\n"), null);
        assertEquals("Well; old", read.features.get(0).name());
        assertEquals(new Coordinate(80.5, 7.25), read.features.get(0).geometry().getCoordinate());
    }

    @Test
    void geoJsonNamesWhatItLeavesOut() throws IOException {
        Imported read = TextFormats.geoJson(file("a.geojson", """
                {"type":"FeatureCollection","features":[{"type":"Feature","properties":{"name":"A"},"geometry":{"type":"Point","coordinates":[80,7]}},
                {"type":"Feature","properties":{},"geometry":null}]}"""), null, JsonMapper.builder().build());
        assertEquals(1, read.features.size());
        assertFalse(read.unsupported().isEmpty());
    }

    @Test
    void gpxWithADoctypeIsRefused() throws IOException {
        Path gpx = file("a.gpx", "<?xml version=\"1.0\"?><!DOCTYPE gpx [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><gpx version=\"1.1\"><wpt lat=\"7\" lon=\"80\"><name>&x;</name></wpt></gpx>");
        assertThrows(ApiException.class, () -> TextFormats.gpx(gpx, false));
    }
}
