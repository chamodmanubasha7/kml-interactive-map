package com.kmlmap.auth;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * "Remember me": an HTTP-only cookie {@code KML_REMEMBER = selector:validator}. The database keeps the
 * selector and the SHA-256 hash of the validator (table remember_me_tokens), so a stolen database copy cannot
 * sign anyone in. The sign-in is removed on sign-out, on a password change or reset, and with the account.
 */
@Service
public class RememberMeService implements LogoutHandler {

    public static final String COOKIE = "KML_REMEMBER";
    private static final Logger log = LoggerFactory.getLogger(RememberMeService.class);

    private final JdbcTemplate jdbc;
    private final AuthProperties properties;

    public RememberMeService(JdbcTemplate jdbc, AuthProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    /** Stores a new remembered sign-in for the account and sets the cookie. */
    public void create(long userId, HttpServletResponse response) {
        String selector = Tokens.random(18); // 24 characters
        String validator = Tokens.newToken();
        Instant now = Instant.now();
        Instant expires = now.plus(properties.rememberMe());
        jdbc.update("INSERT INTO remember_me_tokens (user_id, selector, validator_hash, expires_at, created_at) "
                + "VALUES (?, ?, ?, ?, ?)", userId, selector, Tokens.sha256(validator), Timestamp.from(expires),
                Timestamp.from(now));
        setCookie(response, selector + ":" + validator, properties.rememberMe().toSeconds());
    }

    /** The account of a valid "remember me" cookie; a cookie that is not valid is removed. */
    public Optional<Long> userOf(HttpServletRequest request, HttpServletResponse response) {
        String value = cookie(request);
        if (value == null) {
            return Optional.empty();
        }
        int colon = value.indexOf(':');
        String selector = colon > 0 ? value.substring(0, colon) : "";
        String validator = colon > 0 ? value.substring(colon + 1) : "";
        if (selector.length() != 24 || !Tokens.looksValid(validator)) {
            clearCookie(response);
            return Optional.empty();
        }
        List<Row> rows = jdbc.query("SELECT user_id, validator_hash, expires_at FROM remember_me_tokens WHERE selector = ?",
                (rs, i) -> new Row(rs.getLong(1), rs.getString(2), rs.getTimestamp(3).toInstant()), selector);
        if (rows.isEmpty() || !Tokens.sameHash(rows.getFirst().validatorHash(), Tokens.sha256(validator))) {
            if (!rows.isEmpty()) {
                // The selector is right but the secret is not: a guessed or stolen cookie. Remove the sign-in.
                log.warn("A \"remember me\" cookie with a wrong secret was presented; the remembered sign-in was removed.");
                jdbc.update("DELETE FROM remember_me_tokens WHERE selector = ?", selector);
            }
            clearCookie(response);
            return Optional.empty();
        }
        if (!rows.getFirst().expiresAt().isAfter(Instant.now())) {
            jdbc.update("DELETE FROM remember_me_tokens WHERE selector = ?", selector);
            clearCookie(response);
            return Optional.empty();
        }
        return Optional.of(rows.getFirst().userId());
    }

    private record Row(long userId, String validatorHash, Instant expiresAt) {
    }

    public void removeAll(long userId) {
        jdbc.update("DELETE FROM remember_me_tokens WHERE user_id = ?", userId);
    }

    /** All remembered sign-ins of the account except the one of this browser. */
    public void removeOthers(long userId, HttpServletRequest request) {
        String value = cookie(request);
        String selector = value != null && value.indexOf(':') == 24 ? value.substring(0, 24) : "";
        jdbc.update("DELETE FROM remember_me_tokens WHERE user_id = ? AND selector <> ?", userId, selector);
    }

    public void removeExpired() {
        jdbc.update("DELETE FROM remember_me_tokens WHERE expires_at < ?", Timestamp.from(Instant.now()));
    }

    /** Sign-out: removes this browser's remembered sign-in. */
    @Override
    public void logout(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        String value = cookie(request);
        if (value != null && value.indexOf(':') > 0) {
            jdbc.update("DELETE FROM remember_me_tokens WHERE selector = ?", value.substring(0, value.indexOf(':')));
        }
        clearCookie(response);
    }

    public void clearCookie(HttpServletResponse response) {
        setCookie(response, "", 0);
    }

    private void setCookie(HttpServletResponse response, String value, long maxAgeSeconds) {
        ResponseCookie cookie = ResponseCookie.from(COOKIE, value).httpOnly(true).secure(properties.secureCookies())
                .sameSite("Lax").path("/").maxAge(maxAgeSeconds).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private static String cookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (COOKIE.equals(c.getName()) && !c.getValue().isEmpty()) {
                return c.getValue();
            }
        }
        return null;
    }
}
