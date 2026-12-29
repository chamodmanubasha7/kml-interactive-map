package com.kmlmap.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** Where information came from and when (table {@code land_data_sources}). */
@Entity
@Table(name = "land_data_sources")
public class LandDataSource {

    public static final String KML_FILE = "KML_FILE";
    public static final String OPENSTREETMAP = "OPENSTREETMAP";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "file_id", nullable = false, length = 36)
    private String fileId;

    @Column(name = "land_id")
    private Long landId;

    @Column(name = "source_type", nullable = false, length = 20)
    private String sourceType;

    @Column(name = "source_name", nullable = false)
    private String sourceName;

    @Column(name = "source_url", length = 500)
    private String sourceUrl;

    private String licence;

    @Column(name = "radius_m")
    private Integer radius;

    @Column(name = "record_count", nullable = false)
    private int recordCount;

    /** How current the data is (for OpenStreetMap: the date of the database that answered). */
    @Column(name = "data_date")
    private Instant dataDate;

    @Column(name = "retrieved_at", nullable = false)
    private Instant retrievedAt;

    private String method;

    /** More facts as a JSON object. */
    @Column(columnDefinition = "MEDIUMTEXT")
    private String details;

    protected LandDataSource() {
    }

    public static LandDataSource kmlFile(String fileId, String fileName, int lands, String method, Instant now,
                                         String details) {
        LandDataSource s = new LandDataSource();
        s.fileId = fileId;
        s.sourceType = KML_FILE;
        s.sourceName = fileName;
        s.recordCount = lands;
        s.method = method;
        s.retrievedAt = now;
        s.details = details;
        return s;
    }

    public static LandDataSource openStreetMap(String fileId, long landId, int radius, int count, String server,
                                               Instant dataDate, Instant now, String details) {
        LandDataSource s = new LandDataSource();
        s.fileId = fileId;
        s.landId = landId;
        s.sourceType = OPENSTREETMAP;
        s.sourceName = "OpenStreetMap (Overpass API)";
        s.sourceUrl = server;
        s.licence = "© OpenStreetMap contributors, Open Database License (ODbL) 1.0";
        s.radius = radius;
        s.recordCount = count;
        s.dataDate = dataDate;
        s.retrievedAt = now;
        s.details = details;
        return s;
    }

    public Long getId() {
        return id;
    }

    public String getSourceName() {
        return sourceName;
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    public String getLicence() {
        return licence;
    }

    public Integer getRadius() {
        return radius;
    }

    public int getRecordCount() {
        return recordCount;
    }

    public Instant getDataDate() {
        return dataDate;
    }

    public Instant getRetrievedAt() {
        return retrievedAt;
    }

    public String getDetails() {
        return details;
    }
}
