package com.kmlmap.service;

import com.kmlmap.entity.KmlFile;
import com.kmlmap.repository.KmlFileRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * At every start, compares the database records with the files in the upload
 * folder and reports any difference in the log. Nothing is deleted: a record
 * without its file is shown in the list as "file missing" (it can be deleted
 * there); a file without a record is left in place for the administrator.
 */
@Component
public class StorageConsistencyCheck implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StorageConsistencyCheck.class);

    private final KmlFileRepository files;
    private final KmlStorageService storage;

    public StorageConsistencyCheck(KmlFileRepository files, KmlStorageService storage) {
        this.files = files;
        this.storage = storage;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            Set<String> stored = new HashSet<>();
            try (DirectoryStream<Path> entries = Files.newDirectoryStream(storage.root(), "*.kml")) {
                for (Path entry : entries) {
                    String name = entry.getFileName().toString();
                    if (KmlStorageService.isStoredName(name)) {
                        stored.add(name.substring(0, name.length() - 4));
                    }
                }
            }
            List<KmlFile> records = files.findAll();
            int missing = 0;
            for (KmlFile record : records) {
                if (!stored.remove(record.getId())) {
                    missing++;
                    log.error("Stored file missing for \"{}\" ({}.kml). It is shown as missing; delete it in the "
                            + "list and upload it again.", record.getOriginalFileName(), record.getId());
                }
            }
            for (String extra : stored) {
                log.warn("The upload folder contains {}.kml, which has no database record. It is not shown and was "
                        + "left in place.", extra);
            }
            log.info("Storage check: {} files in the database, {} missing stored files, {} stored files without "
                    + "a record.", records.size(), missing, stored.size());
        } catch (IOException | RuntimeException e) {
            // The application still works; the problem is reported, not hidden.
            log.error("The storage check at startup could not be completed.", e);
        }
    }
}
