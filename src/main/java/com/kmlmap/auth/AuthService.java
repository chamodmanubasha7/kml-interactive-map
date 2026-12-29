package com.kmlmap.auth;

import com.kmlmap.dto.account.MessageResponse;
import com.kmlmap.dto.account.RegisterRequest;
import com.kmlmap.dto.account.ResetPasswordRequest;
import com.kmlmap.entity.EmailVerificationToken;
import com.kmlmap.entity.PasswordResetToken;
import com.kmlmap.entity.User;
import com.kmlmap.exception.ApiException;
import com.kmlmap.mail.EmailTemplates;
import com.kmlmap.mail.MailService;
import com.kmlmap.repository.EmailVerificationTokenRepository;
import com.kmlmap.repository.PasswordResetTokenRepository;
import com.kmlmap.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * Registration, sign-in and account recovery. Whether an email address has an account is never revealed:
 * registration, "resend verification" and "forgot password" answer the same for every address, and sign-in
 * answers "email or password incorrect" for both an unknown address and a wrong password (and takes the same
 * time, because a password hash is checked in both cases).
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    public static final String CHECK_INBOX = "Check your inbox: if the address can receive email, a link is on "
            + "its way. Open it to continue. (Also look in the spam folder.)";

    private final UserRepository users;
    private final EmailVerificationTokenRepository verifications;
    private final PasswordResetTokenRepository resets;
    private final PasswordEncoder encoder;
    private final MailService mail;
    private final EmailTemplates templates;
    private final AuthProperties properties;
    private final RateLimits limits;
    private final RememberMeService rememberMe;
    private final TransactionTemplate transaction;
    private final String dummyHash;

    public AuthService(UserRepository users, EmailVerificationTokenRepository verifications,
                       PasswordResetTokenRepository resets, PasswordEncoder encoder, MailService mail,
                       EmailTemplates templates, AuthProperties properties, RateLimits limits,
                       RememberMeService rememberMe, TransactionTemplate transaction) {
        this.users = users;
        this.verifications = verifications;
        this.resets = resets;
        this.encoder = encoder;
        this.mail = mail;
        this.templates = templates;
        this.properties = properties;
        this.limits = limits;
        this.rememberMe = rememberMe;
        this.transaction = transaction;
        this.dummyHash = encoder.encode(Tokens.newToken());
    }

    // ---- Registration ----------------------------------------------------------------------------

    /**
     * Creates an inactive account and emails a verification link. For an address that already has an account,
     * nothing is created: an unverified account gets a new link, a verified one a notice. If the email cannot
     * be sent, nothing is saved and the error says why.
     */
    public MessageResponse register(RegisterRequest request, String ip) {
        String name = Inputs.fullName(request.fullName());
        String email = Inputs.email(request.email(), "email");
        Inputs.samePasswords(request.password(), request.confirmPassword(), "confirmPassword");
        PasswordPolicy.check(request.password(), email, "password");
        mail.requireConfigured();
        limits.mailByIp.acquire(ip);
        limits.mailByAddress.acquire(email);
        String hash = encoder.encode(request.password());
        transaction.executeWithoutResult(status -> {
            Optional<User> existing = users.findByEmail(email);
            if (existing.isEmpty()) {
                User user = users.saveAndFlush(new User(name, email, hash));
                sendVerification(user);
                log.info("Registered account {} (waiting for email verification).", user.getId());
            } else if (existing.get().getStatus() == User.Status.PENDING) {
                // The password typed now is ignored: only the owner of the address may activate the account.
                sendVerification(existing.get());
            } else {
                mail.send(templates.accountExists(existing.get().getFullName()), email);
            }
        });
        return MessageResponse.of(CHECK_INBOX);
    }

    /** Invalidates older verification links of the account and emails a new one (inside the caller's transaction). */
    private void sendVerification(User user) {
        verifications.invalidateOpen(user.getId(), false, User.now());
        String token = Tokens.newToken();
        verifications.save(new EmailVerificationToken(user.getId(), Tokens.sha256(token), null,
                User.now().plus(properties.verificationValid())));
        mail.send(templates.verifyAccount(user.getFullName(), properties.link("verify-email.html?token=" + token),
                properties.verificationValid()), user.getEmail());
    }

    public MessageResponse resendVerification(String rawEmail, String ip) {
        String email = Inputs.email(rawEmail, "email");
        mail.requireConfigured();
        limits.mailByIp.acquire(ip);
        limits.mailByAddress.acquire(email);
        transaction.executeWithoutResult(status -> {
            Optional<User> user = users.findByEmail(email).filter(u -> u.getStatus() == User.Status.PENDING);
            if (user.isPresent()) {
                sendVerification(user.get());
            } else {
                mail.checkConnection();
            }
        });
        return MessageResponse.of(CHECK_INBOX);
    }

    // ---- Email verification ------------------------------------------------------------------------

    /** Activates an account, or completes an email change, from the link's token. */
    public MessageResponse verifyEmail(String token, String ip) {
        limits.tokenByIp.acquire(ip);
        record Outcome(User user, String oldEmail, String newEmail) {
        }
        Outcome outcome = transaction.execute(status -> {
            EmailVerificationToken t = Tokens.looksValid(token)
                    ? verifications.findByTokenHash(Tokens.sha256(token)).orElse(null) : null;
            checkUsable(t == null, t != null && t.isUsed(), t != null && t.isExpired(Instant.now()), "verification");
            User user = users.findById(t.getUserId()).orElseThrow(() -> invalidLink("verification"));
            if (user.getStatus() == User.Status.DISABLED) {
                throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_DISABLED",
                        "This account has been disabled by an administrator.");
            }
            t.markUsed();
            if (t.getNewEmail() == null) {
                user.activate();
                if (properties.adminEmails().contains(user.getEmail())) {
                    user.setRole(User.Role.ADMIN);
                }
                verifications.invalidateOpen(user.getId(), false, User.now());
                return new Outcome(user, null, null);
            }
            if (users.findByEmail(t.getNewEmail()).filter(other -> !other.getId().equals(user.getId())).isPresent()) {
                throw new ApiException(HttpStatus.CONFLICT, "EMAIL_IN_USE",
                        "This email address now belongs to another account, so it cannot be used.");
            }
            String old = user.getEmail();
            user.setEmail(t.getNewEmail());
            if (!user.isEmailVerified()) {
                user.activate();
            }
            verifications.invalidateOpen(user.getId(), true, User.now());
            users.flush();
            return new Outcome(user, old, t.getNewEmail());
        });
        User user = outcome.user();
        if (outcome.newEmail() == null) {
            log.info("Account {} verified its email address.", user.getId());
            Optional<String> problem = trySend(templates.welcome(user.getFullName()), user.getEmail());
            return new MessageResponse("Your email address is verified and your account is active. You can sign in now.",
                    problem.isEmpty(), problem.orElse(null));
        }
        log.info("Account {} changed its email address.", user.getId());
        Optional<String> problem = trySend(templates.emailChanged(user.getFullName(), outcome.newEmail()),
                outcome.oldEmail());
        return new MessageResponse("Your email address is now " + outcome.newEmail() + ". Use it to sign in.",
                problem.isEmpty(), problem.orElse(null));
    }

    // ---- Sign-in -----------------------------------------------------------------------------------

    /** Checks the email address and password; the caller starts the session. */
    public User authenticate(String rawEmail, String password, String ip) {
        String email = Optional.ofNullable(Inputs.emailOrNull(rawEmail)).orElse("");
        String emailKey = email.isEmpty() ? "invalid" : email;
        limits.loginByIp.check(ip);
        limits.loginByEmail.check(emailKey);
        User user = email.isEmpty() ? null : users.findByEmail(email).orElse(null);
        boolean matches;
        if (user != null) {
            matches = encoder.matches(password, user.getPasswordHash());
        } else {
            encoder.matches(password, dummyHash); // same work as for a real account, so the timing tells nothing
            matches = false;
        }
        if (!matches) {
            limits.loginByIp.record(ip);
            limits.loginByEmail.record(emailKey);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS",
                    "The email address or password is incorrect.");
        }
        // Only someone who knows the password learns the account's state.
        if (user.getStatus() == User.Status.PENDING) {
            throw new ApiException(HttpStatus.FORBIDDEN, "EMAIL_NOT_VERIFIED",
                    "Verify your email address first: open the link we sent to " + user.getEmail()
                            + ". You can ask for a new link below.", Map.of("email", user.getEmail()));
        }
        if (user.getStatus() == User.Status.DISABLED) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_DISABLED",
                    "This account has been disabled by an administrator.");
        }
        limits.loginByEmail.reset(emailKey);
        Instant now = User.now();
        transaction.executeWithoutResult(status -> users.recordLogin(user.getId(), now));
        user.setLastLogin(now);
        return user;
    }

    // ---- Password recovery -------------------------------------------------------------------------

    /**
     * Emails a reset link to an active account. For any other address the SMTP server is contacted without
     * sending, so the answer and its timing are the same; a mail server problem is reported in both cases.
     */
    public MessageResponse forgotPassword(String rawEmail, String ip) {
        String email = Inputs.email(rawEmail, "email");
        mail.requireConfigured();
        limits.mailByIp.acquire(ip);
        limits.mailByAddress.acquire(email);
        transaction.executeWithoutResult(status -> {
            Optional<User> user = users.findByEmail(email).filter(User::isActive);
            if (user.isEmpty()) {
                mail.checkConnection();
                return;
            }
            resets.invalidateAll(user.get().getId(), User.now());
            String token = Tokens.newToken();
            resets.save(new PasswordResetToken(user.get().getId(), Tokens.sha256(token),
                    User.now().plus(properties.passwordResetValid())));
            mail.send(templates.passwordReset(user.get().getFullName(),
                    properties.link("reset-password.html?token=" + token), properties.passwordResetValid()), email);
            log.info("Sent a password reset link to account {}.", user.get().getId());
        });
        return MessageResponse.of("If an account exists for " + email + ", we have sent it a link to reset the "
                + "password. The link works for " + properties.passwordResetValid().toMinutes() + " minutes.");
    }

    /** Checks a reset link before the page asks for the new password. */
    public Instant validateResetToken(String token, String ip) {
        limits.tokenByIp.acquire(ip);
        return usableResetToken(token).getExpiresAt();
    }

    private PasswordResetToken usableResetToken(String token) {
        PasswordResetToken t = Tokens.looksValid(token) ? resets.findByTokenHash(Tokens.sha256(token)).orElse(null) : null;
        checkUsable(t == null, t != null && t.isUsed(), t != null && t.isExpired(Instant.now()), "reset");
        users.findById(t.getUserId()).filter(User::isActive).orElseThrow(() -> invalidLink("reset"));
        return t;
    }

    /** Sets the new password, ends every session of the account, and invalidates the link. */
    public MessageResponse resetPassword(ResetPasswordRequest request, String ip) {
        limits.tokenByIp.acquire(ip);
        User user = transaction.execute(status -> {
            PasswordResetToken t = usableResetToken(request.token());
            User u = users.findById(t.getUserId()).orElseThrow();
            Inputs.samePasswords(request.password(), request.confirmPassword(), "confirmPassword");
            PasswordPolicy.check(request.password(), u.getEmail(), "password");
            u.setPasswordHash(encoder.encode(request.password()));
            u.endAllSessions();
            t.markUsed();
            resets.invalidateAll(u.getId(), User.now());
            rememberMe.removeAll(u.getId());
            return u;
        });
        limits.loginByEmail.reset(user.getEmail());
        log.info("Account {} reset its password; all its sessions were ended.", user.getId());
        Optional<String> problem = trySend(templates.passwordChanged(user.getFullName(), Instant.now()), user.getEmail());
        return new MessageResponse("Your password has been changed. Sign in with the new password.",
                problem.isEmpty(), problem.orElse(null));
    }

    // ---- Helpers ------------------------------------------------------------------------------------

    private static void checkUsable(boolean missing, boolean used, boolean expired, String kind) {
        if (missing) {
            throw invalidLink(kind);
        }
        if (used) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "TOKEN_USED", "This link has already been used. "
                    + ("reset".equals(kind) ? "Ask for a new password reset link if you still need one."
                    : "If your account is active, simply sign in."));
        }
        if (expired) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "TOKEN_EXPIRED", "This link has expired. "
                    + ("reset".equals(kind) ? "Ask for a new password reset link." : "Ask for a new verification link."));
        }
    }

    private static ApiException invalidLink(String kind) {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TOKEN", "This link is not valid. Check that you "
                + "copied the whole address from the email, or ask for a new "
                + ("reset".equals(kind) ? "password reset link." : "verification link."));
    }

    /** Sends an email whose failure must not undo the action; returns the problem, if any. */
    Optional<String> trySend(EmailTemplates.Email email, String to) {
        try {
            mail.send(email, to);
            return Optional.empty();
        } catch (ApiException e) {
            return Optional.of(e.getMessage());
        }
    }
}
