package com.kmlmap.auth;

import com.kmlmap.dto.account.AdminUserResponse;
import com.kmlmap.entity.User;
import com.kmlmap.exception.ApiException;
import com.kmlmap.repository.KmlFileRepository;
import com.kmlmap.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/**
 * Account administration (role ADMIN only, enforced by {@link SecurityConfig}). The administrator role is
 * given to verified accounts whose address is listed in APP_ADMIN_EMAILS (at startup and on verification);
 * no API can change roles, so nobody can make themselves an administrator.
 */
@Service
public class AdminService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminService.class);

    private final UserRepository users;
    private final KmlFileRepository files;
    private final AuthProperties properties;
    private final RememberMeService rememberMe;
    private final TransactionTemplate transaction;

    public AdminService(UserRepository users, KmlFileRepository files, AuthProperties properties,
                        RememberMeService rememberMe, TransactionTemplate transaction) {
        this.users = users;
        this.files = files;
        this.properties = properties;
        this.rememberMe = rememberMe;
        this.transaction = transaction;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            rememberMe.removeExpired();
            if (!properties.adminEmails().isEmpty()) {
                Integer promoted = transaction.execute(status -> users.promoteToAdmin(properties.adminEmails()));
                if (promoted != null && promoted > 0) {
                    log.info("Gave the administrator role to {} account(s) listed in APP_ADMIN_EMAILS.", promoted);
                }
            }
        } catch (RuntimeException e) {
            log.warn("Account housekeeping at startup failed: {}", e.getMessage());
        }
    }

    public List<AdminUserResponse> list() {
        return users.findAllByOrderByCreatedAtAsc().stream()
                .map(u -> AdminUserResponse.from(u, files.countByOwnerId(u.getId()))).toList();
    }

    /** Enables or disables another account; disabling ends its sessions immediately. */
    public AdminUserResponse setStatus(AppUser admin, long userId, User.Status status) {
        if (admin.id() == userId) {
            throw new ApiException(HttpStatus.FORBIDDEN, "OWN_ACCOUNT",
                    "Administrators cannot change the status of their own account.");
        }
        User user = transaction.execute(s -> {
            User u = users.findById(userId).orElseThrow(() -> ApiException.notFound("There is no account " + userId + "."));
            if (status == User.Status.ACTIVE && !u.isEmailVerified()) {
                throw ApiException.badRequest("EMAIL_NOT_VERIFIED",
                        "This account has not verified its email address yet, so it cannot be activated.");
            }
            if (u.getStatus() != status) {
                u.setStatus(status);
                if (status == User.Status.DISABLED) {
                    u.endAllSessions();
                    rememberMe.removeAll(u.getId());
                }
            }
            return u;
        });
        log.info("Administrator {} set account {} to {}.", admin.id(), userId, status);
        return AdminUserResponse.from(user, files.countByOwnerId(userId));
    }
}
