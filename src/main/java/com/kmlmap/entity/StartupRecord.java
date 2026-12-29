package com.kmlmap.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * One application start (table {@code startup_records}).
 */
@Entity
@Table(name = "startup_records")
public class StartupRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "app_version", nullable = false, length = 40)
    private String appVersion;

    @Column(name = "java_version", nullable = false, length = 40)
    private String javaVersion;

    /** Required by JPA. */
    protected StartupRecord() {
    }

    public StartupRecord(Instant startedAt, String appVersion, String javaVersion) {
        this.startedAt = startedAt;
        this.appVersion = appVersion;
        this.javaVersion = javaVersion;
    }

    public Long getId() {
        return id;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public String getAppVersion() {
        return appVersion;
    }

    public String getJavaVersion() {
        return javaVersion;
    }
}
