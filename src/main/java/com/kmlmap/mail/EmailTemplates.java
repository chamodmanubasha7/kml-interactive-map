package com.kmlmap.mail;

import com.kmlmap.auth.AuthProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * The account emails, each as plain text and HTML. Every value that comes from a user (names, addresses) is
 * HTML-escaped. No email ever contains a password.
 */
@Component
public class EmailTemplates {

    public record Email(String subject, String text, String html) {
    }

    private static final String SITE = "KML Interactive Map";
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm 'UTC'", Locale.ENGLISH)
            .withZone(ZoneOffset.UTC);

    private final AuthProperties auth;

    public EmailTemplates(AuthProperties auth) {
        this.auth = auth;
    }

    public Email verifyAccount(String name, String link, Duration valid) {
        return build("Verify your email address", name,
                "Thank you for creating an account. Confirm that this is your email address to activate it.",
                "Verify email address", link,
                "This link works once and expires in " + describe(valid) + ". If you did not create an account, "
                        + "ignore this email: without verification the account stays inactive.");
    }

    public Email accountExists(String name) {
        return build("Someone tried to register with your address", name,
                "Someone (perhaps you) tried to create a new account with this email address, but it already has "
                        + "an account. No second account was created.",
                "Sign in", auth.link("login.html"),
                "Forgot your password? Use \"Forgot password\" on the sign-in page. If this was not you, you can "
                        + "ignore this email: your account was not changed.");
    }

    public Email welcome(String name) {
        return build("Your account is ready", name,
                "Your email address is verified and your account is active. You can now upload KML files and "
                        + "analyse your land on the map.",
                "Sign in", auth.link("login.html"),
                "Your files are private: only your account can see them.");
    }

    public Email passwordReset(String name, String link, Duration valid) {
        return build("Reset your password", name,
                "We received a request to reset the password of your account. Choose a new password with the "
                        + "button below.",
                "Choose a new password", link,
                "This link works once and expires in " + describe(valid) + ". If you did not ask for it, ignore "
                        + "this email: your password stays the same.");
    }

    public Email passwordChanged(String name, Instant when) {
        return build("Your password was changed", name,
                "The password of your account was changed on " + WHEN.format(when) + ". All other sessions "
                        + "were signed out.",
                "Sign in", auth.link("login.html"),
                "If you did not do this, reset your password immediately with \"Forgot password\" on the sign-in "
                        + "page, and check your email account's security.");
    }

    public Email confirmEmailChange(String name, String newEmail, String link, Duration valid) {
        return build("Confirm your new email address", name,
                "You asked to change the email address of your account to " + newEmail + ". Confirm it with the "
                        + "button below; until then, your account keeps its current address.",
                "Confirm new address", link,
                "This link works once and expires in " + describe(valid) + ". If you did not ask for this, "
                        + "ignore this email.");
    }

    public Email emailChanged(String name, String newEmail) {
        return build("Your email address was changed", name,
                "The email address of your account was changed to " + newEmail + ". From now on, sign in with "
                        + "the new address.",
                null, null,
                "If you did not do this, contact the administrator of this site immediately.");
    }

    public Email accountDeleted(String name) {
        return build("Your account was deleted", name,
                "Your account has been deleted, together with your uploaded KML files, their land measurements "
                        + "and your profile picture.",
                null, null,
                "This cannot be undone. You are welcome to create a new account at any time.");
    }

    /** Sent to a person who may not have an account yet, so it greets nobody by name. */
    public Email projectInvitation(String from, String project, String role, String link, Duration valid) {
        return build("Invitation to a project", "there", from + " invites you to work on the project \"" + project
                + "\" as " + role + ". Log in, or create an account with this email address, to join.", "Open the invitation",
                link, "The invitation is valid for " + describe(valid) + ". If you do not know this person, ignore this email.");
    }

    private static String describe(Duration d) {
        long minutes = d.toMinutes();
        if (minutes < 120) {
            return minutes + " minutes";
        }
        long hours = d.toHours();
        return hours % 24 == 0 && hours >= 48 ? hours / 24 + " days" : hours + " hours";
    }

    private Email build(String subject, String name, String body, String button, String link, String footnote) {
        String greeting = "Hello " + name + ",";
        StringBuilder text = new StringBuilder()
                .append(greeting).append("\n\n").append(body).append("\n\n");
        if (link != null) {
            text.append(button).append(":\n").append(link).append("\n\n");
        }
        text.append(footnote).append("\n\n-- \n").append(SITE).append("\n").append(auth.baseUrl()).append("\n");

        String e = HtmlUtils.htmlEscape(body);
        StringBuilder html = new StringBuilder()
                .append("<!DOCTYPE html><html><body style=\"margin:0;padding:0;background:#f5f5f7;\">")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" ")
                .append("style=\"background:#f5f5f7;padding:32px 12px;font-family:-apple-system,'Segoe UI',Roboto,")
                .append("Helvetica,Arial,sans-serif;color:#1d1d1f;\"><tr><td align=\"center\">")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" ")
                .append("style=\"max-width:520px;background:#ffffff;border-radius:18px;padding:36px 32px;\">")
                .append("<tr><td style=\"font-size:13px;color:#6e6e73;letter-spacing:.02em;\">").append(SITE)
                .append("</td></tr>")
                .append("<tr><td style=\"padding-top:14px;font-size:24px;font-weight:600;line-height:1.25;\">")
                .append(HtmlUtils.htmlEscape(subject)).append("</td></tr>")
                .append("<tr><td style=\"padding-top:18px;font-size:16px;line-height:1.5;\">")
                .append(HtmlUtils.htmlEscape(greeting)).append("<br><br>").append(e).append("</td></tr>");
        if (link != null) {
            String href = HtmlUtils.htmlEscape(link);
            html.append("<tr><td style=\"padding-top:26px;\"><a href=\"").append(href)
                    .append("\" style=\"display:inline-block;background:#0a6ee0;color:#ffffff;text-decoration:none;")
                    .append("font-size:15px;font-weight:600;padding:12px 22px;border-radius:999px;\">")
                    .append(HtmlUtils.htmlEscape(button)).append("</a></td></tr>")
                    .append("<tr><td style=\"padding-top:18px;font-size:13px;line-height:1.5;color:#6e6e73;\">")
                    .append("If the button does not work, copy this address into your browser:<br>")
                    .append("<span style=\"word-break:break-all;color:#0a6ee0;\">").append(href).append("</span></td></tr>");
        }
        html.append("<tr><td style=\"padding-top:22px;font-size:13px;line-height:1.5;color:#6e6e73;\">")
                .append(HtmlUtils.htmlEscape(footnote)).append("</td></tr>")
                .append("</table></td></tr></table></body></html>");
        return new Email(SITE + ": " + subject, text.toString(), html.toString());
    }
}
