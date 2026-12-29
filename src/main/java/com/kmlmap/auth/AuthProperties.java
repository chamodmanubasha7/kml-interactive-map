package com.kmlmap.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * Account settings ({@code app.auth.*} in application.properties).
 *
 * @param baseUrl              the public address of the site, used in the links of emails (never taken from
 *                             the request, so a forged Host header cannot redirect a reset link)
 * @param adminEmails          verified accounts with these addresses get the administrator role
 * @param secureCookies        send the session and "remember me" cookies over HTTPS only
 * @param rememberMe           how long "remember me" keeps an account signed in
 * @param passwordResetValid   how long a password reset link works
 * @param verificationValid    how long an email verification link works
 * @param profilePictureDir    folder of the profile pictures
 */
@ConfigurationProperties(prefix = "app.auth")
public record AuthProperties(
        @DefaultValue("http://localhost:8090") String baseUrl,
        @DefaultValue({}) List<String> adminEmails,
        @DefaultValue("false") boolean secureCookies,
        @DefaultValue("14d") Duration rememberMe,
        @DefaultValue("15m") Duration passwordResetValid,
        @DefaultValue("24h") Duration verificationValid,
        @DefaultValue("data/profile-pictures") Path profilePictureDir) {

    public AuthProperties {
        baseUrl = baseUrl.strip().replaceAll("/+$", "");
        if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
            throw new IllegalArgumentException("app.auth.base-url (APP_BASE_URL) must start with http:// or https://");
        }
        adminEmails = adminEmails.stream().map(e -> e.strip().toLowerCase(Locale.ROOT)).filter(e -> !e.isEmpty())
                .toList();
    }

    /** An address of this site, for example {@code link("reset-password.html")}. */
    public String link(String pathAndQuery) {
        return baseUrl + "/" + pathAndQuery;
    }
}
