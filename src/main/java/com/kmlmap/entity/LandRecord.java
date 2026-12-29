package com.kmlmap.entity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/** A land polygon found in a KML file (table {@code land_records}): what the file says about it. */
@Entity
@Table(name = "land_records")
public class LandRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "file_id", nullable = false)
    private KmlFile file;

    @Column(name = "feature_index", nullable = false)
    private int featureIndex;

    private String name;

    @Column(name = "property_name")
    private String propertyName;

    @Column(length = 1000)
    private String description;

    @Column(name = "section_count", nullable = false)
    private int sectionCount;

    @Column(name = "hole_count", nullable = false)
    private int holeCount;

    @Column(name = "point_count", nullable = false)
    private int pointCount;

    @Column(name = "altitude_min")
    private Double altitudeMin;

    @Column(name = "altitude_max")
    private Double altitudeMax;

    @Column(name = "altitude_mode", length = 40)
    private String altitudeMode;

    /** ExtendedData of the placemark as a JSON object. */
    @Column(columnDefinition = "MEDIUMTEXT")
    private String attributes;

    @Column(length = 2000)
    private String warnings;

    @Column(name = "boundary_stored", nullable = false)
    private boolean boundaryStored;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @OneToOne(mappedBy = "land", cascade = CascadeType.ALL, optional = false)
    private LandMeasurement measurement;

    protected LandRecord() {
    }

    public LandRecord(KmlFile file, int featureIndex, String name, String propertyName, String description,
                      Instant createdAt) {
        this.file = file;
        this.featureIndex = featureIndex;
        this.name = name;
        this.propertyName = propertyName;
        this.description = description;
        this.createdAt = createdAt;
    }

    public void setShape(int sectionCount, int holeCount, int pointCount, boolean boundaryStored) {
        this.sectionCount = sectionCount;
        this.holeCount = holeCount;
        this.pointCount = pointCount;
        this.boundaryStored = boundaryStored;
    }

    public void setAltitude(Double min, Double max, String mode) {
        this.altitudeMin = min;
        this.altitudeMax = max;
        this.altitudeMode = mode;
    }

    public void setAttributes(String json) {
        this.attributes = json;
    }

    public void setWarnings(List<String> list) {
        String joined = String.join("\n", list);
        warnings = joined.isEmpty() ? null : joined.length() > 2000 ? joined.substring(0, 2000) : joined;
    }

    public void setMeasurement(LandMeasurement measurement) {
        this.measurement = measurement;
    }

    public List<String> getWarnings() {
        return warnings == null ? List.of() : Arrays.asList(warnings.split("\n"));
    }

    public Long getId() {
        return id;
    }

    public KmlFile getFile() {
        return file;
    }

    public int getFeatureIndex() {
        return featureIndex;
    }

    public String getName() {
        return name;
    }

    public String getPropertyName() {
        return propertyName;
    }

    public String getDescription() {
        return description;
    }

    public int getSectionCount() {
        return sectionCount;
    }

    public int getHoleCount() {
        return holeCount;
    }

    public int getPointCount() {
        return pointCount;
    }

    public Double getAltitudeMin() {
        return altitudeMin;
    }

    public Double getAltitudeMax() {
        return altitudeMax;
    }

    public String getAltitudeMode() {
        return altitudeMode;
    }

    public String getAttributes() {
        return attributes;
    }

    public boolean isBoundaryStored() {
        return boundaryStored;
    }

    public LandMeasurement getMeasurement() {
        return measurement;
    }
}
