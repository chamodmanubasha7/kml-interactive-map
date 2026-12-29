package com.kmlmap.land;

import com.kmlmap.config.LandProperties;
import com.kmlmap.dto.Bounds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Comparator;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Reads OpenStreetMap data through the public Overpass API servers, politely: one request at a time, a
 * growing pause after a refusal, and the next server when one is busy.
 */
@Component
public class OverpassClient {

    /** Most features read per request (buildings are counted separately from everything else). */
    static final int MAX_ELEMENTS = 6000;
    private static final int MAX_BYTES = 60 * 1024 * 1024;
    private static final long TOTAL_TIME_MS = 90_000;
    private static final Logger log = LoggerFactory.getLogger(OverpassClient.class);

    private final ExternalHttp http;
    private final JsonMapper json;
    private final List<String> servers;
    private final Semaphore oneAtATime = new Semaphore(1, true);
    /** When each server last failed: such a server is asked last for {@link #COOL_DOWN_MS}. */
    private final Map<String, Long> lastFailure = new ConcurrentHashMap<>();
    private static final long COOL_DOWN_MS = 10 * 60_000L;

    public OverpassClient(ExternalHttp http, JsonMapper json, LandProperties settings) {
        this.http = http;
        this.json = json;
        this.servers = settings.overpassUrls().stream().map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    public record Answer(String server, JsonNode root) {
    }

    /**
     * Everything mapped in the box, the mapped areas that contain the given point (a large forest can contain the
     * whole box without having a single point in it), and the administrative areas there.
     */
    static String query(Bounds box, double latitude, double longitude) {
        String b = String.format(Locale.ROOT, "(%.7f,%.7f,%.7f,%.7f)", box.south(), box.west(), box.north(), box.east());
        StringBuilder q = new StringBuilder("[out:json][timeout:25][maxsize:134217728];\n");
        q.append(String.format(Locale.ROOT, "is_in(%.7f,%.7f)->.here;\n", latitude, longitude));
        q.append("area.here[\"boundary\"=\"administrative\"][\"name\"]->.admin;\n.admin out tags;\n(\n");
        for (String filter : List.of("[\"landuse\"]", "[\"natural\"]", "[\"leisure\"]", "[\"amenity\"]",
                "[\"boundary\"=\"protected_area\"]")) {
            q.append("way(pivot.here)").append(filter).append(";rel(pivot.here)").append(filter).append(";\n");
        }
        q.append("way[\"highway\"]").append(b).append(";\n");
        for (String key : List.of("landuse", "natural", "waterway", "leisure", "amenity", "healthcare", "shop", "office",
                "craft", "tourism", "historic", "man_made")) {
            q.append("nwr[\"").append(key).append("\"]").append(b).append(";\n");
        }
        q.append("node[\"place\"]").append(b).append(";\n)->.general;\n");
        q.append(".general out body geom ").append(MAX_ELEMENTS).append(";\n");
        q.append("(way[\"building\"]").append(b).append(";rel[\"building\"]").append(b)
                .append(";)->.allbuildings;\n(.allbuildings; - .general;);\nout body geom ").append(MAX_ELEMENTS)
                .append(";\n");
        return q.toString();
    }

    public Answer read(Bounds box, double latitude, double longitude) throws IOException {
        if (servers.isEmpty()) {
            throw new IOException("No Overpass server is configured");
        }
        String form = "data=" + URLEncoder.encode(query(box, latitude, longitude), StandardCharsets.UTF_8);
        try {
            if (!oneAtATime.tryAcquire(45, TimeUnit.SECONDS)) {
                throw new IOException("Another lookup is still running");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
        long end = System.currentTimeMillis() + TOTAL_TIME_MS;
        try {
            String problem = "";
            for (int round = 0; round < 3; round++) {
                if (round > 0) {
                    pause(2_000L << round);
                }
                for (String server : inOrder()) {
                    long left = end - System.currentTimeMillis();
                    if (left < 3_000) {
                        throw new IOException("No server answered in time. Last problem: " + problem);
                    }
                    try {
                        return new Answer(server, ask(server, form, Duration.ofMillis(Math.min(left, 35_000))));
                    } catch (IOException e) {
                        lastFailure.put(server, System.currentTimeMillis());
                        problem = server + ": " + e.getMessage();
                        log.warn("Overpass server did not answer usefully: {}", problem);
                    }
                }
            }
            throw new IOException("All servers are busy. Last problem: " + problem);
        } finally {
            oneAtATime.release();
        }
    }

    /** The configured order, except that servers which failed in the last minutes come last. */
    private List<String> inOrder() {
        long now = System.currentTimeMillis();
        return servers.stream()
                .sorted(Comparator.comparing((String s) -> now - lastFailure.getOrDefault(s, 0L) < COOL_DOWN_MS))
                .toList();
    }

    private JsonNode ask(String server, String form, Duration timeout) throws IOException {
        ExternalHttp.Answer answer = http.postForm(server, form, timeout, MAX_BYTES);
        if (answer.status() != 200) {
            throw new IOException("HTTP status " + answer.status());
        }
        JsonNode root;
        try {
            root = json.readTree(answer.body());
        } catch (JacksonException e) {
            throw new IOException("The answer is not JSON" + serverError(answer.body()));
        }
        String remark = root.path("remark").asString("");
        if (remark.contains("error")) {
            throw new IOException(remark.length() > 200 ? remark.substring(0, 200) : remark);
        }
        if (!root.path("elements").isArray()) {
            throw new IOException("The answer has no elements");
        }
        return root;
    }

    /** Overpass reports its own failures (for example a broken database) as a small HTML page. */
    static String serverError(byte[] body) {
        String text = new String(body, 0, Math.min(body.length, 4096), StandardCharsets.UTF_8);
        int at = text.indexOf("Error</strong>:");
        if (at < 0) {
            return "";
        }
        String message = text.substring(at + 15).replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").strip();
        return ": " + (message.length() > 160 ? message.substring(0, 160) : message);
    }

    private static void pause(long ms) throws IOException {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
    }
}
