package com.kmlmap.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.Duration;
import java.util.List;

/**
 * Web settings:
 * <ul>
 *   <li><b>Caching</b>: every library in {@code static/vendor/} lives in a folder
 *       whose name contains its version (for example {@code vendor/leaflet-1.9.4/}),
 *       so its files never change and browsers may keep them for a year. The
 *       application's own files are re-validated on every page load instead
 *       ({@code spring.web.resources.cache.cachecontrol.no-cache}).</li>
 *   <li><b>CSRF protection</b> for the API ({@link RequestGuardInterceptor}).</li>
 *   <li><b>CORS</b>: by default only the application's own page may use the API.
 *       Other websites can be allowed with CORS_ALLOWED_ORIGINS
 *       (comma-separated, for example {@code https://maps.example.org}).</li>
 * </ul>
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger(WebConfig.class);

    private final List<String> allowedOrigins;

    public WebConfig(@Value("${app.cors.allowed-origins:}") List<String> allowedOrigins) {
        this.allowedOrigins = allowedOrigins.stream().map(String::strip).filter(origin -> !origin.isEmpty()).toList();
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/vendor/**")
                .addResourceLocations("classpath:/static/vendor/")
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable());
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new RequestGuardInterceptor()).addPathPatterns("/api/**");
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        if (allowedOrigins.isEmpty()) {
            return; // same origin only
        }
        log.info("Other websites allowed to use the API (CORS): {}", allowedOrigins);
        registry.addMapping("/api/**")
                .allowedOrigins(allowedOrigins.toArray(String[]::new))
                .allowedMethods("GET", "POST", "PATCH", "DELETE")
                .allowedHeaders("Accept", "Content-Type", RequestGuardInterceptor.HEADER)
                .maxAge(3600);
    }
}
