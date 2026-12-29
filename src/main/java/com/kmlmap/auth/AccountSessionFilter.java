package com.kmlmap.auth;

import com.kmlmap.entity.User;
import com.kmlmap.repository.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

/**
 * Runs before the access rules on every request (except static files):
 * <ul>
 *   <li>a signed-in session is checked against the database: if the account was deleted or disabled, or its
 *       sessions were ended (password changed, "sign out other devices"), the session ends here; otherwise
 *       the session gets the current name, address and role;</li>
 *   <li>without a session, a valid "remember me" cookie signs the account in again (new session).</li>
 * </ul>
 */
public class AccountSessionFilter extends OncePerRequestFilter {

    private final UserRepository users;
    private final RememberMeService rememberMe;
    private final SessionSupport sessions;

    public AccountSessionFilter(UserRepository users, RememberMeService rememberMe, SessionSupport sessions) {
        this.users = users;
        this.rememberMe = rememberMe;
        this.sessions = sessions;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return path.startsWith("/css/") || path.startsWith("/js/") || path.startsWith("/vendor/")
                || path.startsWith("/images/") || path.equals("/favicon.ico");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<AppUser> signedIn = CurrentUser.find();
        if (signedIn.isPresent()) {
            AppUser session = signedIn.get();
            User user = users.findById(session.id()).orElse(null);
            if (user == null || !user.isActive() || user.getSessionVersion() != session.sessionVersion()) {
                sessions.signOut(request);
            } else {
                AppUser current = AppUser.of(user);
                if (!current.equals(session)) {
                    sessions.store(current, request, response);
                }
            }
        }
        if (CurrentUser.find().isEmpty()) {
            rememberMe.userOf(request, response).flatMap(users::findById).ifPresent(user -> {
                if (user.isActive()) {
                    sessions.signIn(AppUser.of(user), request, response);
                } else {
                    rememberMe.logout(request, response, null);
                }
            });
        }
        chain.doFilter(request, response);
    }
}
