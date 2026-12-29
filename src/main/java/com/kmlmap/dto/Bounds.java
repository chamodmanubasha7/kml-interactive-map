package com.kmlmap.dto;

/**
 * A rectangle on the map in degrees: west/east are longitudes, south/north
 * are latitudes (WGS 84, the coordinate system of KML and of GPS).
 */
public record Bounds(double west, double south, double east, double north) {

    public Bounds union(Bounds other) {
        if (other == null) {
            return this;
        }
        return new Bounds(Math.min(west, other.west), Math.min(south, other.south),
                Math.max(east, other.east), Math.max(north, other.north));
    }

    public double centerLongitude() {
        return (west + east) / 2;
    }

    public double centerLatitude() {
        return (south + north) / 2;
    }
}
