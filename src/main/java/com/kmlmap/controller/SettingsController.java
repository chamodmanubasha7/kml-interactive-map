package com.kmlmap.controller;

import com.kmlmap.config.KmlProperties;
import com.kmlmap.config.MapProperties;
import com.kmlmap.dto.SettingsResponse;
import com.kmlmap.service.FileNames;
import com.kmlmap.service.KmlUploadService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** {@code GET /api/settings}: the upload rules and the satellite imagery provider the page uses. */
@RestController
public class SettingsController {

    private final KmlProperties properties;
    private final MapProperties map;

    public SettingsController(KmlProperties properties, MapProperties map) {
        this.properties = properties;
        this.map = map;
    }

    @GetMapping("/api/settings")
    public ResponseEntity<SettingsResponse> settings() {
        long maxBytes = properties.maxFileSize().toBytes();
        boolean custom = MapProperties.CUSTOM.equals(map.imageryProvider());
        SettingsResponse.Imagery imagery = new SettingsResponse.Imagery(map.imageryProvider(), map.browserKey(),
                custom ? map.satelliteTileUrl() : null,
                custom ? map.satelliteAttribution() : null,
                custom ? map.satelliteMaxZoom() : null);
        SettingsResponse body = new SettingsResponse(maxBytes, FileNames.formatSize(maxBytes),
                List.of(KmlUploadService.EXTENSION), properties.maxPlacemarks(), imagery);
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(body);
    }
}
