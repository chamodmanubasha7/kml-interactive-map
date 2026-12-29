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
 * One saved version of a land (table {@code land_versions}). Versions are only added, never changed or
 * deleted (except together with their KML file): restoring an old version adds a new one.
 */
@Entity
@Table(name = "land_versions")
public class LandVersion {

    public enum ChangeType { ORIGINAL, DETAILS, GEOMETRY, DETAILS_AND_GEOMETRY, RESTORE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "file_id", nullable = false)
    private KmlFile file;

    @Column(name = "feature_index", nullable = false)
    private int featureIndex;

    @Column(name = "version_no", nullable = false)
    private int versionNo;

    @Column(name = "change_type", nullable = false, length = 30)
    private String changeType;

    @Column(name = "change_description", length = 500)
    private String changeDescription;

    @Column(name = "restored_from")
    private Integer restoredFrom;

    @Column(nullable = false, columnDefinition = "json")
    private String details;

    @Column(nullable = false, columnDefinition = "json")
    private String geometry;

    @Column(name = "previous_geometry", columnDefinition = "json")
    private String previousGeometry;

    @Column(name = "net_area_m2", nullable = false)
    private double netArea;

    @Column(name = "perimeter_m", nullable = false)
    private double perimeter;

    @Column(name = "point_count", nullable = false)
    private int pointCount;

    @Column(name = "section_count", nullable = false)
    private int sectionCount;

    @Column(name = "hole_count", nullable = false)
    private int holeCount;

    @Column(name = "modified_by")
    private Long modifiedBy;

    @Column(name = "modified_by_name", length = 100)
    private String modifiedByName;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected LandVersion() {
    }

    public LandVersion(KmlFile file, int featureIndex, int versionNo, ChangeType changeType, String changeDescription,
                       Integer restoredFrom, String details, String geometry, String previousGeometry,
                       double netArea, double perimeter, int pointCount, int sectionCount, int holeCount,
                       Long modifiedBy, String modifiedByName, Instant createdAt) {
        this.file = file;
        this.featureIndex = featureIndex;
        this.versionNo = versionNo;
        this.changeType = changeType.name();
        this.changeDescription = changeDescription;
        this.restoredFrom = restoredFrom;
        this.details = details;
        this.geometry = geometry;
        this.previousGeometry = previousGeometry;
        this.netArea = netArea;
        this.perimeter = perimeter;
        this.pointCount = pointCount;
        this.sectionCount = sectionCount;
        this.holeCount = holeCount;
        this.modifiedBy = modifiedBy;
        this.modifiedByName = modifiedByName;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public int getFeatureIndex() {
        return featureIndex;
    }

    public int getVersionNo() {
        return versionNo;
    }

    public String getChangeType() {
        return changeType;
    }

    public String getChangeDescription() {
        return changeDescription;
    }

    public Integer getRestoredFrom() {
        return restoredFrom;
    }

    public String getDetails() {
        return details;
    }

    public String getGeometry() {
        return geometry;
    }

    public String getPreviousGeometry() {
        return previousGeometry;
    }

    public double getNetArea() {
        return netArea;
    }

    public double getPerimeter() {
        return perimeter;
    }

    public int getPointCount() {
        return pointCount;
    }

    public int getSectionCount() {
        return sectionCount;
    }

    public int getHoleCount() {
        return holeCount;
    }

    public Long getModifiedBy() {
        return modifiedBy;
    }

    public String getModifiedByName() {
        return modifiedByName;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
