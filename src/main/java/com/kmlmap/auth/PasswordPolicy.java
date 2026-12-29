package com.kmlmap.auth;

import com.kmlmap.exception.ApiException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The password rules, the same as the strength meter on the registration page shows:
 * at least 10 characters with an upper-case letter, a lower-case letter, a number and a symbol; not a
 * well-known password; not containing the name part of the email address. BCrypt only uses the first 72 bytes
 * of a password, so longer passwords are refused instead of being cut silently.
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 10;
    public static final int MAX_BYTES = 72;

    private static final Set<String> COMMON = Set.of("password", "password1", "password12", "password123",
            "password1234", "passw0rd", "p@ssword", "p@ssw0rd", "qwerty", "qwertyuiop", "qwerty123", "123456789",
            "1234567890", "iloveyou", "welcome", "welcome1", "welcome123", "letmein", "admin", "administrator",
            "changeme", "abc123", "football", "monkey", "dragon", "sunshine", "princess", "trustno1", "superman");

    private PasswordPolicy() {
    }

    /** The rules the password breaks, as sentences; empty when it is acceptable. */
    public static List<String> problems(String password, String email) {
        List<String> problems = new ArrayList<>();
        if (password == null || password.isEmpty()) {
            problems.add("Enter a password.");
            return problems;
        }
        if (password.codePointCount(0, password.length()) < MIN_LENGTH) {
            problems.add("Use at least " + MIN_LENGTH + " characters.");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            problems.add("Use at most " + MAX_BYTES + " bytes (about 72 letters or digits).");
        }
        if (password.chars().noneMatch(Character::isUpperCase)) {
            problems.add("Add an upper-case letter.");
        }
        if (password.chars().noneMatch(Character::isLowerCase)) {
            problems.add("Add a lower-case letter.");
        }
        if (password.chars().noneMatch(Character::isDigit)) {
            problems.add("Add a number.");
        }
        if (password.chars().allMatch(Character::isLetterOrDigit)) {
            problems.add("Add a symbol such as ! ? # or %.");
        }
        String lower = password.toLowerCase(Locale.ROOT);
        String stripped = lower.replaceAll("[^a-z0-9@]", "");
        if (COMMON.contains(lower) || COMMON.contains(stripped) || COMMON.contains(stripped.replaceAll("\\d+$", ""))) {
            problems.add("This password is too common.");
        }
        if (email != null) {
            int at = email.indexOf('@');
            String local = (at > 0 ? email.substring(0, at) : email).toLowerCase(Locale.ROOT);
            if (local.length() >= 4 && lower.contains(local)) {
                problems.add("Do not use your email address in the password.");
            }
        }
        return problems;
    }

    /** Throws a 400 error (code WEAK_PASSWORD, field {@code field}) listing what is wrong. */
    public static void check(String password, String email, String field) {
        List<String> problems = problems(password, email);
        if (!problems.isEmpty()) {
            throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "WEAK_PASSWORD",
                    "The password is not strong enough: " + String.join(" ", problems),
                    Map.of("field", field, "problems", problems));
        }
    }
}
