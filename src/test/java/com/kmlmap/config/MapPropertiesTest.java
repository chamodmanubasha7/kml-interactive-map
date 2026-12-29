package com.kmlmap.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The choice of satellite imagery provider (IMAGERY_PROVIDER and its keys). */
class MapPropertiesTest {

    private static final String TILES = "https://tiles.example.com/{z}/{x}/{y}.jpg";

    @Test
    void usesEsriWithoutAnyConfiguration() {
        MapProperties map = new MapProperties("auto", "", "", "", "", 19);
        assertThat(map.imageryProvider()).isEqualTo(MapProperties.ESRI);
        assertThat(map.browserKey()).isNull();
    }

    @Test
    void autoUsesACustomTileAddressWhenOneIsSet() {
        MapProperties map = new MapProperties("auto", "", "", TILES, "Imagery (c) Example", 20);
        assertThat(map.imageryProvider()).isEqualTo(MapProperties.CUSTOM);
    }

    @Test
    void sendsTheKeyOfTheChosenProviderOnly() {
        assertThat(new MapProperties("maptiler", "esri-key-123456", "maptiler-key-123", "", "", 19).browserKey())
                .isEqualTo("maptiler-key-123");
        assertThat(new MapProperties("ESRI", "esri-key-123456", "maptiler-key-123", "", "", 19).browserKey())
                .isEqualTo("esri-key-123456");
    }

    @Test
    void refusesIncompleteOrUnknownSettings() {
        assertThrows(IllegalArgumentException.class, () -> new MapProperties("maptiler", "", "", "", "", 19));
        assertThrows(IllegalArgumentException.class, () -> new MapProperties("custom", "", "", "", "", 19));
        assertThrows(IllegalArgumentException.class, () -> new MapProperties("custom", "", "", TILES, "", 19));
        assertThrows(IllegalArgumentException.class,
                () -> new MapProperties("custom", "", "", "http://insecure.example.com/{z}/{x}/{y}", "credit", 19));
        assertThrows(IllegalArgumentException.class, () -> new MapProperties("google", "", "", "", "", 19));
        assertThrows(IllegalArgumentException.class, () -> new MapProperties("maptiler", "", "bad key\"<>", "", "", 19));
    }
}
