package com.kmlmap.platform.gis;

import com.kmlmap.land.LocalProjection;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.util.GeometryEditor;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * A flat map in metres around some lands, for calculations between shapes. It remembers every point it flattened:
 * a point that a calculation leaves alone goes back to exactly its original coordinates (and altitude), without
 * any rounding from the way there and back. Only points a calculation creates get new coordinates.
 */
public final class Plane {

    private static final double SAME = 0.0005; // metres

    private final LocalProjection projection;
    private final Map<Long, Map<Coordinate, Coordinate>> known = new HashMap<>();
    private int kept;
    private int created;

    public Plane(double longitude, double latitude) {
        this.projection = new LocalProjection(latitude, longitude);
    }

    /** Centred on the shape (longitude and latitude). */
    public static Plane around(Geometry geographic) {
        Envelope e = geographic.getEnvelopeInternal();
        return new Plane((e.getMinX() + e.getMaxX()) / 2, (e.getMinY() + e.getMaxY()) / 2);
    }

    public Geometry flat(Geometry geographic) {
        return edit(geographic, c -> {
            Coordinate p = projection.toPlane(c.x, c.y);
            known.computeIfAbsent(cell(p.x, p.y), k -> new HashMap<>(2)).putIfAbsent(p, c);
            return p;
        });
    }

    public Geometry geographic(Geometry flat) {
        kept = 0;
        created = 0;
        return edit(flat, this::geographic);
    }

    public Coordinate geographic(Coordinate p) {
        Coordinate best = null;
        double distance = SAME;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                Map<Coordinate, Coordinate> near = known.get(cell(p.x + dx * 0.001, p.y + dy * 0.001));
                if (near != null) {
                    for (Map.Entry<Coordinate, Coordinate> e : near.entrySet()) {
                        double d = e.getKey().distance(p);
                        if (d < distance) {
                            distance = d;
                            best = e.getValue();
                        }
                    }
                }
            }
        }
        if (best != null) {
            kept++;
            return best.copy();
        }
        created++;
        double[] g = projection.toGeographic(p.x, p.y);
        return new Coordinate(round(g[0]), round(g[1]));
    }

    /** Points of the last {@link #geographic(Geometry)} with their original, and with newly calculated coordinates. */
    public int kept() {
        return kept;
    }

    public int created() {
        return created;
    }

    /** Nine decimals: a tenth of a millimetre. */
    private static double round(double degrees) {
        return Math.round(degrees * 1e9) / 1e9;
    }

    private static long cell(double x, double y) {
        return Math.round(x * 1000) * 4_000_000_007L + Math.round(y * 1000);
    }

    private static Geometry edit(Geometry g, Function<Coordinate, Coordinate> change) {
        return new GeometryEditor(g.getFactory()).edit(g, new GeometryEditor.CoordinateOperation() {
            @Override
            public Coordinate[] edit(Coordinate[] c, Geometry part) {
                Coordinate[] out = new Coordinate[c.length];
                for (int i = 0; i < c.length; i++) {
                    // The closing point of a ring is its first point, not one more.
                    out[i] = i > 0 && i == c.length - 1 && part instanceof LinearRing ? out[0].copy() : change.apply(c[i]);
                }
                return out;
            }
        });
    }
}
