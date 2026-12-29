package com.kmlmap.mail;

import com.kmlmap.exception.ApiException;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.io.UnsupportedEncodingException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * Sends the account emails over SMTP. A failure is never hidden: it becomes a 503 error whose message says
 * what went wrong (not configured, server unreachable, login refused, address refused), and the details are
 * logged. Passwords are never sent by email.
 */
@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);

    private final MailProperties properties;
    private final JavaMailSenderImpl sender;

    public MailService(MailProperties properties) {
        this.properties = properties;
        this.sender = createSender(properties);
        if (properties.configured()) {
            log.info("Account emails are sent through {}:{} ({}).", properties.host(), properties.port(),
                    properties.security());
        } else {
            log.warn("Email is not configured (MAIL_HOST and MAIL_FROM): registration, email verification and "
                    + "password reset will answer that emails cannot be sent.");
        }
    }

    private static JavaMailSenderImpl createSender(MailProperties p) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(p.host());
        sender.setPort(p.port());
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
        Properties props = sender.getJavaMailProperties();
        String timeout = String.valueOf(p.timeout().toMillis());
        props.put("mail.smtp.connectiontimeout", timeout);
        props.put("mail.smtp.timeout", timeout);
        props.put("mail.smtp.writetimeout", timeout);
        if (!p.username().isEmpty()) {
            sender.setUsername(p.username());
            sender.setPassword(p.password());
            props.put("mail.smtp.auth", "true");
        }
        switch (p.security()) {
            case "starttls" -> {
                props.put("mail.smtp.starttls.enable", "true");
                props.put("mail.smtp.starttls.required", "true");
            }
            case "ssl" -> {
                props.put("mail.smtp.ssl.enable", "true");
                sender.setProtocol("smtp");
            }
            default -> { }
        }
        if (!p.security().equals("none")) {
            props.put("mail.smtp.ssl.checkserveridentity", "true");
        }
        return sender;
    }

    public boolean configured() {
        return properties.configured();
    }

    /** Throws 503 MAIL_NOT_CONFIGURED when no SMTP server is set. */
    public void requireConfigured() {
        if (!properties.configured()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "MAIL_NOT_CONFIGURED",
                    "This server cannot send emails yet: its email settings (MAIL_HOST and MAIL_FROM) are not "
                            + "configured. Ask the administrator to set them up, then try again.");
        }
    }

    /** Sends one email or throws 503 MAIL_DELIVERY_FAILED with the reason. */
    public void send(EmailTemplates.Email email, String to) {
        requireConfigured();
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
            helper.setFrom(new InternetAddress(properties.from(), properties.fromName(), StandardCharsets.UTF_8.name()));
            helper.setTo(to);
            helper.setSubject(email.subject());
            helper.setText(email.text(), email.html());
            sender.send(message);
            log.info("Sent the \"{}\" email.", email.subject());
        } catch (MailException | MessagingException | UnsupportedEncodingException e) {
            throw deliveryFailed(e);
        }
    }

    /**
     * Connects to the SMTP server without sending anything. Used when an address has no account, so the
     * answer (and the time it takes) is the same as for an address that has one.
     */
    public void checkConnection() {
        requireConfigured();
        try {
            sender.testConnection();
        } catch (MessagingException e) {
            throw deliveryFailed(e);
        }
    }

    private ApiException deliveryFailed(Exception e) {
        String reason = reason(e);
        log.error("Email could not be sent through {}:{}: {}", properties.host(), properties.port(), reason, e);
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "MAIL_DELIVERY_FAILED",
                "The email could not be sent: " + reason + " Nothing was sent; please try again later or contact "
                        + "the administrator.");
    }

    private String reason(Exception e) {
        if (e instanceof MailAuthenticationException || causedBy(e, jakarta.mail.AuthenticationFailedException.class)) {
            return "the mail server refused the sign-in (check MAIL_USERNAME and MAIL_PASSWORD).";
        }
        if (causedBy(e, UnknownHostException.class)) {
            return "the mail server \"" + properties.host() + "\" could not be found (check MAIL_HOST).";
        }
        if (causedBy(e, ConnectException.class)) {
            return "the mail server " + properties.host() + ":" + properties.port() + " could not be reached.";
        }
        if (causedBy(e, SocketTimeoutException.class)) {
            return "the mail server did not answer in time.";
        }
        if (e instanceof MailSendException || causedBy(e, jakarta.mail.SendFailedException.class)) {
            return "the mail server refused the message or the address.";
        }
        return "the mail server reported an error.";
    }

    private static boolean causedBy(Throwable e, Class<? extends Throwable> type) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (type.isInstance(t)) {
                return true;
            }
            if (t instanceof MailSendException send) {
                for (Exception inner : send.getFailedMessages().values()) {
                    if (causedBy(inner, type)) {
                        return true;
                    }
                }
            }
            if (t instanceof MessagingException m && m.getNextException() != null && causedBy(m.getNextException(), type)) {
                return true;
            }
        }
        return false;
    }
}
