package com.kmlmap.platform.field;

import com.kmlmap.exception.ApiException;
import com.kmlmap.platform.core.Db;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Survey plans, photographs and other documents on disk. The type of a file is read from its content, never from
 * its name; stored names are made here; the original is kept exactly as uploaded. What a page shows is a picture
 * made by the server (a PDF page, or a smaller copy of an image), so no uploaded file ever runs in a browser.
 */
@Component
@EnableScheduling
public class DocumentStorage {

    /** What a stored file is. {@code picture}: it can be shown and laid over the map. */
    public enum Type {
        PDF("application/pdf", ".pdf", true), PNG("image/png", ".png", true), JPEG("image/jpeg", ".jpg", true),
        TIFF("image/tiff", ".tif", true), TEXT("text/plain", ".txt", false),
        WORD("application/vnd.openxmlformats-officedocument.wordprocessingml.document", ".docx", false),
        EXCEL("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", ".xlsx", false),
        SOURCE("application/octet-stream", ".src", false);

        final String mediaType;
        final String extension;
        final boolean picture;

        Type(String mediaType, String extension, boolean picture) {
            this.mediaType = mediaType;
            this.extension = extension;
            this.picture = picture;
        }

        public boolean isPicture() {
            return picture;
        }

        public String mediaType() {
            return mediaType;
        }
    }

    public record Stored(String name, Type type, long size, String sha256, int pages) {
    }

    private static final Logger log = LoggerFactory.getLogger(DocumentStorage.class);
    private static final Pattern NAME = Pattern.compile("[0-9a-f-]{36}\\.(pdf|png|jpg|tif|txt|docx|xlsx|src)");
    private static final long MAX_PIXELS = 250_000_000;
    static final int LARGE = 2600;
    static final int SMALL = 520;

    private final Path root;
    private final Path pictures;
    private final Db db;
    private final Object rendering = new Object();

    public DocumentStorage(@Value("${app.documents.storage-dir:data/documents}") Path dir, Db db) throws IOException {
        this.root = dir.toAbsolutePath().normalize();
        this.pictures = root.resolve("pictures");
        this.db = db;
        Files.createDirectories(pictures);
    }

    public Stored store(InputStream in, String originalName, long maxBytes) throws IOException {
        Path temp = Files.createTempFile(root, "incoming-", ".part");
        try {
            MessageDigest digest = sha256();
            try (DigestInputStream source = new DigestInputStream(in, digest); OutputStream out = Files.newOutputStream(temp)) {
                byte[] buffer = new byte[64 * 1024];
                long total = 0;
                for (int n; (n = source.read(buffer)) > 0;) {
                    total += n;
                    if (total > maxBytes) {
                        throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE", "This file is larger than "
                                + maxBytes / (1024 * 1024) + " MB.");
                    }
                    out.write(buffer, 0, n);
                }
            }
            if (Files.size(temp) == 0) {
                throw ApiException.badRequest("EMPTY_FILE", "The file is empty.");
            }
            Type type = detect(temp, originalName);
            int pages = type == Type.PDF ? pdfPages(temp) : 1;
            if (type.picture && type != Type.PDF) {
                size(temp); // refuses damaged pictures
            }
            return keep(temp, type, HexFormat.of().formatHex(digest.digest()), pages);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** Keeps the uploaded source of an imported file; its format was already checked by the import. */
    public Stored storeSource(Path file) throws IOException {
        Path temp = Files.createTempFile(root, "incoming-", ".part");
        try {
            MessageDigest digest = sha256();
            try (InputStream in = new DigestInputStream(Files.newInputStream(file), digest); OutputStream out = Files.newOutputStream(temp)) {
                in.transferTo(out);
            }
            return keep(temp, Type.SOURCE, HexFormat.of().formatHex(digest.digest()), 0);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private Stored keep(Path temp, Type type, String sha256, int pages) throws IOException {
        String name = UUID.randomUUID() + type.extension;
        long size = Files.size(temp);
        Files.move(temp, root.resolve(name), StandardCopyOption.ATOMIC_MOVE);
        return new Stored(name, type, size, sha256, pages);
    }

    public Path resolve(String storedName) {
        if (!NAME.matcher(storedName).matches()) {
            throw new IllegalArgumentException("Not a stored document name");
        }
        Path path = root.resolve(storedName);
        if (!Files.isRegularFile(path)) {
            log.error("The stored document {} is missing.", storedName);
            throw new ApiException(HttpStatus.NOT_FOUND, "CONTENT_MISSING", "The stored copy of this document is missing on the server.");
        }
        return path;
    }

    public void delete(String storedName) {
        try {
            String id = storedName.substring(0, 36);
            Files.deleteIfExists(root.resolve(storedName));
            try (DirectoryStream<Path> made = Files.newDirectoryStream(pictures, id + "*")) {
                for (Path p : made) {
                    Files.deleteIfExists(p);
                }
            }
        } catch (IOException e) {
            log.warn("The document {} could not be deleted yet; it is tried again later.", storedName);
        }
    }

    /** A JPEG of one page (PDF) or of the whole image, turned upright, made once and kept. */
    public Path picture(String storedName, int page, boolean small) {
        Path source = resolve(storedName);
        Path made = pictures.resolve(storedName.substring(0, 36) + "-" + page + (small ? "-s" : "-l") + ".jpg");
        if (Files.exists(made)) {
            return made;
        }
        synchronized (rendering) { // one at a time: pictures of large plans need much memory
            if (Files.exists(made)) {
                return made;
            }
            try {
                BufferedImage image = storedName.endsWith(".pdf") ? renderPdf(source, page, small ? SMALL : LARGE)
                        : readImage(source, small ? SMALL : LARGE);
                Path temp = Files.createTempFile(pictures, "making-", ".part");
                writeJpeg(image, temp, small ? 0.8f : 0.88f);
                Files.move(temp, made, StandardCopyOption.REPLACE_EXISTING);
                return made;
            } catch (IOException | RuntimeException e) {
                if (e instanceof ApiException known) {
                    throw known;
                }
                log.warn("No picture could be made of {} page {}: {}", storedName, page, e.toString());
                throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "UNREADABLE_DOCUMENT", "This page could not be drawn. "
                        + "The file may be damaged; the original can still be downloaded.");
            }
        }
    }

    public int[] pictureSize(String storedName, int page) {
        try {
            return size(picture(storedName, page, false));
        } catch (IOException e) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "UNREADABLE_DOCUMENT", "This page could not be drawn.");
        }
    }

    // ---- Reading -----------------------------------------------------------------------------------

    private static Type detect(Path file, String name) throws IOException {
        byte[] h;
        try (InputStream in = Files.newInputStream(file)) {
            h = in.readNBytes(4096);
        }
        String start = new String(h, 0, Math.min(h.length, 8), StandardCharsets.ISO_8859_1);
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (start.startsWith("%PDF-")) {
            return Type.PDF;
        }
        if (start.startsWith("\u0089PNG")) {
            return Type.PNG;
        }
        if (start.startsWith("\u00ff\u00d8\u00ff")) {
            return Type.JPEG;
        }
        if (start.startsWith("II*\0") || start.startsWith("MM\0*")) {
            return Type.TIFF;
        }
        if (start.startsWith("PK\u0003\u0004")) {
            String content = new String(h, StandardCharsets.ISO_8859_1);
            if (lower.endsWith(".docx") && content.contains("[Content_Types].xml")) {
                return Type.WORD;
            }
            if (lower.endsWith(".xlsx") && content.contains("[Content_Types].xml")) {
                return Type.EXCEL;
            }
        }
        if (lower.endsWith(".txt") || lower.endsWith(".csv")) {
            for (byte b : h) {
                if (b == 0) {
                    throw unsupported();
                }
            }
            return Type.TEXT;
        }
        throw unsupported();
    }

    private static ApiException unsupported() {
        return new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_DOCUMENT", "This file type cannot be added. "
                + "Use PDF, PNG, JPEG or TIFF for plans and photographs, or TXT, CSV, DOCX and XLSX for other documents.");
    }

    private static int pdfPages(Path file) {
        try (PDDocument pdf = Loader.loadPDF(file.toFile())) {
            if (pdf.getNumberOfPages() == 0) {
                throw ApiException.badRequest("EMPTY_FILE", "The PDF has no pages.");
            }
            return pdf.getNumberOfPages();
        } catch (IOException e) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "UNREADABLE_DOCUMENT",
                    "The PDF could not be opened. It may be damaged or protected with a password.");
        }
    }

    private static BufferedImage renderPdf(Path file, int page, int longSide) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(file.toFile())) {
            if (page < 1 || page > pdf.getNumberOfPages()) {
                throw ApiException.notFound("This document has no page " + page + ".");
            }
            var box = pdf.getPage(page - 1).getCropBox();
            float scale = Math.min(longSide / Math.max(box.getWidth(), box.getHeight()), 12);
            return new PDFRenderer(pdf).renderImage(page - 1, scale, ImageType.RGB);
        }
    }

    private static int[] size(Path file) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(file.toFile())) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                throw new IOException("unknown image format");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int w = reader.getWidth(0);
                int h = reader.getHeight(0);
                if ((long) w * h > MAX_PIXELS || w < 1 || h < 1) {
                    throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "IMAGE_TOO_LARGE", "This picture has too many pixels ("
                            + w + " × " + h + "). Save it smaller and try again.");
                }
                return new int[] {w, h};
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof ApiException known) {
                throw known;
            }
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "UNREADABLE_DOCUMENT", "The picture could not be read. The file may be damaged.");
        }
    }

    private static BufferedImage readImage(Path file, int longSide) throws IOException {
        int[] size = size(file);
        BufferedImage source;
        try (ImageInputStream in = ImageIO.createImageInputStream(file.toFile())) {
            ImageReader reader = ImageIO.getImageReaders(in).next();
            try {
                reader.setInput(in, true, true);
                ImageReadParam param = reader.getDefaultReadParam();
                int step = Math.max(1, Math.max(size[0], size[1]) / (longSide * 2)); // skips pixels already while reading
                param.setSourceSubsampling(step, step, 0, 0);
                source = reader.read(0, param);
            } finally {
                reader.dispose();
            }
        }
        int turn = orientation(file);
        double scale = Math.min(1, longSide / (double) Math.max(source.getWidth(), source.getHeight()));
        int w = Math.max(1, (int) Math.round(source.getWidth() * scale));
        int h = Math.max(1, (int) Math.round(source.getHeight() * scale));
        boolean side = turn == 6 || turn == 8;
        BufferedImage out = new BufferedImage(side ? h : w, side ? w : h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, out.getWidth(), out.getHeight());
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        AffineTransform at = new AffineTransform();
        switch (turn) {
            case 3 -> at.rotate(Math.PI, w / 2.0, h / 2.0);
            case 6 -> {
                at.translate(h, 0);
                at.rotate(Math.PI / 2);
            }
            case 8 -> {
                at.translate(0, w);
                at.rotate(-Math.PI / 2);
            }
            default -> { }
        }
        at.scale(w / (double) source.getWidth(), h / (double) source.getHeight());
        g.drawImage(source, at, null);
        g.dispose();
        return out;
    }

    /** The EXIF orientation of a JPEG (phones store turned pictures with a note), or 1. */
    static int orientation(Path file) throws IOException {
        byte[] b;
        try (InputStream in = Files.newInputStream(file)) {
            b = in.readNBytes(128 * 1024);
        }
        if (b.length < 4 || (b[0] & 0xff) != 0xff || (b[1] & 0xff) != 0xd8) {
            return 1;
        }
        int i = 2;
        while (i + 10 < b.length && (b[i] & 0xff) == 0xff) {
            int marker = b[i + 1] & 0xff;
            int length = (b[i + 2] & 0xff) << 8 | b[i + 3] & 0xff;
            if (marker == 0xe1 && b[i + 4] == 'E' && b[i + 5] == 'x' && b[i + 6] == 'i' && b[i + 7] == 'f') {
                int tiff = i + 10;
                if (tiff + 8 > b.length) {
                    return 1;
                }
                boolean little = b[tiff] == 'I';
                int ifd = tiff + number(b, tiff + 4, 4, little);
                int entries = number(b, ifd, 2, little);
                for (int e = 0; e < entries && e < 200; e++) {
                    int at = ifd + 2 + e * 12;
                    if (number(b, at, 2, little) == 0x0112) {
                        int value = number(b, at + 8, 2, little);
                        return value >= 1 && value <= 8 ? value : 1;
                    }
                }
                return 1;
            }
            if (marker == 0xda || length < 2) {
                return 1;
            }
            i += 2 + length;
        }
        return 1;
    }

    private static int number(byte[] b, int at, int bytes, boolean little) {
        if (at < 0 || at + bytes > b.length) {
            return 0;
        }
        int v = 0;
        for (int i = 0; i < bytes; i++) {
            v = v << 8 | b[little ? at + bytes - 1 - i : at + i] & 0xff;
        }
        return v;
    }

    private static void writeJpeg(BufferedImage image, Path to, float quality) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (ImageOutputStream out = ImageIO.createImageOutputStream(to.toFile())) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.setOutput(out);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- Cleaning up -------------------------------------------------------------------------------

    /**
     * Deleting a KML file or an account deletes its document records in the database; this removes their files.
     * Only names made by this class in this folder are looked at, and nothing younger than an hour.
     */
    @Scheduled(initialDelay = 60_000, fixedDelay = 900_000)
    public void removeFilesWithoutRecord() {
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(root)) {
            Instant old = Instant.now().minus(Duration.ofHours(1));
            int removed = 0;
            for (Path p : entries) {
                String name = p.getFileName().toString();
                if (NAME.matcher(name).matches() && Files.getLastModifiedTime(p).toInstant().isBefore(old)
                        && db.count("SELECT (SELECT COUNT(*) FROM land_documents WHERE stored_name = ?) "
                        + "+ (SELECT COUNT(*) FROM import_sources WHERE stored_name = ?)", name, name) == 0) {
                    delete(name);
                    removed++;
                }
            }
            if (removed > 0) {
                log.info("Removed {} stored document(s) whose land was deleted.", removed);
            }
        } catch (IOException | RuntimeException e) {
            log.warn("The document folder could not be checked: {}", e.toString());
        }
    }
}
