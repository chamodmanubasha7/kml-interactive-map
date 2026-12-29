package com.kmlmap.service;

import com.kmlmap.config.KmlProperties;
import com.kmlmap.exception.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Keeps the uploaded KML files on disk.
 *
 * <ul>
 *   <li>Every file gets a new name made by the server, such as
 *       {@code 3f2a...-....kml}. The name the user's computer sent is never used
 *       as a path, so names like {@code ../../etc/passwd} cannot reach other folders
 *       (path traversal).</li>
 *   <li>An upload is first written to a temporary file in {@code .incoming/};
 *       only a fully received and checked file is moved to its final name, in one
 *       step. A half-written file therefore never appears in the storage.</li>
 * </ul>
 */
@Service
public class KmlStorageService {

    private static final Logger log = LoggerFactory.getLogger(KmlStorageService.class);
    private static final Pattern STORED_NAME =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.kml");
    private static final String INCOMING_FOLDER = ".incoming";

    private final Path root;
    private final Path incoming;

    public KmlStorageService(KmlProperties properties) throws IOException {
        this.root = properties.storageDir().toAbsolutePath().normalize();
        this.incoming = root.resolve(INCOMING_FOLDER);
        Files.createDirectories(incoming);
        if (!Files.isWritable(root) || !Files.isWritable(incoming)) {
            throw new IllegalStateException("The upload folder " + root + " is not writable. "
                    + "Check APP_STORAGE_DIR and the folder's permissions.");
        }
        removeLeftoverUploads();
        log.info("KML files are stored in {}", root);
    }

    /** A received upload in the temporary folder, with its size and SHA-256 checksum. */
    public record ReceivedFile(Path path, long size, String sha256) {
    }

    /** The folder that holds the stored files. */
    public Path root() {
        return root;
    }

    /**
     * Copies an upload into a temporary file and computes its SHA-256 checksum.
     * Stops with "file too large" as soon as more than {@code maxBytes} arrive.
     */
    public ReceivedFile receive(InputStream in, long maxBytes) throws IOException {
        Path temp = Files.createTempFile(incoming, "upload-", ".part");
        try {
            MessageDigest sha256 = newSha256();
            long total = 0;
            byte[] buffer = new byte[64 * 1024];
            try (OutputStream out = Files.newOutputStream(temp)) {
                int read;
                while ((read = in.read(buffer)) != -1) {
                    total += read;
                    if (total > maxBytes) {
                        throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE",
                                "The file is larger than the upload limit of " + FileNames.formatSize(maxBytes) + ".");
                    }
                    sha256.update(buffer, 0, read);
                    out.write(buffer, 0, read);
                }
            }
            return new ReceivedFile(temp, total, HexFormat.of().formatHex(sha256.digest()));
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(temp);
            throw e;
        }
    }

    /** Moves a received file to its final place under a new server-made name, and returns that name. */
    public String store(ReceivedFile received) throws IOException {
        String storedName = UUID.randomUUID() + ".kml";
        Files.move(received.path(), resolve(storedName), StandardCopyOption.ATOMIC_MOVE);
        return storedName;
    }

    /** Deletes a received file that will not be kept (for example because it is not valid KML). */
    public void discard(ReceivedFile received) {
        try {
            Files.deleteIfExists(received.path());
        } catch (IOException e) {
            log.warn("Could not delete the temporary upload {}: {}", received.path().getFileName(), e.getMessage());
        }
    }

    /** True when {@code storedName} has the form of a name made by {@link #store}. */
    public static boolean isStoredName(String storedName) {
        return storedName != null && STORED_NAME.matcher(storedName).matches();
    }

    /**
     * The path of a stored file. Only names made by {@link #store} are accepted,
     * so the result is always a file directly inside the storage folder.
     */
    public Path resolve(String storedName) {
        if (!isStoredName(storedName)) {
            throw new IllegalArgumentException("Not a stored KML file name: " + storedName);
        }
        Path path = root.resolve(storedName).normalize();
        if (!root.equals(path.getParent())) {
            throw new IllegalArgumentException("Stored file outside the storage folder: " + storedName);
        }
        return path;
    }

    public boolean exists(String storedName) {
        return Files.isRegularFile(resolve(storedName));
    }

    /** Deletes a stored file; returns false when it did not exist. */
    public boolean delete(String storedName) throws IOException {
        return Files.deleteIfExists(resolve(storedName));
    }

    /** Uploads that were interrupted (server stopped while receiving) leave temporary files behind. */
    private void removeLeftoverUploads() throws IOException {
        int removed = 0;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(incoming, "upload-*.part")) {
            for (Path file : files) {
                Files.deleteIfExists(file);
                removed++;
            }
        }
        if (removed > 0) {
            log.info("Removed {} unfinished upload(s) from an earlier run.", removed);
        }
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is missing from this Java runtime", e);
        }
    }
}
