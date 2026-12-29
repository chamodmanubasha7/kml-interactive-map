package com.kmlmap.entity;

/** What a placemark is drawn as on the map. */
public enum GeometryType {
    /** One or more points (markers). */
    POINT,
    /** One or more lines (routes, tracks). */
    LINE,
    /** One or more areas (polygons). */
    POLYGON,
    /** A combination, for example an area together with a point. */
    MIXED,
    /** No usable coordinates: listed, but not shown on the map. */
    NONE
}
