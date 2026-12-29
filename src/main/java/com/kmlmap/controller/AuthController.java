package com.kmlmap.controller;

import com.kmlmap.auth.AccountService;
import com.kmlmap.auth.AppUser;
import com.kmlmap.auth.AuthService;
import com.kmlmap.auth.CurrentUser;
import com.kmlmap.auth.RememberMeService;
import com.kmlmap.auth.SessionSupport;
import com.kmlmap.dto.account.EmailRequest;
import com.kmlmap.dto.account.LoginRequest;
import com.kmlmap.dto.account.MessageResponse;
import com.kmlmap.dto.account.RegisterRequest;
import com.kmlmap.dto.account.ResetPasswordRequest;
import com.kmlmap.dto.account.SessionResponse;
import com.kmlmap.dto.account.TokenRequest;
import com.kmlmap.dto.account.UserResponse;
import com.kmlmap.entity.User;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

/**
 * Accounts: registration, sign-in and recovery.
 * <pre>
 * POST /api/auth/register                 create an account (a verification link is emailed)     202
 * POST /api/auth/verify-email             {"token"} activate the account / confirm a new address   200
 * POST /api/auth/resend-verification      {"email"} a new verification link                      202
 * POST /api/auth/login                    {"email","password","rememberMe"} start a session      200
 * POST /api/auth/logout                   end the session (Spring Security)                      204
 * POST /api/auth/forgot-password          {"email"} email a reset link                           202
 * POST /api/auth/reset-password/validate  {"token"} is the reset link still usable?               200
 * POST /api/auth/reset-password           {"token","password","confirmPassword"}                 200
 * GET  /api/auth/me                       the signed-in account                                  200 / 401
 * GET  /api/auth/session                  {"authenticated", "user"}                              200
 * </pre>
 * Every POST needs the CSRF token (header X-XSRF-TOKEN with the value of the XSRF-TOKEN cookie).
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService auth;
    private final AccountService accounts;
    private final SessionSupport sessions;
    private final RememberMeService rememberMe;

    public AuthController(AuthService auth, AccountService accounts, SessionSupport sessions,
                          RememberMeService rememberMe) {
        this.auth = auth;
        this.accounts = accounts;
        this.sessions = sessions;
        this.rememberMe = rememberMe;
    }

    @PostMapping("/register")
    public ResponseEntity<MessageResponse> register(@Valid @RequestBody RegisterRequest request,
                                                    HttpServletRequest http) {
        return status(HttpStatus.ACCEPTED, auth.register(request, http.getRemoteAddr()));
    }

    @PostMapping("/verify-email")
    public ResponseEntity<MessageResponse> verifyEmail(@Valid @RequestBody TokenRequest request,
                                                       HttpServletRequest http) {
        return status(HttpStatus.OK, auth.verifyEmail(request.token(), http.getRemoteAddr()));
    }

    @PostMapping("/resend-verification")
    public ResponseEntity<MessageResponse> resend(@Valid @RequestBody EmailRequest request, HttpServletRequest http) {
        return status(HttpStatus.ACCEPTED, auth.resendVerification(request.email(), http.getRemoteAddr()));
    }

    @PostMapping("/login")
    public ResponseEntity<UserResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http,
                                              HttpServletResponse response) {
        User user = auth.authenticate(request.email(), request.password(), http.getRemoteAddr());
        rememberMe.logout(http, response, null); // a previous "remember me" of this browser
        sessions.signIn(AppUser.of(user), http, response);
        if (request.remember()) {
            rememberMe.create(user.getId(), response);
        }
        return status(HttpStatus.OK, accounts.profile(user.getId()));
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<MessageResponse> forgot(@Valid @RequestBody EmailRequest request, HttpServletRequest http) {
        return status(HttpStatus.ACCEPTED, auth.forgotPassword(request.email(), http.getRemoteAddr()));
    }

    @PostMapping("/reset-password/validate")
    public ResponseEntity<Map<String, Object>> validateReset(@Valid @RequestBody TokenRequest request,
                                                             HttpServletRequest http) {
        Instant expires = auth.validateResetToken(request.token(), http.getRemoteAddr());
        return status(HttpStatus.OK, Map.of("valid", true, "expiresAt", expires));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<MessageResponse> reset(@Valid @RequestBody ResetPasswordRequest request,
                                                 HttpServletRequest http) {
        return status(HttpStatus.OK, auth.resetPassword(request, http.getRemoteAddr()));
    }

    @GetMapping("/me")
    public ResponseEntity<UserResponse> me() {
        return status(HttpStatus.OK, accounts.profile(CurrentUser.id()));
    }

    @GetMapping("/session")
    public ResponseEntity<SessionResponse> session() {
        return status(HttpStatus.OK, CurrentUser.find()
                .map(user -> new SessionResponse(true, accounts.profile(user.id())))
                .orElse(new SessionResponse(false, null)));
    }

    private static <T> ResponseEntity<T> status(HttpStatus status, T body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }
}
