package com.kmlmap.land;

import com.kmlmap.config.LandProperties;
import com.kmlmap.dto.Bounds;
import com.kmlmap.land.LandMeasurer.BoundaryPoint;
import com.kmlmap.land.LandMeasurer.RingResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws the map picture of the report: OpenStreetMap tiles, the land boundary, numbered points, the
 * centroid, a scale bar and a north arrow. Without a connection to the tile server the land is drawn on a
 * plain background. Tiles are kept in memory for a week, as the tile usage policy asks.
 */
@Component
public class StaticMap {

    private static final Logger log = LoggerFactory.getLogger(StaticMap.class);
    static final int WIDTH = 780;
    static final int HEIGHT = 500;
    /** Picture pixels per map pixel: 2 keeps lines and numbers sharp in print. */
    private static final int SCALE = 2;
    private static final int TILE = 256;
    private static final int MAX_TILE_ZOOM = 19;
    private static final int MAX_CACHED = 300;
    private static final Duration KEEP = Duration.ofDays(7);
    private static final Color BOUNDARY = new Color(0xC2410C);

    private final ExternalHttp http;
    private final String tileUrl;
    private final Map<String, CachedTile> cache = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CachedTile> eldest) {
            return size() > MAX_CACHED;
        }
    };

    private record CachedTile(BufferedImage image, long loadedAt) {
    }

    /** {@code background}: false when no map tiles could be loaded. */
    public record Picture(BufferedImage image, boolean background) {
    }

    public StaticMap(ExternalHttp http, LandProperties settings) {
        this.http = http;
        this.tileUrl = settings.reportTileUrl();
    }

    /** A background map with the source that must be named on the picture. */
    public record Background(String tileUrl, String attribution, int maxZoom) {
    }

    /** Lines to draw over the land: longitude and latitude of each point. {@code label}: written at its middle, or null. */
    public record Line(List<double[]> points, Color color, float width, String label) {
    }

    public Background standard() {
        return new Background(tileUrl, "© OpenStreetMap contributors", MAX_TILE_ZOOM);
    }

    public Picture draw(List<RingResult> rings, Bounds b, double centroidLat, double centroidLon, Font font) {
        return draw(rings, b, centroidLat, centroidLon, font, standard(), List.of(), false);
    }

    /** {@code frame}: coordinates of the picture's edges and the scale as a number, for the report designer. */
    public Picture draw(List<RingResult> rings, Bounds b, double centroidLat, double centroidLon, Font font, Background source, List<Line> lines, boolean frame) {
        // Web Mercator, in world units (0..1); the zoom may lie between two tile levels.
        double left = worldX(b.west());
        double right = worldX(b.east());
        double top = worldY(b.north());
        double bottom = worldY(b.south());
        double size = Math.min(WIDTH * 0.72 / Math.max(right - left, 1e-12), HEIGHT * 0.72 / Math.max(bottom - top, 1e-12));
        double zoom = Math.clamp(Math.log(size / TILE) / Math.log(2), 1, 21.5);
        double world = TILE * Math.pow(2, zoom);
        double originX = (left + right) / 2 * world - WIDTH / 2.0;
        double originY = (top + bottom) / 2 * world - HEIGHT / 2.0;

        BufferedImage image = new BufferedImage(WIDTH * SCALE, HEIGHT * SCALE, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.scale(SCALE, SCALE);
            g.setColor(new Color(0xF1F5F9));
            g.fillRect(0, 0, WIDTH, HEIGHT);
            boolean background = drawTiles(g, zoom, originX, originY, source);
            drawLines(g, lines, world, originX, originY, font);
            drawLand(g, rings, world, originX, originY, font);
            drawCentroid(g, worldX(centroidLon) * world - originX, worldY(centroidLat) * world - originY);
            drawScaleBar(g, world, (b.south() + b.north()) / 2, font);
            drawNorthArrow(g, font);
            if (frame) {
                drawFrame(g, world, originX, originY, font);
            }
            if (background) {
                label(g, font.deriveFont(9f), source.attribution(), WIDTH - 6, HEIGHT - 7, true);
            }
            return new Picture(image, background);
        } finally {
            g.dispose();
        }
    }

    private boolean drawTiles(Graphics2D g, double zoom, double originX, double originY, Background source) {
        String tileUrl = source.tileUrl();
        if (tileUrl == null || tileUrl.isBlank()) {
            return false;
        }
        int z = (int) Math.min(source.maxZoom(), Math.round(zoom));
        double tileSize = TILE * Math.pow(2, zoom - z);
        int count = 1 << z;
        boolean any = false;
        for (int x = (int) Math.floor(originX / tileSize); x * tileSize < originX + WIDTH; x++) {
            for (int y = (int) Math.floor(originY / tileSize); y * tileSize < originY + HEIGHT; y++) {
                if (y < 0 || y >= count) {
                    continue;
                }
                BufferedImage tile;
                try {
                    tile = tile(tileUrl, z, Math.floorMod(x, count), y);
                } catch (IOException e) {
                    log.warn("A map tile for the report could not be loaded: {}", e.getMessage());
                    if (!any) {
                        return false; // probably no connection: do not wait for every tile
                    }
                    continue;
                }
                AffineTransform at = AffineTransform.getTranslateInstance(x * tileSize - originX, y * tileSize - originY);
                at.scale(tileSize / tile.getWidth(), tileSize / tile.getHeight());
                g.drawImage(tile, at, null);
                any = true;
            }
        }
        return any;
    }

    private BufferedImage tile(String tileUrl, int z, int x, int y) throws IOException {
        String url = tileUrl.replace("{z}", "" + z).replace("{x}", "" + x).replace("{y}", "" + y);
        synchronized (cache) {
            CachedTile known = cache.get(url);
            if (known != null && System.currentTimeMillis() - known.loadedAt() < KEEP.toMillis()) {
                return known.image();
            }
        }
        ExternalHttp.Answer answer = http.get(url, Duration.ofSeconds(8), 2 * 1024 * 1024);
        BufferedImage image = answer.status() == 200 ? ImageIO.read(new ByteArrayInputStream(answer.body())) : null;
        if (image == null) {
            throw new IOException("HTTP status " + answer.status());
        }
        synchronized (cache) {
            cache.put(url, new CachedTile(image, System.currentTimeMillis()));
        }
        return image;
    }

    private static void drawLines(Graphics2D g, List<Line> lines, double world, double ox, double oy, Font font) {
        for (Line line : lines) {
            Path2D path = new Path2D.Double();
            for (int i = 0; i < line.points().size(); i++) {
                double x = worldX(line.points().get(i)[0]) * world - ox;
                double y = worldY(line.points().get(i)[1]) * world - oy;
                if (i == 0) {
                    path.moveTo(x, y);
                } else {
                    path.lineTo(x, y);
                }
            }
            g.setColor(line.color());
            g.setStroke(new BasicStroke(line.width(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(path);
            if (line.label() != null) {
                double[] middle = line.points().get(line.points().size() / 2);
                int x = (int) (worldX(middle[0]) * world - ox);
                int y = (int) (worldY(middle[1]) * world - oy);
                if (x > 20 && x < WIDTH - 60 && y > 20 && y < HEIGHT - 40) {
                    label(g, font.deriveFont(8f), line.label(), x, y, false);
                }
            }
        }
    }

    /** Latitude and longitude of the edges, so that a print can be compared with other maps. */
    private static void drawFrame(Graphics2D g, double world, double ox, double oy, Font font) {
        Font small = font.deriveFont(8.5f);
        double north = latitude(oy / world);
        double south = latitude((oy + HEIGHT) / world);
        double west = ox / world * 360 - 180;
        double east = (ox + WIDTH) / world * 360 - 180;
        label(g, small, String.format(java.util.Locale.ROOT, "%.5f°, %.5f°", north, west), 8, 17, false);
        label(g, small, String.format(java.util.Locale.ROOT, "%.5f°, %.5f°", south, east), WIDTH - 8, HEIGHT - 26, true);
        g.setColor(new Color(0x475569));
        g.setStroke(new BasicStroke(1));
        g.drawRect(0, 0, WIDTH - 1, HEIGHT - 1);
        for (int i = 1; i < 4; i++) {
            int x = WIDTH * i / 4;
            int y = HEIGHT * i / 4;
            g.drawLine(x, 0, x, 6);
            g.drawLine(x, HEIGHT - 7, x, HEIGHT);
            g.drawLine(0, y, 6, y);
            g.drawLine(WIDTH - 7, y, WIDTH, y);
        }
    }

    private static double latitude(double worldY) {
        return Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * worldY))));
    }

    private static void drawLand(Graphics2D g, List<RingResult> rings, double world, double ox, double oy, Font font) {
        Path2D area = new Path2D.Double(Path2D.WIND_EVEN_ODD);
        List<Point2D> points = new ArrayList<>();
        List<String> numbers = new ArrayList<>();
        for (RingResult ring : rings) {
            for (BoundaryPoint p : ring.points()) {
                double x = worldX(p.longitude()) * world - ox;
                double y = worldY(p.latitude()) * world - oy;
                if (p.number() == 1) {
                    area.moveTo(x, y);
                } else {
                    area.lineTo(x, y);
                }
                points.add(new Point2D.Double(x, y));
                numbers.add(String.valueOf(p.number()));
            }
            area.closePath();
        }
        g.setColor(new Color(0xF9, 0x73, 0x16, 56));
        g.fill(area);
        g.setColor(new Color(255, 255, 255, 200));
        g.setStroke(new BasicStroke(5, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(area);
        g.setColor(BOUNDARY);
        g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(area);

        // Points and their numbers; where they would overlap, only the first one is written.
        List<Point2D> used = new ArrayList<>();
        Font small = font.deriveFont(9.5f);
        for (int i = 0; i < points.size(); i++) {
            Point2D p = points.get(i);
            if (used.stream().anyMatch(u -> u.distance(p) < 17)) {
                continue;
            }
            used.add(p);
            Ellipse2D dot = new Ellipse2D.Double(p.getX() - 8, p.getY() - 8, 16, 16);
            g.setColor(Color.WHITE);
            g.fill(dot);
            g.setColor(BOUNDARY);
            g.setStroke(new BasicStroke(1.4f));
            g.draw(dot);
            g.setFont(numbers.get(i).length() > 2 ? small.deriveFont(7f) : small);
            FontMetrics m = g.getFontMetrics();
            g.drawString(numbers.get(i), (float) (p.getX() - m.stringWidth(numbers.get(i)) / 2.0),
                    (float) (p.getY() + (m.getAscent() - m.getDescent()) / 2.0));
        }
    }

    private static void drawCentroid(Graphics2D g, double x, double y) {
        for (int pass = 0; pass < 2; pass++) {
            g.setColor(pass == 0 ? Color.WHITE : new Color(0x1D4ED8));
            g.setStroke(new BasicStroke(pass == 0 ? 4.5f : 2));
            g.draw(new java.awt.geom.Line2D.Double(x - 8, y, x + 8, y));
            g.draw(new java.awt.geom.Line2D.Double(x, y - 8, x, y + 8));
        }
    }

    private static void drawScaleBar(Graphics2D g, double world, double latitude, Font font) {
        double metresPerPixel = LandMeasurer.distance(latitude, 0, latitude, 360.0 / world);
        double wanted = metresPerPixel * 150;
        double step = Math.pow(10, Math.floor(Math.log10(wanted)));
        double length = step * (wanted / step >= 5 ? 5 : wanted / step >= 2 ? 2 : 1);
        int pixels = (int) Math.round(length / metresPerPixel);
        String text = length >= 1000 ? Math.round(length / 1000) + " km"
                : length >= 1 ? Math.round(length) + " m" : length + " m";
        g.setColor(new Color(255, 255, 255, 220));
        g.fillRect(10, HEIGHT - 34, pixels + 16, 26);
        g.setColor(Color.DARK_GRAY);
        g.setStroke(new BasicStroke(2));
        g.drawPolyline(new int[] {18, 18, 18 + pixels, 18 + pixels},
                new int[] {HEIGHT - 19, HEIGHT - 14, HEIGHT - 14, HEIGHT - 19}, 4);
        g.setFont(font.deriveFont(10f));
        g.drawString(text, 22, HEIGHT - 20);
    }

    private static void drawNorthArrow(Graphics2D g, Font font) {
        int x = WIDTH - 30;
        g.setColor(new Color(255, 255, 255, 225));
        g.fillRoundRect(x - 16, 10, 32, 46, 8, 8);
        Path2D arrow = new Path2D.Double();
        arrow.moveTo(x, 15);
        arrow.lineTo(x + 8, 37);
        arrow.lineTo(x, 32);
        arrow.lineTo(x - 8, 37);
        arrow.closePath();
        g.setColor(Color.DARK_GRAY);
        g.fill(arrow);
        g.setFont(font.deriveFont(12f));
        g.drawString("N", x - g.getFontMetrics().stringWidth("N") / 2, 51);
    }

    private static void label(Graphics2D g, Font font, String text, int x, int y, boolean right) {
        g.setFont(font);
        int width = g.getFontMetrics().stringWidth(text);
        int start = right ? x - width : x;
        g.setColor(new Color(255, 255, 255, 215));
        g.fillRect(start - 4, y - 11, width + 8, 15);
        g.setColor(Color.DARK_GRAY);
        g.drawString(text, start, y);
    }

    private static double worldX(double longitude) {
        return (longitude + 180) / 360;
    }

    private static double worldY(double latitude) {
        double sin = Math.sin(Math.toRadians(Math.clamp(latitude, -85.0511, 85.0511)));
        return 0.5 - Math.log((1 + sin) / (1 - sin)) / (4 * Math.PI);
    }
}
