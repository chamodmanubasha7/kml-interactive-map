package com.kmlmap.land;

import net.sf.geographiclib.Geodesic;
import net.sf.geographiclib.GeodesicData;
import net.sf.geographiclib.GeodesicMask;
import org.locationtech.jts.geom.Coordinate;

/**
 * A flat map in metres around one place (azimuthal equidistant on the WGS 84 ellipsoid): distances and
 * directions from the centre are exact, and the error elsewhere is negligible within a few kilometres.
 * Used for centroids and for distances between shapes, never for the land area itself.
 */
public final class LocalProjection {

    private static final int MASK = GeodesicMask.DISTANCE | GeodesicMask.AZIMUTH;

    private final double latitude;
    private final double longitude;

    public LocalProjection(double latitude, double longitude) {
        this.latitude = latitude;
        this.longitude = longitude;
    }

    public Coordinate toPlane(double lon, double lat) {
        GeodesicData g = Geodesic.WGS84.Inverse(latitude, longitude, lat, lon, MASK);
        double azimuth = Math.toRadians(g.azi1);
        return new Coordinate(g.s12 * Math.sin(azimuth), g.s12 * Math.cos(azimuth));
    }

    /** Longitude and latitude of a point on the flat map. */
    public double[] toGeographic(double x, double y) {
        GeodesicData g = Geodesic.WGS84.Direct(latitude, longitude, Math.toDegrees(Math.atan2(x, y)), Math.hypot(x, y));
        return new double[] {g.lon2, g.lat2};
    }
}
