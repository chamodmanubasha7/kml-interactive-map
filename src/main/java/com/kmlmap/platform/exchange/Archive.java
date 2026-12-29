package com.kmlmap.platform.exchange;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

/** Reads ZIP files into memory with limits on entries and unpacked size; nothing is ever unpacked to disk. */
final class Archive {

    private static final int MAX_ENTRIES = 2000;
    private static final long MAX_UNPACKED = 200L * 1024 * 1024;

    private Archive() {
    }

    /** The files {@code wanted} accepts, by name; every other file's name is given with null content. */
    static Map<String, byte[]> read(Path file, Predicate<String> wanted) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        long total = 0;
        byte[] buffer = new byte[64 * 1024];
        try (InputStream in = Files.newInputStream(file); ZipInputStream zip = new ZipInputStream(in)) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) {
                if (out.size() >= MAX_ENTRIES) {
                    throw ImportService.refused("ARCHIVE_TOO_LARGE", "The archive has more than " + MAX_ENTRIES + " files.");
                }
                if (e.isDirectory() || e.getName().startsWith("__MACOSX/")) {
                    continue;
                }
                boolean keep = wanted.test(e.getName());
                java.io.ByteArrayOutputStream content = new java.io.ByteArrayOutputStream();
                for (int n; (n = zip.read(buffer)) > 0;) {
                    total += n;
                    if (total > MAX_UNPACKED) {
                        throw ImportService.refused("ARCHIVE_TOO_LARGE", "The unpacked archive is larger than " + MAX_UNPACKED / (1024 * 1024) + " MB.");
                    }
                    if (keep) {
                        content.write(buffer, 0, n);
                    }
                }
                out.put(e.getName(), keep ? content.toByteArray() : null);
            }
        } catch (ZipException | IllegalArgumentException e) {
            throw ImportService.refused("DAMAGED_ARCHIVE", "The ZIP archive is damaged or encrypted and cannot be read.");
        }
        if (out.isEmpty()) {
            throw ImportService.refused("DAMAGED_ARCHIVE", "The ZIP archive is empty or damaged.");
        }
        return out;
    }
}
