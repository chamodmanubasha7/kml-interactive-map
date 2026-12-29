package com.kmlmap.config;

import com.kmlmap.exception.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Set;

/**
 * Protection against cross-site request forgery (CSRF): another website that
 * the user visits must not be able to upload or delete files in this
 * application through the user's browser.
 *
 * <p>Every request that changes data (POST, PUT, PATCH, DELETE under /api) must
 * carry the header {@code X-Requested-With: XMLHttpRequest}. The application's
 * own page always sends it. A browser only lets another website send such a
 * header after asking this server first (a CORS "preflight"), and this server
 * does not allow other websites unless CORS_ALLOWED_ORIGINS lists them.</p>
 *
 * <p>Tools such as Postman or curl must send the header as well.</p>
 */
public class RequestGuardInterceptor implements HandlerInterceptor {

    public static final String HEADER = "X-Requested-With";
    public static final String HEADER_VALUE = "XMLHttpRequest";
    private static final Set<String> CHANGING_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (CHANGING_METHODS.contains(request.getMethod()) && !HEADER_VALUE.equals(request.getHeader(HEADER))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "MISSING_REQUEST_HEADER",
                    "Changes must come from the application's own page: the request has no \""
                            + HEADER + ": " + HEADER_VALUE + "\" header.");
        }
        return true;
    }
}
