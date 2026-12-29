package com.kmlmap.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * The current state of an edited land (table {@code land_edits}): the latest saved version of its details and
 * boundary. It belongs to a placemark of a KML file (file + feature index); the file itself is never changed.
 */
@Entity
@Table(name = "land_edits")
public class LandEdit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "file_id", nullable = false)
    private KmlFile file;

    @Column(name = "feature_index", nullable = false)
    private int featureIndex;

    @Column(name = "current_version", nullable = false)
    private int currentVersion;

    /** {@link com.kmlmap.dto.LandDetails} as JSON. */
    @Column(nullable = false, columnDefinition = "json")
    private String details;

    /** GeoJSON Polygon or MultiPolygon. */
    @Column(nullable = false, columnDefinition = "json")
    private String geometry;

    /** False while only the details were changed: the boundary is still the one of the KML file. */
    @Column(name = "geometry_edited", nullable = false)
    private boolean geometryEdited;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private Long updatedBy;

    @Column(name = "updated_by_name", length = 100)
    private String updatedByName;

    protected LandEdit() {
    }

    public LandEdit(KmlFile file, int featureIndex) {
        this.file = file;
        this.featureIndex = featureIndex;
    }

    public void update(int version, String details, String geometry, boolean geometryEdited, Instant at,
                       Long userId, String userName) {
        this.currentVersion = version;
        this.details = details;
        this.geometry = geometry;
        this.geometryEdited = geometryEdited;
        this.updatedAt = at;
        this.updatedBy = userId;
        this.updatedByName = userName;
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

    public int getCurrentVersion() {
        return currentVersion;
    }

    public String getDetails() {
        return details;
    }

    public String getGeometry() {
        return geometry;
    }

    public boolean isGeometryEdited() {
        return geometryEdited;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Long getUpdatedBy() {
        return updatedBy;
    }

    public String getUpdatedByName() {
        return updatedByName;
    }
}
