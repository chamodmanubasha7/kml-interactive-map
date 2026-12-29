package com.kmlmap.entity;

import com.kmlmap.dto.Bounds;
import com.kmlmap.land.LandMeasurer;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

import java.time.Instant;

/** The calculated values of a land record (table {@code land_measurements}), with method and date. */
@Entity
@Table(name = "land_measurements")
public class LandMeasurement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "land_id", nullable = false)
    private LandRecord land;

    @Column(name = "outer_area_m2", nullable = false)
    private double outerArea;
    @Column(name = "hole_area_m2", nullable = false)
    private double holeArea;
    @Column(name = "net_area_m2", nullable = false)
    private double netArea;
    @Column(name = "outer_perimeter_m", nullable = false)
    private double outerPerimeter;
    @Column(name = "hole_perimeter_m", nullable = false)
    private double holePerimeter;
    @Column(name = "centroid_latitude", nullable = false)
    private double centroidLatitude;
    @Column(name = "centroid_longitude", nullable = false)
    private double centroidLongitude;
    @Column(name = "centroid_inside", nullable = false)
    private boolean centroidInside;
    @Column(nullable = false)
    private double west;
    @Column(nullable = false)
    private double south;
    @Column(nullable = false)
    private double east;
    @Column(nullable = false)
    private double north;
    @Column(name = "width_m", nullable = false)
    private double width;
    @Column(name = "height_m", nullable = false)
    private double height;
    @Column(nullable = false)
    private String method;
    @Column(name = "calculated_at", nullable = false)
    private Instant calculatedAt;

    protected LandMeasurement() {
    }

    public LandMeasurement(LandRecord land, LandMeasurer.Result r, Instant calculatedAt) {
        this.land = land;
        update(r, calculatedAt);
    }

    /** New values, calculated again after the boundary was edited. */
    public final void update(LandMeasurer.Result r, Instant calculatedAt) {
        outerArea = r.outerArea();
        holeArea = r.holeArea();
        netArea = r.netArea();
        outerPerimeter = r.outerPerimeter();
        holePerimeter = r.holePerimeter();
        centroidLatitude = r.centroidLatitude();
        centroidLongitude = r.centroidLongitude();
        centroidInside = r.centroidInside();
        west = r.bounds().west();
        south = r.bounds().south();
        east = r.bounds().east();
        north = r.bounds().north();
        width = r.width();
        height = r.height();
        method = LandMeasurer.METHOD;
        this.calculatedAt = calculatedAt;
    }

    public double getOuterArea() {
        return outerArea;
    }

    public double getHoleArea() {
        return holeArea;
    }

    public double getNetArea() {
        return netArea;
    }

    public double getOuterPerimeter() {
        return outerPerimeter;
    }

    public double getHolePerimeter() {
        return holePerimeter;
    }

    public double getCentroidLatitude() {
        return centroidLatitude;
    }

    public double getCentroidLongitude() {
        return centroidLongitude;
    }

    public boolean isCentroidInside() {
        return centroidInside;
    }

    public Bounds getBounds() {
        return new Bounds(west, south, east, north);
    }

    public double getWidth() {
        return width;
    }

    public double getHeight() {
        return height;
    }

    public String getMethod() {
        return method;
    }

    public Instant getCalculatedAt() {
        return calculatedAt;
    }
}
