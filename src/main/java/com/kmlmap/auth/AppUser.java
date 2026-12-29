package com.kmlmap.auth;

import com.kmlmap.entity.User;
import org.springframework.security.core.AuthenticatedPrincipal;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.io.Serializable;
import java.util.List;

/**
 * The signed-in account as the session keeps it. It holds no password. {@link AccountSessionFilter} compares
 * it with the database on every request, so a changed role, a disabled account or a changed password take
 * effect immediately.
 */
public record AppUser(long id, String email, String fullName, User.Role role, int sessionVersion)
        implements AuthenticatedPrincipal, Serializable {

    public static AppUser of(User user) {
        return new AppUser(user.getId(), user.getEmail(), user.getFullName(), user.getRole(),
                user.getSessionVersion());
    }

    public List<GrantedAuthority> authorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    public boolean isAdmin() {
        return role == User.Role.ADMIN;
    }

    /** Used by Spring Security for log messages: the account number, never the email address. */
    @Override
    public String getName() {
        return "user-" + id;
    }
}
