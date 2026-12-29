package com.kmlmap.platform.core;

import com.kmlmap.exception.ApiException;
import org.springframework.http.HttpStatus;

import java.util.Map;

/** Checks of text that people send. */
public final class Text {

    private Text() {
    }

    /** Trimmed, without control characters (line breaks stay); null when empty; refused when too long. */
    public static String optional(String value, String field, int max) {
        if (value == null) {
            return null;
        }
        String s = value.replaceAll("[\\p{Cntrl}&&[^\n\t]]", "").strip();
        if (s.length() > max) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "TOO_LONG", "This can have at most " + max
                    + " characters.", Map.of("field", field));
        }
        return s.isEmpty() ? null : s;
    }

    public static String required(String value, String field, int max) {
        String s = optional(value, field, max);
        if (s == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "REQUIRED", "Please fill in: " + field + ".",
                    Map.of("field", field));
        }
        return s;
    }

    public static <E extends Enum<E>> E choice(Class<E> type, String value, String field) {
        for (E e : type.getEnumConstants()) {
            if (e.name().equals(value)) {
                return e;
            }
        }
        throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CHOICE", "\"" + field + "\" has an unknown value.",
                Map.of("field", field));
    }

    public static void coordinates(double latitude, double longitude) {
        if (!(latitude >= -90 && latitude <= 90 && longitude >= -180 && longitude <= 180)) {
            throw ApiException.badRequest("INVALID_COORDINATES", "The position is not a valid latitude and longitude.");
        }
    }
}
