package com.kmlmap.land;

import java.util.Map;
import java.util.Set;

/** The groups in which OpenStreetMap features are listed, decided only by their OpenStreetMap tags. */
public enum Category {
    ROAD("Roads and paths"),
    BUILDING("Buildings"),
    RESIDENTIAL("Residential areas"),
    AGRICULTURE("Agricultural land"),
    FOREST("Forest and woodland"),
    WATER("Water bodies"),
    RIVER("Rivers and streams"),
    SCHOOL("Schools and education"),
    HEALTH("Hospitals and health"),
    BUSINESS("Shops and businesses"),
    PARK("Parks and recreation"),
    LANDMARK("Landmarks and places"),
    OTHER_LAND("Other mapped land");

    private static final Set<String> EDUCATION = Set.of("school", "kindergarten", "college", "university",
            "language_school", "music_school", "training");
    private static final Set<String> HEALTHCARE = Set.of("hospital", "clinic", "doctors", "dentist", "pharmacy");
    private static final Set<String> COMMERCE = Set.of("restaurant", "cafe", "fast_food", "bar", "pub", "food_court",
            "ice_cream", "bank", "atm", "bureau_de_change", "fuel", "marketplace", "car_wash", "car_rental",
            "charging_station", "internet_cafe", "money_transfer", "payment_centre", "veterinary", "cinema",
            "nightclub", "studio");
    private static final Set<String> STREET_FURNITURE = Set.of("bench", "waste_basket", "waste_disposal", "recycling",
            "parking_space", "parking_entrance", "bicycle_parking", "motorcycle_parking", "vending_machine", "shower",
            "letter_box", "grit_bin", "hunting_stand");
    private static final Set<String> FARMING = Set.of("farmland", "farmyard", "orchard", "vineyard", "meadow", "paddy",
            "plant_nursery", "greenhouse_horticulture", "aquaculture", "allotments", "salt_pond", "farm");

    private final String label;

    Category(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** The group and the deciding tag. */
    record Match(Category category, String key) {
    }

    /** Null for things that say nothing about the surroundings (benches, unbuilt roads, ...). */
    static Match of(Map<String, String> tags, boolean isNode) {
        String highway = tags.get("highway");
        if (highway != null) {
            boolean road = !isNode
                    && !Set.of("proposed", "construction", "abandoned", "razed", "platform").contains(highway);
            return road ? new Match(ROAD, "highway") : null;
        }
        String amenity = tags.get("amenity");
        if (amenity != null && !STREET_FURNITURE.contains(amenity)) {
            return new Match(EDUCATION.contains(amenity) ? SCHOOL : HEALTHCARE.contains(amenity) ? HEALTH
                    : COMMERCE.contains(amenity) ? BUSINESS : LANDMARK, "amenity");
        }
        if (tags.containsKey("healthcare")) {
            return new Match(HEALTH, "healthcare");
        }
        for (String key : new String[] {"shop", "office", "craft"}) {
            if (tags.containsKey(key) && !"vacant".equals(tags.get(key))) {
                return new Match(BUSINESS, key);
            }
        }
        for (String key : new String[] {"tourism", "historic"}) {
            if (tags.containsKey(key)) {
                return new Match(LANDMARK, key);
            }
        }
        if (tags.containsKey("waterway")) {
            return Set.of("river", "stream", "canal", "drain", "ditch", "riverbank", "tidal_channel", "waterfall")
                    .contains(tags.get("waterway")) ? new Match(RIVER, "waterway") : new Match(WATER, "waterway");
        }
        String building = tags.get("building");
        if (building != null && !"no".equals(building)) {
            return new Match(EDUCATION.contains(building) ? SCHOOL : "hospital".equals(building) ? HEALTH : BUILDING,
                    "building");
        }
        String natural = tags.get("natural");
        if (natural != null) {
            return switch (natural) {
                case "water" -> new Match(Set.of("river", "stream", "canal").contains(tags.getOrDefault("water", ""))
                        ? RIVER : WATER, "natural");
                case "bay", "spring", "wetland", "strait" -> new Match(WATER, "natural");
                case "wood" -> new Match(FOREST, "natural");
                case "tree", "tree_row", "shrub" -> null;
                case "peak", "beach", "cave_entrance", "volcano", "cliff" -> new Match(LANDMARK, "natural");
                default -> isNode ? null : new Match(OTHER_LAND, "natural");
            };
        }
        String leisure = tags.get("leisure");
        if (leisure != null) {
            return Set.of("picnic_table", "firepit", "bleachers").contains(leisure) ? null : new Match(PARK, "leisure");
        }
        String landuse = tags.get("landuse");
        if (landuse != null) {
            Category category = switch (landuse) {
                case "residential" -> RESIDENTIAL;
                case "forest" -> FOREST;
                case "reservoir", "basin" -> WATER;
                case "recreation_ground", "village_green" -> PARK;
                default -> FARMING.contains(landuse) ? AGRICULTURE : OTHER_LAND;
            };
            return new Match(category, "landuse");
        }
        if ("protected_area".equals(tags.get("boundary")) || "national_park".equals(tags.get("boundary"))) {
            return new Match(PARK, "boundary");
        }
        if (tags.containsKey("place")) {
            return new Match(LANDMARK, "place");
        }
        if (tags.containsKey("man_made")) {
            return new Match(LANDMARK, "man_made");
        }
        return null;
    }
}
