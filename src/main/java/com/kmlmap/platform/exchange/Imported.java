package com.kmlmap.platform.exchange;

import org.locationtech.jts.geom.Geometry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What a file of another format contains, with everything that could not be taken over. */
final class Imported {

    /** Longitude and latitude (WGS 84), with altitudes where the file has them. */
    record Feature(String name, String description, Map<String, String> attributes, Geometry geometry) {
    }

    final String format;
    final List<Feature> features = new ArrayList<>();
    /** What was left out, each once with its count. */
    private final Map<String, Integer> unsupported = new LinkedHashMap<>();
    final List<String> notes = new ArrayList<>();
    String coordinateSystem = "WGS 84 (EPSG:4326)";
    /** KMZ only: the KML document inside, which is stored exactly as it is. */
    byte[] kml;

    Imported(String format) {
        this.format = format;
    }

    void leftOut(String what) {
        unsupported.merge(what, 1, Integer::sum);
    }

    List<String> unsupported() {
        return unsupported.entrySet().stream().map(e -> e.getValue() == 1 ? e.getKey() : e.getKey() + " (" + e.getValue() + " times)").toList();
    }

    void add(String name, String description, Map<String, String> attributes, Geometry geometry) {
        if (geometry == null || geometry.isEmpty()) {
            leftOut("Record without a usable geometry");
        } else if (features.size() >= 100_000) {
            throw ImportService.refused("TOO_MANY_FEATURES", "The file has more than 100,000 features. Split it into smaller files.");
        } else {
            features.add(new Feature(name, description, attributes, geometry));
        }
    }

    /** The name from the usual columns; the column stays in the attributes too. */
    void add(Map<String, String> attributes, Geometry geometry) {
        add(find(attributes, "name", "title", "label", "landname", "parcelname", "id"), find(attributes, "description", "desc", "notes", "comment"), attributes, geometry);
    }

    static String find(Map<String, String> attributes, String... keys) {
        for (String key : keys) {
            for (Map.Entry<String, String> e : attributes.entrySet()) {
                if (e.getKey().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z]", "").equals(key) && e.getValue() != null && !e.getValue().isBlank()) {
                    return e.getValue();
                }
            }
        }
        return null;
    }
}
