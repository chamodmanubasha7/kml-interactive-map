package com.kmlmap.entity;

import com.kmlmap.dto.Bounds;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/**
 * An uploaded KML file (table {@code kml_files}). The file itself is stored in
 * the upload folder as {@code <id>.kml}; its placemarks are in {@code kml_features}.
 */
@Entity
@Table(name = "kml_files")
public class KmlFile implements Persistable<String> {

    @Id
    @Column(length = 36)
    private String id;

    /** The account that uploaded the file: the only one that may see, change or delete it. */
    @Column(name = "owner_id")
    private Long ownerId;

    @Column(name = "original_file_name", nullable = false)
    private String originalFileName;

    @Column(name = "document_name")
    private String documentName;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(nullable = false, length = 64)
    private String sha256;

    @Column(name = "feature_count", nullable = false)
    private int featureCount;

    @Column(name = "point_count", nullable = false)
    private int pointCount;

    @Column(name = "line_count", nullable = false)
    private int lineCount;

    @Column(name = "polygon_count", nullable = false)
    private int polygonCount;

    @Column(name = "mixed_count", nullable = false)
    private int mixedCount;

    @Column(name = "no_location_count", nullable = false)
    private int noLocationCount;

    private Double west;
    private Double south;
    private Double east;
    private Double north;

    /** The warnings found while reading the file, one per line. */
    @Column(length = 2000)
    private String warnings;

    @Column(nullable = false)
    private boolean visible = true;

    @Column(name = "uploaded_at", nullable = false)
    private Instant uploadedAt;

    /** The id is made by the application, so Spring Data cannot tell new rows by a missing id. */
    @Transient
    private boolean isNew = true;

    protected KmlFile() {
    }

    public KmlFile(String id, long ownerId, String originalFileName, String documentName, long sizeBytes, String sha256,
                   Instant uploadedAt) {
        this.ownerId = ownerId;
        this.id = id;
        this.originalFileName = originalFileName;
        this.documentName = documentName;
        this.sizeBytes = sizeBytes;
        this.sha256 = sha256;
        this.uploadedAt = uploadedAt;
    }

    public void setCounts(int featureCount, int pointCount, int lineCount, int polygonCount, int mixedCount,
                          int noLocationCount) {
        this.featureCount = featureCount;
        this.pointCount = pointCount;
        this.lineCount = lineCount;
        this.polygonCount = polygonCount;
        this.mixedCount = mixedCount;
        this.noLocationCount = noLocationCount;
    }

    public void setBounds(Bounds bounds) {
        west = bounds == null ? null : bounds.west();
        south = bounds == null ? null : bounds.south();
        east = bounds == null ? null : bounds.east();
        north = bounds == null ? null : bounds.north();
    }

    public Bounds getBounds() {
        return west == null || south == null || east == null || north == null ? null
                : new Bounds(west, south, east, north);
    }

    public void setWarnings(List<String> list) {
        warnings = list == null || list.isEmpty() ? null : String.join("\n", list);
    }

    public List<String> getWarnings() {
        return warnings == null || warnings.isBlank() ? List.of() : Arrays.asList(warnings.split("\n"));
    }

    public void setVisible(boolean visible) {
        this.visible = visible;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        isNew = false;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    @Override
    public String getId() {
        return id;
    }

    public String getOriginalFileName() {
        return originalFileName;
    }

    public String getDocumentName() {
        return documentName;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getSha256() {
        return sha256;
    }

    public int getFeatureCount() {
        return featureCount;
    }

    public int getPointCount() {
        return pointCount;
    }

    public int getLineCount() {
        return lineCount;
    }

    public int getPolygonCount() {
        return polygonCount;
    }

    public int getMixedCount() {
        return mixedCount;
    }

    public int getNoLocationCount() {
        return noLocationCount;
    }

    public boolean isVisible() {
        return visible;
    }

    public Instant getUploadedAt() {
        return uploadedAt;
    }
}
