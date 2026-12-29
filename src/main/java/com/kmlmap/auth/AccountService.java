package com.kmlmap.auth;

import com.kmlmap.dto.account.ChangePasswordRequest;
import com.kmlmap.dto.account.DeleteAccountRequest;
import com.kmlmap.dto.account.MessageResponse;
import com.kmlmap.dto.account.UpdateProfileRequest;
import com.kmlmap.dto.account.UserResponse;
import com.kmlmap.entity.EmailVerificationToken;
import com.kmlmap.entity.User;
import com.kmlmap.exception.ApiException;
import com.kmlmap.mail.EmailTemplates;
import com.kmlmap.mail.MailService;
import com.kmlmap.repository.EmailVerificationTokenRepository;
import com.kmlmap.repository.KmlFileRepository;
import com.kmlmap.repository.PasswordResetTokenRepository;
import com.kmlmap.repository.UserRepository;
import com.kmlmap.service.KmlStorageService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The signed-in account's own data. Every method works on the account of the session ({@link AppUser}); no
 * method takes an account number from the request, so no one can change another account. Sensitive changes
 * (email address, password, signing out other devices, deletion) need the current password.
 */
@Service
public class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);

    private final UserRepository users;
    private final EmailVerificationTokenRepository verifications;
    private final PasswordResetTokenRepository resets;
    private final KmlFileRepository files;
    private final KmlStorageService storage;
    private final ProfilePictureService pictures;
    private final PasswordEncoder encoder;
    private final MailService mail;
    private final EmailTemplates templates;
    private final AuthProperties properties;
    private final RateLimits limits;
    private final RememberMeService rememberMe;
    private final SessionSupport sessions;
    private final TransactionTemplate transaction;

    public AccountService(UserRepository users, EmailVerificationTokenRepository verifications,
                          PasswordResetTokenRepository resets, KmlFileRepository files, KmlStorageService storage,
                          ProfilePictureService pictures, PasswordEncoder encoder, MailService mail,
                          EmailTemplates templates, AuthProperties properties, RateLimits limits,
                          RememberMeService rememberMe, SessionSupport sessions, TransactionTemplate transaction) {
        this.users = users;
        this.verifications = verifications;
        this.resets = resets;
        this.files = files;
        this.storage = storage;
        this.pictures = pictures;
        this.encoder = encoder;
        this.mail = mail;
        this.templates = templates;
        this.properties = properties;
        this.limits = limits;
        this.rememberMe = rememberMe;
        this.sessions = sessions;
        this.transaction = transaction;
    }

    public UserResponse profile(long userId) {
        return response(load(userId));
    }

    UserResponse response(User user) {
        String pending = verifications
                .findFirstByUserIdAndNewEmailIsNotNullAndUsedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(
                        user.getId(), Instant.now())
                .map(EmailVerificationToken::getNewEmail).orElse(null);
        return UserResponse.from(user, pending);
    }

    private User load(long userId) {
        return users.findById(userId).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED,
                "NOT_AUTHENTICATED", "Your account no longer exists. Sign in again."));
    }

    /** 400 WRONG_PASSWORD (field currentPassword) unless the password is the account's. Limited per account. */
    private void verifyPassword(User user, String password) {
        String key = "user-" + user.getId();
        limits.passwordCheckByUser.check(key);
        if (password == null || password.isEmpty() || !encoder.matches(password, user.getPasswordHash())) {
            limits.passwordCheckByUser.record(key);
            throw Inputs.invalid("WRONG_PASSWORD", "The current password is not correct.", "currentPassword");
        }
    }

    // ---- Profile -------------------------------------------------------------------------------------

    public record ProfileUpdate(UserResponse user, String message) {
    }

    /**
     * Changes the name. A different email address needs the current password and is only used once the
     * link sent to it has been opened; if that email cannot be sent, nothing changes.
     */
    public ProfileUpdate update(AppUser session, UpdateProfileRequest request, HttpServletRequest http,
                                HttpServletResponse response) {
        String name = Inputs.fullName(request.fullName());
        String newEmail = request.email() == null || request.email().isBlank() ? null
                : Inputs.email(request.email(), "email");
        String message = transaction.execute(status -> {
            User user = load(session.id());
            if (!user.getFullName().equals(name)) {
                user.setFullName(name);
            }
            if (newEmail == null || newEmail.equals(user.getEmail())) {
                return "Your profile has been saved.";
            }
            verifyPassword(user, request.currentPassword());
            if (users.existsByEmail(newEmail)) {
                throw new ApiException(HttpStatus.CONFLICT, "EMAIL_IN_USE",
                        "This email address is already used by another account.", Map.of("field", "email"));
            }
            mail.requireConfigured();
            limits.mailByAddress.acquire(newEmail);
            verifications.invalidateOpen(user.getId(), true, User.now());
            String token = Tokens.newToken();
            verifications.save(new EmailVerificationToken(user.getId(), Tokens.sha256(token), newEmail,
                    User.now().plus(properties.verificationValid())));
            mail.send(templates.confirmEmailChange(user.getFullName(), newEmail,
                    properties.link("verify-email.html?token=" + token), properties.verificationValid()), newEmail);
            log.info("Account {} asked to change its email address.", user.getId());
            return "Your profile has been saved. We sent a confirmation link to " + newEmail
                    + ": your address changes once you open it.";
        });
        User user = load(session.id());
        sessions.store(AppUser.of(user), http, response);
        return new ProfileUpdate(response(user), message);
    }

    public UserResponse cancelEmailChange(AppUser session) {
        transaction.executeWithoutResult(status -> verifications.invalidateOpen(session.id(), true, User.now()));
        return profile(session.id());
    }

    public UserResponse setPicture(AppUser session, MultipartFile file) {
        String stored = pictures.store(session.id(), file);
        String previous = transaction.execute(status -> {
            User user = load(session.id());
            String old = user.getProfileImage();
            user.setProfileImage(stored);
            return old;
        });
        pictures.delete(previous);
        return profile(session.id());
    }

    public UserResponse removePicture(AppUser session) {
        String previous = transaction.execute(status -> {
            User user = load(session.id());
            String old = user.getProfileImage();
            user.setProfileImage(null);
            return old;
        });
        pictures.delete(previous);
        return profile(session.id());
    }

    public Path picture(AppUser session) {
        return pictures.resolve(load(session.id()).getProfileImage());
    }

    // ---- Password and sessions ----------------------------------------------------------------------

    /** Changes the password; every other session and "remember me" sign-in of the account ends. */
    public MessageResponse changePassword(AppUser session, ChangePasswordRequest request, HttpServletRequest http,
                                          HttpServletResponse response) {
        User user = transaction.execute(status -> {
            User u = load(session.id());
            verifyPassword(u, request.currentPassword());
            Inputs.samePasswords(request.newPassword(), request.confirmPassword(), "confirmPassword");
            PasswordPolicy.check(request.newPassword(), u.getEmail(), "newPassword");
            if (encoder.matches(request.newPassword(), u.getPasswordHash())) {
                throw Inputs.invalid("SAME_PASSWORD", "Choose a password different from the current one.", "newPassword");
            }
            u.setPasswordHash(encoder.encode(request.newPassword()));
            u.endAllSessions();
            resets.invalidateAll(u.getId(), User.now());
            rememberMe.removeOthers(u.getId(), http);
            return u;
        });
        sessions.store(AppUser.of(user), http, response); // this browser stays signed in
        log.info("Account {} changed its password; its other sessions were ended.", user.getId());
        Optional<String> problem = trySend(templates.passwordChanged(user.getFullName(), Instant.now()), user.getEmail());
        return new MessageResponse("Your password has been changed. Other devices have been signed out.",
                problem.isEmpty(), problem.orElse(null));
    }

    public MessageResponse signOutOtherSessions(AppUser session, String currentPassword, HttpServletRequest http,
                                                HttpServletResponse response) {
        User user = transaction.execute(status -> {
            User u = load(session.id());
            verifyPassword(u, currentPassword);
            u.endAllSessions();
            rememberMe.removeOthers(u.getId(), http);
            return u;
        });
        sessions.store(AppUser.of(user), http, response);
        return MessageResponse.of("All other devices and browsers have been signed out.");
    }

    // ---- Deletion ------------------------------------------------------------------------------------

    /**
     * Deletes the account in one transaction, with the account's own KML files, their placemarks and land
     * records (ON DELETE CASCADE), its tokens and remembered sign-ins. Files of other accounts are never
     * touched: the delete statement names this account's id. Stored files are removed after the commit.
     */
    public MessageResponse delete(AppUser session, DeleteAccountRequest request, HttpServletRequest http,
                                  HttpServletResponse response) {
        if (!"DELETE".equals(request.confirmation().strip())) {
            throw Inputs.invalid("CONFIRMATION_REQUIRED", "Type DELETE (in capital letters) to confirm.", "confirmation");
        }
        record Deleted(String name, String email, String picture, List<String> fileIds) {
        }
        Deleted deleted = transaction.execute(status -> {
            User user = load(session.id());
            verifyPassword(user, request.currentPassword());
            List<String> fileIds = files.findIdsByOwnerId(user.getId());
            int removed = files.deleteAllOfOwner(user.getId());
            users.delete(user);
            users.flush();
            if (removed != fileIds.size()) {
                log.warn("Account {}: expected {} files, deleted {}.", user.getId(), fileIds.size(), removed);
            }
            return new Deleted(user.getFullName(), user.getEmail(), user.getProfileImage(), fileIds);
        });
        for (String id : deleted.fileIds()) {
            try {
                storage.delete(id + ".kml");
            } catch (IOException e) {
                log.error("The stored file {}.kml of a deleted account could not be removed.", id, e);
            }
        }
        pictures.delete(deleted.picture());
        rememberMe.clearCookie(response);
        sessions.signOut(http);
        log.info("Account {} was deleted with {} KML files.", session.id(), deleted.fileIds().size());
        Optional<String> problem = trySend(templates.accountDeleted(deleted.name()), deleted.email());
        return new MessageResponse("Your account and all its data have been deleted.", problem.isEmpty(),
                problem.orElse(null));
    }

    private Optional<String> trySend(EmailTemplates.Email email, String to) {
        try {
            mail.send(email, to);
            return Optional.empty();
        } catch (ApiException e) {
            return Optional.of(e.getMessage());
        }
    }
}
