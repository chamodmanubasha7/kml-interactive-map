package com.kmlmap.auth;

import com.kmlmap.exception.ApiException;
import org.springframework.http.HttpStatus;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Checks and normalises the account fields typed by users. */
public final class Inputs {

    private static final Pattern EMAIL = Pattern.compile(
            "^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]{1,64}@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?"
                    + "(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$");

    private Inputs() {
    }

    /** The address in lower case, or 400 INVALID_EMAIL. */
    public static String email(String value, String field) {
        String email = value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
        if (email.length() > 254 || !EMAIL.matcher(email).matches() || email.contains("..")) {
            throw invalid("INVALID_EMAIL", "Enter a valid email address, for example name@example.com.", field);
        }
        int dot = email.lastIndexOf('.');
        if (email.length() - dot - 1 < 2) {
            throw invalid("INVALID_EMAIL", "Enter a valid email address, for example name@example.com.", field);
        }
        return email;
    }

    /** Like {@link #email} but never throws: an address that is not valid gives null. */
    public static String emailOrNull(String value) {
        try {
            return email(value, "email");
        } catch (ApiException e) {
            return null;
        }
    }

    /** The name with spaces tidied, 1 to 100 characters, no control characters. */
    public static String fullName(String value) {
        String name = value == null ? "" : value.strip().replaceAll("\\s+", " ");
        if (name.isEmpty()) {
            throw invalid("INVALID_NAME", "Enter your full name.", "fullName");
        }
        if (name.codePointCount(0, name.length()) > 100) {
            throw invalid("INVALID_NAME", "Use at most 100 characters for your name.", "fullName");
        }
        if (name.codePoints().anyMatch(c -> Character.isISOControl(c) || c == '<' || c == '>')) {
            throw invalid("INVALID_NAME", "The name contains characters that are not allowed.", "fullName");
        }
        return name;
    }

    public static void samePasswords(String password, String confirmation, String field) {
        if (!password.equals(confirmation)) {
            throw invalid("PASSWORDS_DO_NOT_MATCH", "The two passwords are not the same.", field);
        }
    }

    public static ApiException invalid(String code, String message, String field) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message, Map.of("field", field));
    }
}
