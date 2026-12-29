package com.kmlmap.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns placemark names and descriptions into short plain text for the
 * database and the search. (The map itself shows the original text from the
 * KML file; descriptions are cleaned there by the browser.)
 */
final class KmlText {

    private static final Pattern SPACES = Pattern.compile("[\\s\\u00A0\\u1680\\u2000-\\u200B\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+");
    private static final Pattern SCRIPT_OR_STYLE = Pattern.compile("(?is)<(script|style)\\b.*?</\\1\\s*>");
    private static final Pattern TAG = Pattern.compile("(?s)<[^>]*>");
    private static final Pattern ENTITY = Pattern.compile("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});");

    private KmlText() {
    }

    /** A name: whitespace collapsed, at most {@code maxLength} characters; null when empty. */
    static String name(String raw, int maxLength) {
        if (raw == null) {
            return null;
        }
        return shorten(collapse(raw), maxLength);
    }

    /** A description as plain text: HTML tags removed, entities decoded, whitespace collapsed, shortened. */
    static String plainText(String raw, int maxLength) {
        if (raw == null) {
            return null;
        }
        String text = raw;
        if (text.indexOf('<') >= 0) {
            text = SCRIPT_OR_STYLE.matcher(text).replaceAll(" ");
            text = TAG.matcher(text).replaceAll(" ");
        }
        if (text.indexOf('&') >= 0) {
            text = decodeEntities(text);
        }
        return shorten(collapse(text), maxLength);
    }

    private static String collapse(String text) {
        return SPACES.matcher(text).replaceAll(" ").strip();
    }

    /** Shortens to at most maxLength characters (never inside an emoji or other surrogate pair). */
    private static String shorten(String text, int maxLength) {
        if (text.isEmpty()) {
            return null;
        }
        if (text.length() <= maxLength) {
            return text;
        }
        int end = maxLength - 1;
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end) + "…";
    }

    private static String decodeEntities(String text) {
        Matcher matcher = ENTITY.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        while (matcher.find()) {
            matcher.appendReplacement(out, Matcher.quoteReplacement(decode(matcher.group(1), matcher.group())));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String decode(String entity, String original) {
        if (entity.charAt(0) == '#') {
            try {
                int codePoint = entity.charAt(1) == 'x' || entity.charAt(1) == 'X'
                        ? Integer.parseInt(entity.substring(2), 16)
                        : Integer.parseInt(entity.substring(1));
                return Character.isValidCodePoint(codePoint) ? new String(Character.toChars(codePoint)) : original;
            } catch (NumberFormatException e) {
                return original; // not a number after all: keep the text as it was
            }
        }
        return switch (entity) {
            case "amp" -> "&";
            case "lt" -> "<";
            case "gt" -> ">";
            case "quot" -> "\"";
            case "apos" -> "'";
            case "nbsp" -> " ";
            default -> original;
        };
    }
}
