package com.kmlmap.auth;

import com.kmlmap.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

/** The account that sends the current request. */
public final class CurrentUser {

    private CurrentUser() {
    }

    public static Optional<AppUser> find() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof AppUser user
                ? Optional.of(user) : Optional.empty();
    }

    /** The signed-in account; 401 when nobody is signed in (the access rules normally answer that first). */
    public static AppUser require() {
        return find().orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "NOT_AUTHENTICATED",
                "Sign in to continue."));
    }

    public static long id() {
        return require().id();
    }
}
