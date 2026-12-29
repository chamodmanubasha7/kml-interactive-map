package com.kmlmap.land;

import com.kmlmap.config.LandProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Requests to the OpenStreetMap servers, with this application's name, time limits and a size limit. */
@Component
public class ExternalHttp {

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private final String userAgent;

    public ExternalHttp(LandProperties settings) {
        this.userAgent = settings.userAgent();
    }

    public record Answer(int status, byte[] body, java.net.http.HttpHeaders headers) {
    }

    public Answer get(String url, Duration timeout, int maxBytes) throws IOException {
        return send(HttpRequest.newBuilder(URI.create(url)).GET(), timeout, maxBytes);
    }

    public Answer postForm(String url, String form, Duration timeout, int maxBytes) throws IOException {
        return send(HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)), timeout, maxBytes);
    }

    private Answer send(HttpRequest.Builder request, Duration timeout, int maxBytes) throws IOException {
        try {
            HttpResponse<InputStream> response = client.send(request.header("User-Agent", userAgent).timeout(timeout)
                    .build(), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body()) {
                byte[] body = in.readNBytes(maxBytes + 1);
                if (body.length > maxBytes) {
                    throw new IOException("The answer is larger than " + maxBytes + " bytes");
                }
                return new Answer(response.statusCode(), body, response.headers());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
    }
}
