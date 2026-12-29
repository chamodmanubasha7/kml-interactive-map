package com.kmlmap.auth;

import com.kmlmap.dto.ApiError;
import com.kmlmap.repository.UserRepository;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderNotFoundException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.DelegatingSecurityContextRepository;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * Who may open what. Sign-in uses one method throughout: a server-side session (HTTP-only cookie KMLSESSION)
 * that holds the account, started by POST /api/auth/login, optionally restored by the "remember me" cookie.
 * <ul>
 *   <li>public: the home and about pages, the account pages (sign in, register, forgot / reset password,
 *       verify email), static files, health, and the sign-in / registration / recovery API;</li>
 *   <li>administrators only: /api/admin/** and /api/system/**;</li>
 *   <li>everything else needs a signed-in account. Pages answer with a redirect to the sign-in page, the
 *       API with 401 JSON.</li>
 * </ul>
 * Every request that changes data needs the CSRF token (cookie XSRF-TOKEN, header X-XSRF-TOKEN).
 */
@Configuration
public class SecurityConfig {

    static final String[] PUBLIC_PAGES = {"/", "/index.html", "/about.html", "/login.html", "/register.html",
            "/forgot-password.html", "/reset-password.html", "/verify-email.html", "/terms.html", "/error",
            "/error/**", "/css/**", "/js/**", "/vendor/**", "/images/**", "/favicon.ico"};

    static final String[] PUBLIC_API = {"/api/health", "/api/health/**", "/api/auth/session",
            "/api/auth/register", "/api/auth/login", "/api/auth/verify-email", "/api/auth/resend-verification",
            "/api/auth/forgot-password", "/api/auth/reset-password", "/api/auth/reset-password/validate"};

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new DelegatingSecurityContextRepository(new RequestAttributeSecurityContextRepository(),
                new HttpSessionSecurityContextRepository());
    }

    @Bean
    CsrfTokenRepository csrfTokenRepository(AuthProperties properties) {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookieCustomizer(cookie -> cookie.sameSite("Lax").secure(properties.secureCookies()).path("/"));
        return repository;
    }

    /**
     * Sign-in is done by {@link AuthService}, never by Spring's form or basic login. Having this bean also
     * stops Spring Boot from creating its default user with a generated password.
     */
    @Bean
    AuthenticationManager authenticationManager() {
        return authentication -> {
            throw new ProviderNotFoundException("Accounts sign in through POST /api/auth/login.");
        };
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityContextRepository contexts,
                                            CsrfTokenRepository csrfTokens, UserRepository users,
                                            RememberMeService rememberMe, SessionSupport sessions,
                                            JsonMapper json) throws Exception {
        http
                .securityContext(c -> c.securityContextRepository(contexts))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .csrf(c -> c.csrfTokenRepository(csrfTokens).csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler()))
                // Cache-Control is set per response (no-store for the API); the other browser security headers
                // come from Spring Security here and from SecurityHeadersFilter (Content-Security-Policy).
                .headers(h -> h.cacheControl(cache -> cache.disable()).frameOptions(f -> f.deny()))
                .formLogin(f -> f.disable())
                .httpBasic(b -> b.disable())
                .requestCache(r -> r.disable())
                .addFilterBefore(new AccountSessionFilter(users, rememberMe, sessions), CsrfFilter.class)
                .logout(l -> l.logoutUrl("/api/auth/logout")
                        .addLogoutHandler(rememberMe)
                        .invalidateHttpSession(true)
                        .clearAuthentication(true)
                        .deleteCookies("KMLSESSION")
                        .logoutSuccessHandler((request, response, auth) -> response.setStatus(HttpStatus.NO_CONTENT.value())))
                .authorizeHttpRequests(a -> a
                        .dispatcherTypeMatchers(DispatcherType.FORWARD, DispatcherType.ERROR).permitAll()
                        .requestMatchers(PUBLIC_PAGES).permitAll()
                        .requestMatchers(PUBLIC_API).permitAll()
                        .requestMatchers("/api/admin/**", "/api/system/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((request, response, ex) -> {
                            if (isApi(request)) {
                                write(json, request, response, HttpStatus.UNAUTHORIZED, "NOT_AUTHENTICATED",
                                        "Sign in to continue.");
                            } else {
                                String path = request.getRequestURI().substring(request.getContextPath().length());
                                String query = request.getQueryString() == null ? "" : "?" + request.getQueryString();
                                response.sendRedirect(request.getContextPath() + "/login.html?next="
                                        + URLEncoder.encode(path + query, StandardCharsets.UTF_8));
                            }
                        })
                        .accessDeniedHandler((request, response, ex) -> {
                            if (ex instanceof CsrfException) {
                                write(json, request, response, HttpStatus.FORBIDDEN, "CSRF_TOKEN_INVALID",
                                        "The security token of this page is missing or out of date. Reload the "
                                                + "page and try again.");
                            } else if (isApi(request)) {
                                write(json, request, response, HttpStatus.FORBIDDEN, "ACCESS_DENIED",
                                        "Your account is not allowed to do this.");
                            } else {
                                response.sendError(HttpStatus.FORBIDDEN.value());
                            }
                        }));
        return http.build();
    }

    private static boolean isApi(HttpServletRequest request) {
        return request.getRequestURI().startsWith(request.getContextPath() + "/api/");
    }

    private static void write(JsonMapper json, HttpServletRequest request, HttpServletResponse response,
                              HttpStatus status, String code, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader("Cache-Control", "no-store");
        json.writeValue(response.getOutputStream(),
                new ApiError(status.value(), code, message, request.getRequestURI(), Instant.now(), null));
    }
}
