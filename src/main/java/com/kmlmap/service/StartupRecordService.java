package com.kmlmap.service;

import com.kmlmap.dto.StartupHistoryResponse;
import com.kmlmap.entity.StartupRecord;
import com.kmlmap.repository.StartupRecordRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Saves one {@link StartupRecord} each time the application starts and
 * reads the history back.
 */
@Service
public class StartupRecordService {

    private static final Logger log = LoggerFactory.getLogger(StartupRecordService.class);

    private final StartupRecordRepository repository;
    private final String version;

    public StartupRecordService(StartupRecordRepository repository, ObjectProvider<BuildProperties> buildProperties) {
        this.repository = repository;
        BuildProperties build = buildProperties.getIfAvailable();
        this.version = build != null ? build.getVersion() : "development";
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void recordStartup() {
        StartupRecord saved = repository.save(new StartupRecord(Instant.now(), version, Runtime.version().toString()));
        log.info("Database connection verified: saved startup record #{} ({} starts recorded in total).",
                saved.getId(), repository.count());
    }

    @Transactional(readOnly = true)
    public StartupHistoryResponse history() {
        return new StartupHistoryResponse(repository.count(),
                repository.findTop10ByOrderByIdDesc().stream().map(StartupHistoryResponse.Entry::from).toList());
    }
}
