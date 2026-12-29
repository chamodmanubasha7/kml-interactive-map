package com.kmlmap.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FileNamesTest {

    @Test
    void removesFolderParts() {
        assertThat(FileNames.displayName("../../etc/passwd.kml")).isEqualTo("passwd.kml");
        assertThat(FileNames.displayName("C:\\fakepath\\parcel.kml")).isEqualTo("parcel.kml");
        assertThat(FileNames.displayName("/")).isEqualTo(FileNames.FALLBACK_NAME);
        assertThat(FileNames.displayName("..")).isEqualTo(FileNames.FALLBACK_NAME);
    }

    @Test
    void removesInvisibleAndControlCharacters() {
        // U+202E (right-to-left override) can make "evil\u202Elmk.exe" look like "evilexe.kml"
        assertThat(FileNames.displayName("evil\u202Elmk.exe")).isEqualTo("evillmk.exe");
        assertThat(FileNames.displayName("map\u0000\u0007.kml")).isEqualTo("map.kml");
        assertThat(FileNames.displayName("  my   parcels .kml ")).isEqualTo("my parcels .kml");
    }

    @Test
    void handlesMissingNames() {
        assertThat(FileNames.displayName(null)).isEqualTo(FileNames.FALLBACK_NAME);
        assertThat(FileNames.displayName("   ")).isEqualTo(FileNames.FALLBACK_NAME);
    }

    @Test
    void shortensLongNamesButKeepsTheExtension() {
        String name = FileNames.displayName("a".repeat(300) + ".kml");
        assertThat(name).hasSize(FileNames.MAX_LENGTH).endsWith("….kml");
    }

    @Test
    void comparesExtensionsWithoutCase() {
        assertThat(FileNames.hasExtension("PARCEL.KML", ".kml")).isTrue();
        assertThat(FileNames.hasExtension("parcel.kmz", ".kml")).isFalse();
    }

    @Test
    void formatsSizesForPeople() {
        assertThat(FileNames.formatSize(0)).isEqualTo("0 bytes");
        assertThat(FileNames.formatSize(1)).isEqualTo("1 byte");
        assertThat(FileNames.formatSize(1023)).isEqualTo("1023 bytes");
        assertThat(FileNames.formatSize(1024)).isEqualTo("1 KB");
        assertThat(FileNames.formatSize(1536)).isEqualTo("1.5 KB");
        assertThat(FileNames.formatSize(65_537)).isEqualTo("64 KB");   // 64.0009 KB: no "64.0"
        assertThat(FileNames.formatSize(52_428_800)).isEqualTo("50 MB");
        assertThat(FileNames.formatSize(157_286_400)).isEqualTo("150 MB");
        assertThat(FileNames.formatSize(1_073_741_824)).isEqualTo("1 GB");
    }
}
