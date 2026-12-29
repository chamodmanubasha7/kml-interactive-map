package com.kmlmap.mail;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * The SMTP server that sends the account emails ({@code app.mail.*}, set with the MAIL_* environment
 * variables; see .env.example). There are no built-in credentials: without MAIL_HOST no email is sent and
 * every action that needs one says so.
 *
 * @param host     SMTP server, e.g. smtp.gmail.com, smtp-relay.brevo.com, or mailpit (the local test inbox)
 * @param port     587 (STARTTLS), 465 (SSL) or 1025 (Mailpit)
 * @param username SMTP user name (empty = no SMTP authentication)
 * @param password SMTP password or app password
 * @param from     sender address, e.g. no-reply@example.org
 * @param fromName sender name shown by mail programs
 * @param security none, starttls or ssl
 * @param timeout  connection and read time limit
 */
@ConfigurationProperties(prefix = "app.mail")
public record MailProperties(
        @DefaultValue("") String host,
        @DefaultValue("587") int port,
        @DefaultValue("") String username,
        @DefaultValue("") String password,
        @DefaultValue("") String from,
        @DefaultValue("KML Interactive Map") String fromName,
        @DefaultValue("starttls") String security,
        @DefaultValue("15s") Duration timeout) {

    public MailProperties {
        host = host.strip();
        username = username.strip();
        from = from.strip();
        security = security.strip().toLowerCase(java.util.Locale.ROOT);
        if (!security.equals("none") && !security.equals("starttls") && !security.equals("ssl")) {
            throw new IllegalArgumentException("app.mail.security (MAIL_SECURITY) must be none, starttls or ssl");
        }
    }

    public boolean configured() {
        return !host.isEmpty() && !from.isEmpty();
    }
}
