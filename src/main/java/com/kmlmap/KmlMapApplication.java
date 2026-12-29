package com.kmlmap;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Entry point of the KML Interactive Map application.
 *
 * <p>Spring Boot starts an embedded web server, serves the website from
 * {@code src/main/resources/static} and the REST API from the classes in
 * {@code com.kmlmap.controller}.</p>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class KmlMapApplication {

    public static void main(String[] args) {
        SpringApplication.run(KmlMapApplication.class, args);
    }
}
