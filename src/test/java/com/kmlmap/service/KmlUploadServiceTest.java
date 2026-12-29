package com.kmlmap.service;

import com.kmlmap.config.KmlProperties;
import com.kmlmap.dto.KmlFileResponse;
import com.kmlmap.exception.ApiException;
import com.kmlmap.exception.InvalidKmlException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KmlUploadServiceTest {

    private static final String UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    @TempDir
    Path storageDir;

    private static final long OWNER = 7;
    private static final long OTHER_OWNER = 8;

    private KmlStorageService storage;
    private KmlUploadService service;
    private FakeRecords records;
    private final List<String> analyzed = new java.util.ArrayList<>();

    /** Keeps the records in memory, like the database would. */
    static final class FakeRecords implements KmlFileRecords {
        final Map<String, KmlFileResponse> bySha = new LinkedHashMap<>();
        boolean failNextCreate;

        @Override
        public Optional<KmlFileResponse> findBySha256(long ownerId, String sha256) {
            return Optional.ofNullable(bySha.get(ownerId + "/" + sha256));
        }

        @Override
        public KmlFileResponse create(long ownerId, String id, String originalFileName, long sizeBytes, String sha256,
                                      KmlSummary s) {
            if (failNextCreate) {
                failNextCreate = false;
                throw new IllegalStateException("database unavailable");
            }
            KmlFileResponse r = new KmlFileResponse(id, originalFileName, s.documentName(), sizeBytes, sha256,
                    Instant.now(), s.featureCount(), s.pointCount(), s.lineCount(), s.polygonCount(),
                    s.mixedCount(), s.noLocationCount(), s.bounds(), s.warnings(), true, true, 0);
            bySha.put(ownerId + "/" + sha256, r);
            return r;
        }
    }

    @BeforeEach
    void setUp() throws IOException {
        KmlProperties properties = new KmlProperties(storageDir, DataSize.ofKilobytes(64), 1000);
        storage = new KmlStorageService(properties);
        records = new FakeRecords();
        service = new KmlUploadService(properties, storage, new KmlParser(), records, analyzed::add);
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = KmlUploadServiceTest.class.getResourceAsStream("/kml/" + name)) {
            assertThat(in).as("test file %s", name).isNotNull();
            return in.readAllBytes();
        }
    }

    private static MockMultipartFile upload(String fileName, byte[] content) {
        return new MockMultipartFile("file", fileName, "application/vnd.google-earth.kml+xml", content);
    }

    /** Files in the storage folder (without the .incoming folder for uploads in progress). */
    private List<String> storedFiles() throws IOException {
        try (Stream<Path> files = Files.list(storageDir)) {
            return files.map(p -> p.getFileName().toString()).filter(n -> !n.equals(".incoming")).toList();
        }
    }

    private List<Path> unfinishedUploads() throws IOException {
        try (Stream<Path> files = Files.list(storageDir.resolve(".incoming"))) {
            return files.toList();
        }
    }

    @Test
    void storesAValidFileUnderAGeneratedName() throws Exception {
        byte[] content = resource("world-landmarks.kml");
        KmlFileResponse saved = service.upload(upload("world-landmarks.kml", content), OWNER);

        assertThat(saved.id()).matches(UUID_PATTERN);
        assertThat(saved.originalFileName()).isEqualTo("world-landmarks.kml");
        assertThat(saved.documentName()).isEqualTo("World Landmarks");
        assertThat(saved.featureCount()).isEqualTo(10);
        assertThat(saved.sizeBytes()).isEqualTo(content.length);
        assertThat(saved.sha256()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)));
        assertThat(storageDir.resolve(saved.id() + ".kml")).exists().hasBinaryContent(content);
        assertThat(storedFiles()).containsExactly(saved.id() + ".kml");
        assertThat(unfinishedUploads()).isEmpty();
    }

    @Test
    void usesTheUploadedNameOnlyAsALabel() throws Exception {
        KmlFileResponse saved = service.upload(upload("../../outside.kml", resource("world-landmarks.kml")), OWNER);

        assertThat(saved.originalFileName()).isEqualTo("outside.kml");
        assertThat(storageDir.getParent().resolve("outside.kml")).doesNotExist();
        assertThat(storageDir.getParent().getParent().resolve("outside.kml")).doesNotExist();
        assertThat(storedFiles()).containsExactly(saved.id() + ".kml");
    }

    @Test
    void refusesOtherFileTypes() throws Exception {
        InvalidKmlException e = assertThrows(InvalidKmlException.class,
                () -> service.upload(upload("notes.txt", resource("world-landmarks.kml")), OWNER));
        assertThat(e.getCode()).isEqualTo("INVALID_FILE_TYPE");
        assertThat(storedFiles()).isEmpty();
    }

    @Test
    void explainsKmzFiles() throws Exception {
        assertThat(assertThrows(InvalidKmlException.class,
                () -> service.upload(upload("parcels.kmz", resource("world-landmarks.kml")), OWNER)).getCode())
                .isEqualTo("KMZ_NOT_SUPPORTED");

        ByteArrayOutputStream zip = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(zip)) {
            out.putNextEntry(new ZipEntry("doc.kml"));
            out.write(resource("world-landmarks.kml"));
            out.closeEntry();
        }
        InvalidKmlException renamed = assertThrows(InvalidKmlException.class,
                () -> service.upload(upload("renamed.kml", zip.toByteArray()), OWNER));
        assertThat(renamed.getCode()).isEqualTo("KMZ_NOT_SUPPORTED");
        assertThat(storedFiles()).isEmpty();
        assertThat(unfinishedUploads()).isEmpty();
    }

    @Test
    void refusesEmptyFiles() {
        InvalidKmlException e = assertThrows(InvalidKmlException.class,
                () -> service.upload(upload("empty.kml", new byte[0]), OWNER));
        assertThat(e.getCode()).isEqualTo("EMPTY_FILE");
    }

    @Test
    void refusesFilesAboveTheLimit() throws Exception {
        ApiException e = assertThrows(ApiException.class,
                () -> service.upload(upload("big.kml", new byte[64 * 1024 + 1]), OWNER));
        assertThat(e.getStatus()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
        assertThat(e.getCode()).isEqualTo("FILE_TOO_LARGE");
        assertThat(e.getMessage()).contains("64 KB");
        assertThat(storedFiles()).isEmpty();
    }

    @Test
    void stopsReceivingAtTheLimit() throws Exception {
        ApiException e = assertThrows(ApiException.class,
                () -> storage.receive(new ByteArrayInputStream(new byte[100]), 50));
        assertThat(e.getStatus()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
        assertThat(unfinishedUploads()).isEmpty();
    }

    @Test
    void leavesNothingBehindWhenTheContentIsInvalid() throws Exception {
        for (String file : List.of("broken.kml", "xxe.kml", "not-kml.kml", "no-placemarks.kml")) {
            assertThrows(InvalidKmlException.class, () -> service.upload(upload(file, resource(file)), OWNER), file);
        }
        assertThat(storedFiles()).isEmpty();
        assertThat(unfinishedUploads()).isEmpty();
    }

    @Test
    void acceptsOnlyGeneratedNamesWhenResolvingFiles() {
        assertThrows(IllegalArgumentException.class, () -> storage.resolve("../secret.kml"));
        assertThrows(IllegalArgumentException.class, () -> storage.resolve(".incoming"));
        assertThrows(IllegalArgumentException.class, () -> storage.resolve("3f2a1c9e-0000-0000-0000-00000000000g.kml"));
        assertThat(storage.resolve("3f2a1c9e-1b2c-4d5e-8f90-a1b2c3d4e5f6.kml").getParent()).isEqualTo(storage.root());
    }

    @Test
    void refusesTheSameContentTwice() throws Exception {
        byte[] content = resource("world-landmarks.kml");
        KmlFileResponse first = service.upload(upload("world-landmarks.kml", content), OWNER);

        ApiException e = assertThrows(ApiException.class, () -> service.upload(upload("copy.kml", content), OWNER));
        assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(e.getCode()).isEqualTo("DUPLICATE_FILE");
        assertThat(e.getDetails()).containsEntry("existingId", first.id());
        assertThat(storedFiles()).containsExactly(first.id() + ".kml");
        assertThat(unfinishedUploads()).isEmpty();
    }

    @Test
    void letsAnotherAccountUploadTheSameContent() throws Exception {
        byte[] content = resource("world-landmarks.kml");
        KmlFileResponse mine = service.upload(upload("world-landmarks.kml", content), OWNER);
        KmlFileResponse theirs = service.upload(upload("world-landmarks.kml", content), OTHER_OWNER);
        assertThat(theirs.id()).isNotEqualTo(mine.id());
        assertThat(storedFiles()).containsExactlyInAnyOrder(mine.id() + ".kml", theirs.id() + ".kml");
    }

    @Test
    void removesTheStoredFileWhenTheRecordCannotBeSaved() throws Exception {
        records.failNextCreate = true;
        assertThrows(IllegalStateException.class,
                () -> service.upload(upload("world-landmarks.kml", resource("world-landmarks.kml")), OWNER));
        assertThat(storedFiles()).isEmpty();
        assertThat(unfinishedUploads()).isEmpty();
    }
}
