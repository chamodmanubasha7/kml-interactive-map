package com.kmlmap.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Adds browser security headers to every response.
 *
 * <ul>
 *   <li><b>Content-Security-Policy</b>: the browser only runs JavaScript files
 *       served by this application (no inline scripts, no other websites), so a
 *       malicious KML description cannot run code. Images may come from HTTPS
 *       sites because the OpenStreetMap tiles are loaded from the tile servers.</li>
 *   <li><b>X-Content-Type-Options: nosniff</b>: files are only used as the type
 *       the server declares (an uploaded KML file can never be run as a script).</li>
 *   <li><b>Referrer-Policy</b>: tile servers only see this site's address, never
 *       the full page URL. The OpenStreetMap tile usage policy requires that a
 *       referrer is sent, so it must not be switched off completely.</li>
 *   <li><b>X-Frame-Options / frame-ancestors</b>: other websites cannot embed the
 *       application in a frame (clickjacking protection).</li>
 * </ul>
 */
@Component
public class SecurityHeadersFilter extends OncePerRequestFilter {

    static final String CONTENT_SECURITY_POLICY = String.join("; ",
            "default-src 'self'",
            "script-src 'self'",
            "style-src 'self' 'unsafe-inline'",
            "img-src 'self' data: blob: https:",
            "font-src 'self'",
            // Esri imagery metadata (dates); one-tile key checks of the keyed imagery providers
            "connect-src 'self' https://server.arcgisonline.com https://ibasemaps-api.arcgis.com https://api.maptiler.com",
            "object-src 'none'",
            "base-uri 'self'",
            "form-action 'self'",
            "frame-ancestors 'none'");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("Content-Security-Policy", CONTENT_SECURITY_POLICY);
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Cross-Origin-Opener-Policy", "same-origin");
        response.setHeader("Permissions-Policy", "camera=(), microphone=(), payment=(), usb=()");
        chain.doFilter(request, response);
    }
}
