package com.kmlmap.service;

import com.kmlmap.dto.Bounds;

import java.util.Arrays;
import java.util.List;

/**
 * Reading KML coordinates exactly the way the toGeoJSON library does in the
 * browser, so that the server and the map agree on every coordinate.
 *
 * <p>KML writes a coordinate as {@code longitude,latitude[,altitude]}; several
 * coordinates are separated by whitespace. toGeoJSON reads each number with
 * JavaScript's {@code Number.parseFloat}, which {@link #parseFloat} reproduces.</p>
 */
final class KmlCoordinates {

    /** Longer number texts are never meaningful; only their beginning is read. */
    static final int MAX_NUMBER_LENGTH = 400;

    private KmlCoordinates() {
    }

    /** The characters that JavaScript's {@code \s} matches (toGeoJSON splits coordinates at them). */
    static boolean isJsSpace(char c) {
        return switch (c) {
            case '\t', '\n', '\u000B', '\f', '\r', ' ', '\u00A0', '\u1680', '\u2028', '\u2029',
                 '\u202F', '\u205F', '\u3000', '\uFEFF' -> true;
            default -> c >= '\u2000' && c <= '\u200A';
        };
    }

    /** The same result as JavaScript's {@code Number.parseFloat(text)}: the number at the start of the text, or NaN. */
    static double parseFloat(CharSequence text) {
        int n = text.length();
        int i = 0;
        while (i < n && isJsSpace(text.charAt(i))) {
            i++;
        }
        int start = i;
        if (i < n && (text.charAt(i) == '+' || text.charAt(i) == '-')) {
            i++;
        }
        if (startsWith(text, i, "Infinity")) {
            return text.charAt(start) == '-' ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        }
        int intStart = i;
        while (i < n && isDigit(text.charAt(i))) {
            i++;
        }
        boolean hasIntDigits = i > intStart;
        boolean hasFractionDigits = false;
        if (i < n && text.charAt(i) == '.') {
            int j = i + 1;
            while (j < n && isDigit(text.charAt(j))) {
                j++;
            }
            hasFractionDigits = j > i + 1;
            if (hasIntDigits || hasFractionDigits) {
                i = j;
            }
        }
        if (!hasIntDigits && !hasFractionDigits) {
            return Double.NaN;
        }
        if (i < n && (text.charAt(i) == 'e' || text.charAt(i) == 'E')) {
            int j = i + 1;
            if (j < n && (text.charAt(j) == '+' || text.charAt(j) == '-')) {
                j++;
            }
            int exponentStart = j;
            while (j < n && isDigit(text.charAt(j))) {
                j++;
            }
            if (j > exponentStart) {
                i = j;
            }
        }
        return Double.parseDouble(text.subSequence(start, i).toString());
    }

    /** A coordinate can be drawn when both numbers are finite and inside the valid range. */
    static boolean isUsable(double longitude, double latitude) {
        return Double.isFinite(longitude) && Double.isFinite(latitude)
                && longitude >= -180 && longitude <= 180 && latitude >= -90 && latitude <= 90;
    }

    /** toGeoJSON reads a gx:coord ("lon lat alt") with {@code text.split(" ").map(Number.parseFloat)}. */
    static double[] parseTrackCoordinate(String text) {
        String[] parts = text.split(" ", -1);
        double[] values = new double[parts.length];
        for (int i = 0; i < parts.length; i++) {
            values[i] = parseFloat(parts[i]);
        }
        return values;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean startsWith(CharSequence text, int offset, String prefix) {
        if (text.length() - offset < prefix.length()) {
            return false;
        }
        for (int k = 0; k < prefix.length(); k++) {
            if (text.charAt(offset + k) != prefix.charAt(k)) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameValues(double[] a, int aLength, double[] b, int bLength) {
        if (aLength != bLength) {
            return false;
        }
        for (int k = 0; k < aLength; k++) {
            if (a[k] != b[k]) {
                return false;
            }
        }
        return true;
    }

    // ---- Readers for the text inside XML elements ---------------------------------------------

    /** Receives the text of an XML element, possibly in several pieces. */
    interface TextSink {
        void text(char[] chars, int start, int length);
    }

    /** Keeps the first characters of an element's text (names, descriptions, gx:coord values). */
    static final class TextCapture implements TextSink {
        private final StringBuilder text = new StringBuilder();
        private final int limit;

        TextCapture(int limit) {
            this.limit = limit;
        }

        @Override
        public void text(char[] chars, int start, int length) {
            int room = limit - text.length();
            if (room > 0) {
                text.append(chars, start, Math.min(room, length));
            }
        }

        String value() {
            return text.toString();
        }
    }

    /**
     * toGeoJSON's {@code coord1()} for a Point: removes all whitespace, splits the
     * text at commas, reads each part as a number and keeps the first three numbers.
     */
    static final class PointReader implements TextSink {
        private final StringBuilder part = new StringBuilder();
        private final double[] values = new double[3];
        private int count;
        private boolean sawText;
        private boolean finished;

        @Override
        public void text(char[] chars, int start, int length) {
            for (int i = start, end = start + length; i < end; i++) {
                char c = chars[i];
                if (isJsSpace(c)) {
                    continue;
                }
                sawText = true;
                if (c == ',') {
                    flushPart();
                } else if (part.length() < MAX_NUMBER_LENGTH) {
                    part.append(c);
                }
            }
        }

        private void flushPart() {
            if (count < 3) {
                double value = parseFloat(part);
                if (!Double.isNaN(value)) {
                    values[count++] = value;
                }
            }
            part.setLength(0);
        }

        /** The numbers that were read (0 to 3 of them). */
        double[] finish() {
            if (!finished) {
                finished = true;
                flushPart();
            }
            return Arrays.copyOf(values, count);
        }

        boolean sawText() {
            return sawText;
        }
    }

    /**
     * toGeoJSON's {@code coord()} for lines and polygon rings: splits the text at
     * whitespace; each piece is read like a Point and kept when it has at least
     * two numbers. Pieces with fewer numbers are reported as unreadable.
     */
    static final class TupleReader implements TextSink {
        private final PositionStats target;
        private final StringBuilder part = new StringBuilder();
        private final double[] values = new double[3];
        private int count;
        private boolean inToken;

        TupleReader(PositionStats target) {
            this.target = target;
        }

        @Override
        public void text(char[] chars, int start, int length) {
            for (int i = start, end = start + length; i < end; i++) {
                char c = chars[i];
                if (isJsSpace(c)) {
                    if (inToken) {
                        endToken();
                    }
                    continue;
                }
                inToken = true;
                if (c == ',') {
                    flushPart();
                } else if (part.length() < MAX_NUMBER_LENGTH) {
                    part.append(c);
                }
            }
        }

        void finish() {
            if (inToken) {
                endToken();
            }
        }

        private void flushPart() {
            if (count < 3) {
                double value = parseFloat(part);
                if (!Double.isNaN(value)) {
                    values[count++] = value;
                }
            }
            part.setLength(0);
        }

        private void endToken() {
            flushPart();
            if (count >= 2) {
                target.tuple(values, count);
            } else {
                target.unreadable();
            }
            count = 0;
            inToken = false;
        }
    }

    /** Counts, extent and first/last coordinates of a line, a polygon ring or a track. */
    static final class PositionStats {
        /** Readable coordinates (what toGeoJSON keeps). */
        int entries;
        /** Coordinates inside the valid range (what the map draws). */
        int usable;
        /** Unreadable coordinates plus readable ones outside the valid range. */
        int invalid;
        /** When set, every usable coordinate is also kept here (land polygons). */
        List<double[]> kept;

        private double[] firstEntry;
        private final double[] lastEntry = new double[3];
        private int lastEntryLength;
        private double[] firstUsable;
        private final double[] lastUsable = new double[3];
        private int lastUsableLength;
        private double west = Double.POSITIVE_INFINITY;
        private double south = Double.POSITIVE_INFINITY;
        private double east = Double.NEGATIVE_INFINITY;
        private double north = Double.NEGATIVE_INFINITY;

        /** A readable coordinate with 2 or 3 numbers. */
        void tuple(double[] values, int count) {
            entries++;
            if (firstEntry == null) {
                firstEntry = Arrays.copyOf(values, count);
            }
            System.arraycopy(values, 0, lastEntry, 0, count);
            lastEntryLength = count;
            if (isUsable(values[0], values[1])) {
                usable++;
                if (firstUsable == null) {
                    firstUsable = Arrays.copyOf(values, count);
                }
                System.arraycopy(values, 0, lastUsable, 0, count);
                lastUsableLength = count;
                include(values[0], values[1]);
                if (kept != null) {
                    kept.add(Arrays.copyOf(values, count));
                }
            } else {
                invalid++;
            }
        }

        void unreadable() {
            invalid++;
        }

        /** A gx:coord value; toGeoJSON keeps every one of them, readable or not. */
        void trackEntry(double[] values) {
            entries++;
            if (values.length >= 2 && isUsable(values[0], values[1])) {
                usable++;
                if (firstUsable == null) {
                    firstUsable = values;
                }
                include(values[0], values[1]);
            } else {
                invalid++;
            }
        }

        /** True when the first readable coordinate equals the last one (toGeoJSON's fixRing test). */
        boolean entriesClosed() {
            return firstEntry != null && sameValues(firstEntry, firstEntry.length, lastEntry, lastEntryLength);
        }

        /** The same test after the unusable coordinates have been removed. */
        boolean usableClosed() {
            return firstUsable != null && sameValues(firstUsable, firstUsable.length, lastUsable, lastUsableLength);
        }

        double[] firstUsable() {
            return firstUsable;
        }

        Bounds bounds() {
            return usable == 0 ? null : new Bounds(west, south, east, north);
        }

        private void include(double longitude, double latitude) {
            west = Math.min(west, longitude);
            east = Math.max(east, longitude);
            south = Math.min(south, latitude);
            north = Math.max(north, latitude);
        }
    }
}
