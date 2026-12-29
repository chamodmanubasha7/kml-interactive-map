package com.kmlmap.platform.exchange;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.util.GeometryEditor;
import org.locationtech.proj4j.CRSFactory;
import org.locationtech.proj4j.CoordinateReferenceSystem;
import org.locationtech.proj4j.CoordinateTransform;
import org.locationtech.proj4j.CoordinateTransformFactory;
import org.locationtech.proj4j.Proj4jException;
import org.locationtech.proj4j.ProjCoordinate;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Coordinates of other systems to WGS 84 longitude and latitude. Unknown systems are refused, never guessed. */
final class Crs {

    private static final Map<String, Integer> NAMES = Map.ofEntries(Map.entry("gcs_wgs_1984", 4326), Map.entry("wgs 84", 4326), Map.entry("wgs84", 4326),
            Map.entry("wgs_1984_web_mercator_auxiliary_sphere", 3857), Map.entry("wgs 84 / pseudo-mercator", 3857),
            Map.entry("sld99_sri_lanka_grid_1999", 5235), Map.entry("sld99 / sri lanka grid 1999", 5235), Map.entry("kandawala_sri_lanka_grid", 5234),
            Map.entry("kandawala / sri lanka grid", 5234), Map.entry("gcs_sld99", 5233), Map.entry("gcs_kandawala", 4244), Map.entry("gcs_north_american_1983", 4269),
            Map.entry("gcs_etrs_1989", 4258));
    private static final Pattern UTM = Pattern.compile("wgs[_ ](?:19)?84[_ /]+utm[_ ]zone[_ ](\\d{1,2})([ns])");
    private static final Pattern AUTHORITY = Pattern.compile("(?:AUTHORITY|ID)\\s*\\[\\s*\"EPSG\"\\s*,\\s*\"?(\\d{4,6})\"?\\s*]\\s*]\\s*$", Pattern.CASE_INSENSITIVE);

    private final int epsg;
    private final CoordinateTransform transform;

    private Crs(int epsg) {
        this.epsg = epsg;
        if (epsg == 4326) {
            this.transform = null;
            return;
        }
        try {
            CRSFactory factory = new CRSFactory();
            CoordinateReferenceSystem from = factory.createFromName("EPSG:" + epsg);
            if (from == null) {
                throw ImportService.refused("CRS_UNKNOWN", "The coordinate system EPSG:" + epsg + " is not known here.");
            }
            this.transform = new CoordinateTransformFactory().createTransform(from, factory.createFromParameters("WGS84", "+proj=longlat +datum=WGS84 +no_defs"));
        } catch (Proj4jException e) {
            throw ImportService.refused("CRS_UNKNOWN", "The coordinate system EPSG:" + epsg + " cannot be converted here.");
        }
    }

    static Crs of(int epsg) {
        return new Crs(epsg);
    }

    /** The EPSG number of a .prj text, or null. */
    static Integer fromWkt(String wkt) {
        if (wkt == null) {
            return null;
        }
        Matcher authority = AUTHORITY.matcher(wkt.strip());
        if (authority.find()) {
            return Integer.valueOf(authority.group(1));
        }
        Matcher name = Pattern.compile("^\\s*\\w+\\s*\\[\\s*\"([^\"]+)\"").matcher(wkt);
        if (!name.find()) {
            return null;
        }
        String n = name.group(1).toLowerCase(Locale.ROOT);
        Matcher utm = UTM.matcher(n);
        if (utm.find()) {
            return (utm.group(2).equals("n") ? 32600 : 32700) + Integer.parseInt(utm.group(1));
        }
        return NAMES.get(n);
    }

    String label() {
        return epsg == 4326 ? "WGS 84 (EPSG:4326)" : "EPSG:" + epsg + ", converted to WGS 84";
    }

    Geometry toWgs84(Geometry g) {
        Geometry out = transform == null ? g : new GeometryEditor(g.getFactory()).edit(g, new GeometryEditor.CoordinateOperation() {
            @Override
            public Coordinate[] edit(Coordinate[] c, Geometry part) {
                Coordinate[] result = new Coordinate[c.length];
                for (int i = 0; i < c.length; i++) {
                    ProjCoordinate to = transform.transform(new ProjCoordinate(c[i].x, c[i].y), new ProjCoordinate());
                    // Nine decimals (0.1 mm); the height is taken over as it is.
                    result[i] = new Coordinate(Math.round(to.x * 1e9) / 1e9, Math.round(to.y * 1e9) / 1e9, c[i].getZ());
                }
                return result;
            }
        });
        for (Coordinate c : out.getCoordinates()) {
            if (!(Math.abs(c.x) <= 180 && Math.abs(c.y) <= 90)) {
                throw ImportService.refused("WRONG_CRS", "Coordinates such as " + c.x + ", " + c.y + " are not longitudes and latitudes. The file probably uses another "
                        + "coordinate system: enter its EPSG number and try again.");
            }
        }
        return out;
    }
}
