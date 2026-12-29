package com.kmlmap.platform.gis;

import com.kmlmap.land.ExternalHttp;
import org.locationtech.jts.algorithm.locate.IndexedPointInAreaLocator;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Location;
import org.locationtech.jts.geom.util.GeometryEditor;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;

/**
 * Pixels of web map tiles around a place. Positions are "world" positions of Web Mercator: 0..1 from the
 * north-west corner. Tiles are kept in memory for some time, because neighbouring questions need the same ones.
 */
final class Raster {

    static final double EQUATOR = 40_075_016.685578488;
    private static final int TILE = 256;
    private static final int MAX_CACHED = 400;
    private static final Semaphore CONNECTIONS = new Semaphore(8);
    private static final Map<String, Tile> CACHE = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Tile> eldest) {
            return size() > MAX_CACHED;
        }
    };

    private record Tile(int[] pixels, String source) {
    }

    final int zoom;
    final int x0;
    final int y0;
    final int width;
    final int height;
    private final int[] argb;
    /** What the server says the tiles were made from (elevation tiles name their sources). */
    final Set<String> sources = new TreeSet<>();

    private Raster(int zoom, int x0, int y0, int width, int height) {
        this.zoom = zoom;
        this.x0 = x0;
        this.y0 = y0;
        this.width = width;
        this.height = height;
        this.argb = new int[width * height];
    }

    /** The most detailed zoom at which the area is at most {@code maxPixels} wide and high. */
    static int zoomFor(Envelope world, int maxPixels, int maxZoom) {
        double size = Math.max(world.getWidth(), world.getHeight());
        int zoom = maxZoom;
        while (zoom > 0 && size * TILE * Math.pow(2, zoom) > maxPixels) {
            zoom--;
        }
        return zoom;
    }

    static Raster load(ExternalHttp http, String url, Envelope world, int zoom) throws IOException {
        double scale = TILE * Math.pow(2, zoom);
        int x0 = (int) Math.floor(world.getMinX() * scale);
        int y0 = (int) Math.max(0, Math.floor(world.getMinY() * scale));
        int x1 = (int) Math.ceil(world.getMaxX() * scale);
        int y1 = (int) Math.min(scale, Math.ceil(world.getMaxY() * scale));
        Raster r = new Raster(zoom, x0, y0, Math.max(3, x1 - x0), Math.max(3, y1 - y0));
        int count = 1 << zoom;
        record Place(int x, int y, Future<Tile> tile) {
        }
        List<Place> places = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int tx = Math.floorDiv(r.x0, TILE); tx * TILE < r.x0 + r.width; tx++) {
                for (int ty = Math.floorDiv(r.y0, TILE); ty * TILE < r.y0 + r.height && ty < count; ty++) {
                    String address = url.replace("{z}", "" + zoom).replace("{x}", "" + Math.floorMod(tx, count)).replace("{y}", "" + ty);
                    places.add(new Place(tx, ty, pool.submit(() -> tile(http, address))));
                }
            }
        }
        for (Place p : places) {
            Tile t;
            try {
                t = p.tile().get();
            } catch (ExecutionException e) {
                throw e.getCause() instanceof IOException io ? io : new IOException(e.getCause());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted", e);
            }
            if (t.source() != null) {
                for (String s : t.source().split(",")) {
                    r.sources.add(s.strip().replaceAll("/.*", ""));
                }
            }
            for (int y = 0; y < TILE; y++) {
                int py = p.y() * TILE + y - r.y0;
                if (py < 0 || py >= r.height) {
                    continue;
                }
                for (int x = 0; x < TILE; x++) {
                    int px = p.x() * TILE + x - r.x0;
                    if (px >= 0 && px < r.width) {
                        r.argb[py * r.width + px] = t.pixels()[y * TILE + x];
                    }
                }
            }
        }
        return r;
    }

    private static Tile tile(ExternalHttp http, String url) throws IOException {
        synchronized (CACHE) {
            Tile known = CACHE.get(url);
            if (known != null) {
                return known;
            }
        }
        CONNECTIONS.acquireUninterruptibly();
        try {
            ExternalHttp.Answer a = http.get(url, Duration.ofSeconds(15), 2 * 1024 * 1024);
            if (a.status() != 200) {
                throw new IOException("HTTP status " + a.status());
            }
            Tile t = new Tile(pixels(a.body(), TILE, TILE), a.headers().firstValue("x-amz-meta-x-imagery-sources").orElse(null));
            synchronized (CACHE) {
                CACHE.put(url, t);
            }
            return t;
        } finally {
            CONNECTIONS.release();
        }
    }

    static int[] pixels(byte[] png, int width, int height) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
        if (image == null || image.getWidth() != width || image.getHeight() != height) {
            throw new IOException("The answer is not a picture of the expected size");
        }
        return image.getRGB(0, 0, width, height, null, 0, width);
    }

    int argb(int x, int y) {
        return argb[Math.clamp(y, 0, height - 1) * width + Math.clamp(x, 0, width - 1)];
    }

    /** Longitude and latitude to world positions. */
    static Geometry world(Geometry geographic) {
        return new GeometryEditor(geographic.getFactory()).edit(geographic, new GeometryEditor.CoordinateOperation() {
            @Override
            public Coordinate[] edit(Coordinate[] c, Geometry g) {
                Coordinate[] out = new Coordinate[c.length];
                for (int i = 0; i < c.length; i++) {
                    out[i] = world(c[i].x, c[i].y);
                }
                return out;
            }
        });
    }

    static Coordinate world(double longitude, double latitude) {
        double s = Math.sin(Math.toRadians(Math.clamp(latitude, -85.05, 85.05)));
        return new Coordinate((longitude + 180) / 360, 0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI));
    }

    static double latitude(double worldY) {
        return Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * worldY))));
    }

    /** Which pixels of a picture of {@code extent} (world) have their middle in the land. At least one is chosen. */
    static boolean[] inside(Geometry world, Envelope extent, int width, int height) {
        IndexedPointInAreaLocator locator = new IndexedPointInAreaLocator(world);
        boolean[] in = new boolean[width * height];
        boolean any = false;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                Coordinate c = new Coordinate(extent.getMinX() + (x + 0.5) * extent.getWidth() / width, extent.getMinY() + (y + 0.5) * extent.getHeight() / height);
                boolean hit = locator.locate(c) != Location.EXTERIOR;
                in[y * width + x] = hit;
                any |= hit;
            }
        }
        if (!any) {
            Coordinate c = world.getInteriorPoint().getCoordinate();
            int x = Math.clamp((int) ((c.x - extent.getMinX()) / extent.getWidth() * width), 0, width - 1);
            int y = Math.clamp((int) ((c.y - extent.getMinY()) / extent.getHeight() * height), 0, height - 1);
            in[y * width + x] = true;
        }
        return in;
    }

    boolean[] inside(Geometry world) {
        double scale = TILE * Math.pow(2, zoom);
        return inside(world, new Envelope(x0 / scale, (x0 + width) / scale, y0 / scale, (y0 + height) / scale), width, height);
    }
}
