package com.kmlmap.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

import java.nio.file.Path;

/**
 * Settings for KML uploads ({@code app.kml.*} in application.properties).
 *
 * @param storageDir    folder where the uploaded KML files are kept
 * @param maxFileSize   largest accepted file (for example 50MB)
 * @param maxPlacemarks most placemarks (map features) accepted in one file
 */
@ConfigurationProperties(prefix = "app.kml")
public record KmlProperties(
        @DefaultValue("data/uploads") Path storageDir,
        @DefaultValue("50MB") DataSize maxFileSize,
        @DefaultValue("100000") int maxPlacemarks) {

    public KmlProperties {
        if (maxFileSize.toBytes() <= 0) {
            throw new IllegalArgumentException("app.kml.max-file-size (KML_MAX_FILE_SIZE) must be larger than 0");
        }
        if (maxPlacemarks <= 0) {
            throw new IllegalArgumentException("app.kml.max-placemarks (KML_MAX_PLACEMARKS) must be larger than 0");
        }
    }
}
