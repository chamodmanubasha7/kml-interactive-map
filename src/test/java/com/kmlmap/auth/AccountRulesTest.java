package com.kmlmap.auth;

import com.kmlmap.exception.ApiException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Password rules, tokens, input checks and the rate limiter. */
class AccountRulesTest {

    @Test
    void acceptsAStrongPassword() {
        assertThat(PasswordPolicy.problems("Blue-River-42x", "ana@example.com")).isEmpty();
    }

    @Test
    void namesEveryBrokenPasswordRule() {
        assertThat(PasswordPolicy.problems("short", null)).anyMatch(p -> p.contains("10 characters"))
                .anyMatch(p -> p.contains("upper-case")).anyMatch(p -> p.contains("number"))
                .anyMatch(p -> p.contains("symbol"));
        assertThat(PasswordPolicy.problems("Password123!", null)).anyMatch(p -> p.contains("too common"));
        assertThat(PasswordPolicy.problems("Xanadu-anabel-77", "anabel@example.com"))
                .anyMatch(p -> p.contains("email address"));
        // BCrypt uses only 72 bytes: longer passwords are refused instead of being cut silently
        assertThat(PasswordPolicy.problems("Aa1!" + "x".repeat(70), null)).anyMatch(p -> p.contains("72 bytes"));
    }

    @Test
    void weakPasswordErrorNamesTheField() {
        ApiException e = assertThrows(ApiException.class, () -> PasswordPolicy.check("abc", null, "newPassword"));
        assertThat(e.getCode()).isEqualTo("WEAK_PASSWORD");
        assertThat(e.getDetails()).containsEntry("field", "newPassword");
    }

    @Test
    void tokensAreRandomAndOnlyTheirHashIsComparable() {
        String a = Tokens.newToken();
        String b = Tokens.newToken();
        assertThat(a).hasSize(43).isNotEqualTo(b);
        assertThat(Tokens.looksValid(a)).isTrue();
        assertThat(Tokens.looksValid("abc")).isFalse();
        assertThat(Tokens.looksValid("x".repeat(30) + "'; drop table users")).isFalse();
        assertThat(Tokens.sha256(a)).hasSize(64).isEqualTo(Tokens.sha256(a)).isNotEqualTo(Tokens.sha256(b));
        assertThat(Tokens.sameHash(Tokens.sha256(a), Tokens.sha256(a))).isTrue();
        assertThat(Tokens.sameHash(Tokens.sha256(a), Tokens.sha256(b))).isFalse();
    }

    @Test
    void normalisesEmailAddressesAndNames() {
        assertThat(Inputs.email("  Ana.Silva@Example.COM ", "email")).isEqualTo("ana.silva@example.com");
        for (String bad : new String[] {"", "ana", "ana@", "ana@example", "ana@@example.com", "ana@example..com",
                "a na@example.com", "ana@example.c"}) {
            ApiException e = assertThrows(ApiException.class, () -> Inputs.email(bad, "email"), bad);
            assertThat(e.getCode()).isEqualTo("INVALID_EMAIL");
        }
        assertThat(Inputs.fullName("  Ana   Silva ")).isEqualTo("Ana Silva");
        assertThrows(ApiException.class, () -> Inputs.fullName("   "));
        assertThrows(ApiException.class, () -> Inputs.fullName("<script>"));
    }

    @Test
    void rateLimiterBlocksAndRecovers() {
        AtomicLong now = new AtomicLong(Instant.parse("2026-12-21T10:00:00Z").toEpochMilli());
        Clock clock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochMilli(now.get()); }
        };
        RateLimiter limiter = new RateLimiter("attempts", 3, Duration.ofMinutes(15), clock);
        for (int i = 0; i < 3; i++) {
            limiter.acquire("k");
        }
        ApiException e = assertThrows(ApiException.class, () -> limiter.acquire("k"));
        assertThat(e.getCode()).isEqualTo("TOO_MANY_REQUESTS");
        assertThat(limiter.secondsBlocked("other")).isZero();
        now.addAndGet(Duration.ofMinutes(15).toMillis() + 1);
        assertThat(limiter.secondsBlocked("k")).isZero();
    }
}
