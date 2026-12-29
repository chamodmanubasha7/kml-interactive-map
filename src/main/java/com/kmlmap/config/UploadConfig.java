package com.kmlmap.config;

import jakarta.servlet.MultipartConfigElement;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

/**
 * Upload limits of the web server, derived from {@code app.kml.max-file-size}
 * so that one setting (KML_MAX_FILE_SIZE) controls everything. This bean
 * replaces Spring Boot's {@code spring.servlet.multipart.*} settings.
 */
@Configuration
public class UploadConfig {

    private static final long ONE_MEGABYTE = DataSize.ofMegabytes(1).toBytes();

    @Bean
    public MultipartConfigElement multipartConfigElement(KmlProperties properties) {
        long maxFile = properties.maxFileSize().toBytes();
        // The whole request may be 1 MB larger than the file, for the form's other bytes.
        long maxRequest = maxFile + ONE_MEGABYTE;
        // Files up to 1 MB stay in memory while they are received; larger ones go to a temporary file.
        return new MultipartConfigElement("", maxFile, maxRequest, (int) ONE_MEGABYTE);
    }
}
