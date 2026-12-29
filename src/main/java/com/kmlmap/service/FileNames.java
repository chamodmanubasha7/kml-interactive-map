package com.kmlmap.service;

import java.util.Locale;
import java.util.regex.Pattern;

/** Helpers for the file names that users upload, and for showing file sizes. */
public final class FileNames {

    /** Longest file name that is kept (in characters). */
    public static final int MAX_LENGTH = 255;
    public static final String FALLBACK_NAME = "unnamed.kml";

    /** Control characters, invisible formatting characters (such as right-to-left override) and unassigned ones. */
    private static final Pattern UNSAFE_CHARACTERS = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Co}\\p{Cn}]");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern TRAILING_ZERO = Pattern.compile("\\.0$");

    private FileNames() {
    }

    /**
     * The user's file name, cleaned for display: without any folder part,
     * without invisible or control characters, at most 255 characters.
     * It is only ever shown as text; files are stored under generated names.
     */
    public static String displayName(String originalFileName) {
        if (originalFileName == null) {
            return FALLBACK_NAME;
        }
        String name = originalFileName;
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = UNSAFE_CHARACTERS.matcher(name).replaceAll("");
        name = WHITESPACE.matcher(name).replaceAll(" ").strip();
        if (name.isEmpty() || name.equals(".") || name.equals("..")) {
            return FALLBACK_NAME;
        }
        if (name.length() > MAX_LENGTH) {
            int dot = name.lastIndexOf('.');
            String extension = dot > 0 && name.length() - dot <= 10 ? name.substring(dot) : "";
            int keep = MAX_LENGTH - extension.length() - 1;
            if (Character.isHighSurrogate(name.charAt(keep - 1))) {
                keep--;
            }
            name = name.substring(0, keep) + "…" + extension;
        }
        return name;
    }

    /** True when the name ends with the given extension (".kml"), ignoring upper/lower case. */
    public static boolean hasExtension(String name, String extension) {
        return name.toLowerCase(Locale.ROOT).endsWith(extension);
    }

    /** A file size for people: "850 bytes", "1.5 KB", "12 MB" (one decimal at most, none when it is 0). */
    public static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + (bytes == 1 ? " byte" : " bytes");
        }
        double value = bytes / 1024.0;
        String[] units = {"KB", "MB", "GB", "TB"};
        int unit = 0;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }
        String number = value >= 100
                ? String.valueOf(Math.round(value))
                : TRAILING_ZERO.matcher(String.format(Locale.ROOT, "%.1f", value)).replaceFirst("");
        return number + " " + units[unit];
    }
}
