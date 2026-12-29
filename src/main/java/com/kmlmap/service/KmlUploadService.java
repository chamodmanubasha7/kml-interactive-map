package com.kmlmap.service;

import com.kmlmap.config.KmlProperties;
import com.kmlmap.dto.KmlFileResponse;
import com.kmlmap.exception.ApiException;
import com.kmlmap.exception.InvalidKmlException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

/**
 * Accepts an uploaded KML file: checks its name, size and content, and only
 * then stores it. A file that fails any check is deleted again, and the user
 * gets a message that says what is wrong.
 */
@Service
public class KmlUploadService {

    public static final String EXTENSION = ".kml";
    private static final Logger log = LoggerFactory.getLogger(KmlUploadService.class);
    private static final byte[] ZIP_SIGNATURE = {'P', 'K', 3, 4};

    private final KmlProperties properties;
    private final KmlStorageService storage;
    private final KmlParser parser;
    private final KmlFileRecords records;
    private final LandAnalyzer lands;

    public KmlUploadService(KmlProperties properties, KmlStorageService storage, KmlParser parser,
                            KmlFileRecords records, LandAnalyzer lands) {
        this.properties = properties;
        this.storage = storage;
        this.parser = parser;
        this.records = records;
        this.lands = lands;
    }

    /** Stores the file as the property of the account {@code ownerId}. */
    public KmlFileResponse upload(MultipartFile file, long ownerId) {
        String name = FileNames.displayName(file.getOriginalFilename());
        if (FileNames.hasExtension(name, ".kmz")) {
            throw kmzNotSupported(name);
        }
        if (!FileNames.hasExtension(name, EXTENSION)) {
            throw new InvalidKmlException("INVALID_FILE_TYPE",
                    "\"" + name + "\" is not a KML file. Only files ending in .kml can be uploaded.");
        }
        if (file.isEmpty()) {
            throw new InvalidKmlException("EMPTY_FILE", "The file \"" + name + "\" is empty.");
        }
        long maxBytes = properties.maxFileSize().toBytes();
        if (file.getSize() > maxBytes) {
            throw fileTooLarge(name, file.getSize(), maxBytes);
        }

        KmlStorageService.ReceivedFile received;
        try (InputStream in = file.getInputStream()) {
            received = storage.receive(in, maxBytes);
        } catch (IOException e) {
            throw storageProblem("receive", name, e);
        }

        boolean kept = false;
        try {
            if (startsWithZipSignature(received.path())) {
                throw kmzNotSupported(name);
            }
            KmlSummary summary = parser.parse(received.path(), properties.maxPlacemarks());
            records.findBySha256(ownerId, received.sha256()).ifPresent(existing -> {
                throw duplicate(name, existing);
            });
            String storedName = storage.store(received);
            kept = true;
            String id = storedName.substring(0, storedName.length() - EXTENSION.length());
            KmlFileResponse saved = saveRecord(ownerId, id, storedName, name, received, summary);
            log.info("Stored \"{}\" as {} ({}, {} placemarks, {} warnings).", name, storedName,
                    FileNames.formatSize(received.size()), summary.featureCount(), summary.warnings().size());
            // Never fails the upload: a problem is logged and the analysis is tried again at the next start.
            lands.analyzeUploaded(id);
            return saved;
        } catch (IOException e) {
            throw storageProblem("store", name, e);
        } finally {
            if (!kept) {
                storage.discard(received);
            }
        }
    }

    /** Saves the database record; without it the stored file would be invisible, so it is deleted again. */
    private KmlFileResponse saveRecord(long ownerId, String id, String storedName, String name,
                                       KmlStorageService.ReceivedFile received, KmlSummary summary) {
        try {
            return records.create(ownerId, id, name, received.size(), received.sha256(), summary);
        } catch (RuntimeException e) {
            try {
                storage.delete(storedName);
            } catch (IOException deleteError) {
                e.addSuppressed(deleteError);
                log.error("Could not delete {} after its record failed to save.", storedName, deleteError);
            }
            if (e instanceof DataIntegrityViolationException) {
                // The same content was uploaded at the same moment by another request.
                KmlFileResponse other = records.findBySha256(ownerId, received.sha256()).orElse(null);
                if (other != null) {
                    throw duplicate(name, other);
                }
            }
            throw e;
        }
    }

    private static ApiException duplicate(String name, KmlFileResponse existing) {
        return new ApiException(HttpStatus.CONFLICT, "DUPLICATE_FILE", "\"" + name + "\" has exactly the same "
                + "content as \"" + existing.originalFileName() + "\", which is already uploaded.",
                Map.of("existingId", existing.id(), "existingFileName", existing.originalFileName()));
    }

    private static ApiException fileTooLarge(String name, long size, long maxBytes) {
        String limit = FileNames.formatSize(maxBytes);
        String actual = FileNames.formatSize(size);
        String message = actual.equals(limit)
                ? "\"" + name + "\" is larger than the upload limit of " + limit + "."
                : "\"" + name + "\" is " + actual + "; the largest file that can be uploaded is " + limit + ".";
        return new ApiException(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE", message);
    }

    private static InvalidKmlException kmzNotSupported(String name) {
        return new InvalidKmlException("KMZ_NOT_SUPPORTED", "\"" + name + "\" is a zipped KML file (KMZ). "
                + "Unzip it and upload the .kml file inside (often called doc.kml).");
    }

    private static boolean startsWithZipSignature(Path path) throws IOException {
        try (InputStream in = Files.newInputStream(path)) {
            byte[] head = in.readNBytes(ZIP_SIGNATURE.length);
            return Arrays.equals(head, ZIP_SIGNATURE);
        }
    }

    private static ApiException storageProblem(String action, String name, IOException e) {
        log.error("Could not {} the upload \"{}\".", action, name, e);
        return new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_ERROR",
                "The file could not be saved on the server. The details are in the server log.");
    }
}
