package com.kmlmap.entity;

import com.kmlmap.dto.Bounds;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One placemark of an uploaded KML file (table {@code kml_features}): its
 * name, a plain-text description, what kind of shape it is and where it is.
 * Rows are written in bulk by {@code KmlFileService}; this entity reads them.
 */
@Entity
@Table(name = "kml_features")
public class KmlFeature {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "file_id", nullable = false)
    private KmlFile file;

    @Column(name = "feature_index", nullable = false)
    private int featureIndex;

    private String name;

    @Column(length = 1000)
    private String description;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "geometry_type", nullable = false, length = 10)
    private GeometryType geometryType;

    @Column(name = "part_count", nullable = false)
    private int partCount;

    @Column(name = "coordinate_count", nullable = false)
    private int coordinateCount;

    private Double latitude;
    private Double longitude;
    private Double west;
    private Double south;
    private Double east;
    private Double north;

    protected KmlFeature() {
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

    public String getDescription() {
        return description;
    }

    public GeometryType getGeometryType() {
        return geometryType;
    }

    public int getPartCount() {
        return partCount;
    }

    public int getCoordinateCount() {
        return coordinateCount;
    }

    public Double getLatitude() {
        return latitude;
    }

    public Double getLongitude() {
        return longitude;
    }

    public Bounds getBounds() {
        return west == null || south == null || east == null || north == null ? null
                : new Bounds(west, south, east, north);
    }
}
