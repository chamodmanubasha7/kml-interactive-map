package com.kmlmap.platform.gis;

import com.kmlmap.exception.ApiException;
import com.kmlmap.land.ExternalHttp;
import com.kmlmap.platform.core.GeoJson;
import com.kmlmap.platform.team.Access;
import com.kmlmap.platform.team.AccessService;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Elevation, slope, contours and profiles from open elevation tiles (Terrain Tiles on AWS, "terrarium" format:
 * height = red × 256 + green + blue / 256 − 32768 metres). Everything is calculated from the numbers in the tiles.
 */
@Service
public class TerrainService {

    static final String KIND = "TERRAIN";
    private static final int MAX_PIXELS = 640;
    private static final int MAX_ZOOM = 15;
    private static final Logger log = LoggerFactory.getLogger(TerrainService.class);
    private static final double[] SLOPE_CLASSES = {0, 2, 5, 10, 15, 25, 45, Double.MAX_VALUE};

    private final LandShapes lands;
    private final AccessService access;
    private final ExternalHttp http;
    private final ExternalStore store;
    private final String url;

    public TerrainService(LandShapes lands, AccessService access, ExternalHttp http, ExternalStore store, GisProperties settings) {
        this.lands = lands;
        this.access = access;
        this.http = http;
        this.store = store;
        this.url = settings.elevationTileUrl();
    }

    public record SlopeClass(double from, Double to, double share) {
    }

    public record Contour(double elevation, Map<String, Object> geometry) {
    }

    /** Slopes in degrees; {@code share} of the land's cells. */
    public record Terrain(double minimum, double maximum, double average, Position lowest, Position highest, double averageSlope, double maximumSlope,
                          List<SlopeClass> slopeClasses, String facing, double contourInterval, List<Contour> contours, double cellSize, int cells,
                          List<String> sources, List<String> notes) {
    }

    public record Position(double latitude, double longitude) {
    }

    public record ProfilePoint(double distance, double elevation, double latitude, double longitude, boolean inside) {
    }

    public record Profile(double length, double minimum, double maximum, double climb, double descent, List<ProfilePoint> points, double cellSize) {
    }

    public ExternalStore.Stored stored(long landId) {
        return store.read(access.require(landId, Access.VIEW), KIND);
    }

    public ExternalStore.Stored load(long landId) {
        AccessService.Land land = access.require(landId, Access.EDIT);
        store.write(land, KIND, calculate(lands.boundary(landId)));
        return store.read(land, KIND);
    }

    // ---- Calculation -------------------------------------------------------------------------------

    /** Heights on the pixel grid of the tiles. */
    private record Grid(Raster raster, double[] height, double cell) {
        double at(int x, int y) {
            return height[Math.clamp(y, 0, raster.height - 1) * raster.width + Math.clamp(x, 0, raster.width - 1)];
        }

        /** Between the middles of four pixels (bilinear). */
        double between(Coordinate world) {
            double scale = 256 * Math.pow(2, raster.zoom);
            double x = world.x * scale - raster.x0 - 0.5;
            double y = world.y * scale - raster.y0 - 0.5;
            int ix = (int) Math.floor(x);
            int iy = (int) Math.floor(y);
            double fx = x - ix;
            double fy = y - iy;
            return (at(ix, iy) * (1 - fx) + at(ix + 1, iy) * fx) * (1 - fy) + (at(ix, iy + 1) * (1 - fx) + at(ix + 1, iy + 1) * fx) * fy;
        }

        Position position(double x, double y) {
            double scale = 256 * Math.pow(2, raster.zoom);
            return new Position(round6(Raster.latitude((raster.y0 + y) / scale)), round6((raster.x0 + x) / scale * 360 - 180));
        }
    }

    private Grid grid(Envelope degrees) {
        if (url.isBlank()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "TERRAIN_DISABLED", "Elevation data is switched off on this server (ELEVATION_TILE_URL).");
        }
        Envelope world = new Envelope(Raster.world(degrees.getMinX(), degrees.getMaxY()), Raster.world(degrees.getMaxX(), degrees.getMinY()));
        try {
            Raster raster = Raster.load(http, url, world, Raster.zoomFor(world, MAX_PIXELS, MAX_ZOOM));
            double[] height = new double[raster.width * raster.height];
            for (int i = 0; i < height.length; i++) {
                int p = raster.argb(i % raster.width, i / raster.width);
                height[i] = (p >> 16 & 0xff) * 256 + (p >> 8 & 0xff) + (p & 0xff) / 256.0 - 32768;
            }
            double latitude = (degrees.getMinY() + degrees.getMaxY()) / 2;
            return new Grid(raster, height, Raster.EQUATOR * Math.cos(Math.toRadians(latitude)) / (256 * Math.pow(2, raster.zoom)));
        } catch (IOException e) {
            log.warn("Elevation tiles could not be read: {}", e.toString());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "TERRAIN_UNAVAILABLE", "The elevation data server cannot be reached at the moment. "
                    + "Please try again in a few minutes.");
        }
    }

    private Terrain calculate(Geometry boundary) {
        Envelope box = boundary.getEnvelopeInternal();
        double height = box.getHeight() * 110_540;
        double width = box.getWidth() * 111_320 * Math.cos(Math.toRadians(box.centre().y));
        if (Math.max(width, height) > 100_000) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "AREA_TOO_LARGE", "This land is too large for a terrain calculation (at most 100 km across).");
        }
        Grid grid = grid(LandShapes.expand(box, Math.max(60, Math.max(width, height) * 0.12)));
        Raster r = grid.raster();
        boolean[] in = r.inside(Raster.world(boundary));
        // Neighbouring cells of finely cut tiles come from the same measurement: slopes are taken over at least 10 m.
        int step = Math.max(1, (int) Math.round(10 / grid.cell()));
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        double sum = 0;
        double slopeSum = 0;
        double slopeMax = 0;
        double east = 0;
        double north = 0;
        int cells = 0;
        int lowest = 0;
        int highest = 0;
        int[] classes = new int[SLOPE_CLASSES.length - 1];
        for (int i = 0; i < in.length; i++) {
            if (!in[i]) {
                continue;
            }
            int x = i % r.width;
            int y = i / r.width;
            double h = grid.at(x, y);
            cells++;
            sum += h;
            if (h < min) {
                min = h;
                lowest = i;
            }
            if (h > max) {
                max = h;
                highest = i;
            }
            // Horn's method: the weighted change of height across the 3 × 3 neighbours.
            double dx = (grid.at(x + step, y - step) + 2 * grid.at(x + step, y) + grid.at(x + step, y + step)
                    - grid.at(x - step, y - step) - 2 * grid.at(x - step, y) - grid.at(x - step, y + step)) / (8 * step * grid.cell());
            double dy = (grid.at(x - step, y + step) + 2 * grid.at(x, y + step) + grid.at(x + step, y + step)
                    - grid.at(x - step, y - step) - 2 * grid.at(x, y - step) - grid.at(x + step, y - step)) / (8 * step * grid.cell());
            double slope = Math.toDegrees(Math.atan(Math.hypot(dx, dy)));
            slopeSum += slope;
            slopeMax = Math.max(slopeMax, slope);
            east -= dx; // downhill direction
            north += dy;
            for (int k = 0; k < classes.length; k++) {
                if (slope < SLOPE_CLASSES[k + 1]) {
                    classes[k]++;
                    break;
                }
            }
        }
        // Height at the boundary's corners counts too: for small lands few cells lie inside.
        Coordinate low = null;
        Coordinate high = null;
        for (Coordinate c : boundary.getCoordinates()) {
            double h = grid.between(Raster.world(c.x, c.y));
            if (h < min) {
                min = h;
                low = c;
            }
            if (h > max) {
                max = h;
                high = c;
            }
        }
        List<String> notes = new ArrayList<>();
        notes.add("Modelled heights, not a field survey. In most countries they come from satellite radar with about 30 m resolution and several metres of "
                + "vertical error; treetops and roofs can be included.");
        if (cells < 25) {
            notes.add("The land covers only " + cells + " cell(s) of the elevation data, so slope and range are a rough indication.");
        }
        double range = max - min;
        List<SlopeClass> slopeClasses = new ArrayList<>();
        for (int k = 0; k < classes.length; k++) {
            slopeClasses.add(new SlopeClass(SLOPE_CLASSES[k], SLOPE_CLASSES[k + 1] == Double.MAX_VALUE ? null : SLOPE_CLASSES[k + 1], classes[k] / (double) cells));
        }
        double interval = interval(grid);
        double averageSlope = slopeSum / cells;
        return new Terrain(round(min), round(max), round(sum / cells), low != null ? new Position(low.y, low.x) : grid.position(lowest % r.width + 0.5, lowest / r.width + 0.5),
                high != null ? new Position(high.y, high.x) : grid.position(highest % r.width + 0.5, highest / r.width + 0.5), round(averageSlope), round(slopeMax),
                slopeClasses, averageSlope < 1 || range < 1 ? null : RelationService.direction(new Coordinate(0, 0), new Coordinate(east, north)), interval,
                contours(grid, interval), round(grid.cell()), cells, List.copyOf(r.sources), notes);
    }

    private static double interval(Grid grid) {
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        for (double h : grid.height()) {
            min = Math.min(min, h);
            max = Math.max(max, h);
        }
        for (double step : new double[] {1, 2, 5, 10, 20, 50, 100, 200}) {
            if ((max - min) / step <= 16) {
                return step;
            }
        }
        return 500;
    }

    // ---- Contours (marching squares) ---------------------------------------------------------------

    private static List<Contour> contours(Grid grid, double interval) {
        int stride = Math.max(1, Math.max(grid.raster().width, grid.raster().height) / 160);
        int w = (grid.raster().width - 1) / stride + 1;
        int h = (grid.raster().height - 1) / stride + 1;
        double[][] z = new double[h][w];
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                z[y][x] = grid.at(x * stride, y * stride);
                min = Math.min(min, z[y][x]);
                max = Math.max(max, z[y][x]);
            }
        }
        List<Contour> out = new ArrayList<>();
        for (double level = Math.ceil(min / interval) * interval; level <= max; level += interval) {
            double at = level + 1e-7; // a height that equals the level exactly has no side
            List<List<double[]>> lines = join(segments(z, w, h, at));
            List<LineString> parts = new ArrayList<>();
            for (List<double[]> line : lines) {
                if (line.size() < 4) {
                    continue;
                }
                Coordinate[] c = new Coordinate[line.size()];
                for (int i = 0; i < c.length; i++) {
                    Position p = grid.position(line.get(i)[0] * stride + 0.5, line.get(i)[1] * stride + 0.5);
                    c[i] = new Coordinate(p.longitude(), p.latitude());
                }
                parts.add(GeoJson.FACTORY.createLineString(c));
            }
            if (!parts.isEmpty()) {
                out.add(new Contour(level, GeoJson.write(GeoJson.FACTORY.createMultiLineString(parts.toArray(LineString[]::new)))));
            }
        }
        return out;
    }

    /** One or two pieces per cell; ends lie on cell edges and are the same numbers in both neighbouring cells. */
    private static List<double[][]> segments(double[][] z, int w, int h, double level) {
        List<double[][]> out = new ArrayList<>();
        for (int y = 0; y < h - 1; y++) {
            for (int x = 0; x < w - 1; x++) {
                double a = z[y][x];
                double b = z[y][x + 1];
                double c = z[y + 1][x + 1];
                double d = z[y + 1][x];
                int kind = (a > level ? 1 : 0) | (b > level ? 2 : 0) | (c > level ? 4 : 0) | (d > level ? 8 : 0);
                if (kind == 0 || kind == 15) {
                    continue;
                }
                double[] top = {x + part(a, b, level), y};
                double[] right = {x + 1, y + part(b, c, level)};
                double[] bottom = {x + part(d, c, level), y + 1};
                double[] left = {x, y + part(a, d, level)};
                switch (kind) {
                    case 1, 14 -> out.add(new double[][] {left, top});
                    case 2, 13 -> out.add(new double[][] {top, right});
                    case 3, 12 -> out.add(new double[][] {left, right});
                    case 4, 11 -> out.add(new double[][] {right, bottom});
                    case 6, 9 -> out.add(new double[][] {top, bottom});
                    case 7, 8 -> out.add(new double[][] {left, bottom});
                    default -> { // two opposite corners are high: the middle decides which belong together
                        boolean joined = (a + b + c + d) / 4 > level == (kind == 5);
                        out.add(new double[][] {left, joined ? bottom : top});
                        out.add(new double[][] {right, joined ? top : bottom});
                    }
                }
            }
        }
        return out;
    }

    private static double part(double from, double to, double level) {
        return (level - from) / (to - from);
    }

    private static List<List<double[]>> join(List<double[][]> segments) {
        Map<String, List<double[][]>> ends = new HashMap<>();
        for (double[][] s : segments) {
            ends.computeIfAbsent(key(s[0]), k -> new ArrayList<>(2)).add(s);
            ends.computeIfAbsent(key(s[1]), k -> new ArrayList<>(2)).add(s);
        }
        List<List<double[]>> lines = new ArrayList<>();
        java.util.Set<double[][]> used = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (double[][] start : segments) {
            if (!used.add(start)) {
                continue;
            }
            Deque<double[]> line = new ArrayDeque<>(List.of(start[0], start[1]));
            for (boolean forward : new boolean[] {true, false}) {
                while (true) {
                    double[] end = forward ? line.getLast() : line.getFirst();
                    double[][] next = ends.get(key(end)).stream().filter(s -> !used.contains(s)).findFirst().orElse(null);
                    if (next == null) {
                        break;
                    }
                    used.add(next);
                    double[] other = key(next[0]).equals(key(end)) ? next[1] : next[0];
                    if (forward) {
                        line.addLast(other);
                    } else {
                        line.addFirst(other);
                    }
                }
            }
            lines.add(new ArrayList<>(line));
        }
        return lines;
    }

    private static String key(double[] p) {
        return Math.round(p[0] * 1e6) + "/" + Math.round(p[1] * 1e6);
    }

    // ---- Profile -----------------------------------------------------------------------------------

    /** Heights along a line; without a line, along the longest straight connection of the land's corners. */
    public Profile profile(long landId, JsonNode lineNode) {
        Geometry boundary = lands.boundary(landId);
        Geometry line;
        if (lineNode == null || lineNode.isNull()) {
            Coordinate[] hull = boundary.convexHull().getCoordinates();
            Coordinate[] longest = {hull[0], hull[1]};
            double best = 0;
            int skip = Math.max(1, hull.length / 200);
            for (int i = 0; i < hull.length; i += skip) {
                for (int j = i + 1; j < hull.length; j += skip) {
                    double d = RelationService.metres(hull[i].y, hull[i].x, hull[j].y, hull[j].x);
                    if (d > best) {
                        best = d;
                        longest = new Coordinate[] {hull[i], hull[j]};
                    }
                }
            }
            line = GeoJson.FACTORY.createLineString(longest);
        } else {
            line = GeoJson.read(lineNode);
        }
        if (!(line instanceof LineString) || line.getNumPoints() < 2 || line.getNumPoints() > 500) {
            throw ApiException.badRequest("INVALID_LINE", "Draw the profile line with at least two points.");
        }
        if (!line.getEnvelopeInternal().intersects(LandShapes.expand(boundary.getEnvelopeInternal(), 5000))) {
            throw ApiException.badRequest("INVALID_LINE", "The profile line is too far away from the land.");
        }
        Coordinate[] c = line.getCoordinates();
        double[] along = new double[c.length];
        for (int i = 1; i < c.length; i++) {
            along[i] = along[i - 1] + RelationService.metres(c[i - 1].y, c[i - 1].x, c[i].y, c[i].x);
        }
        double length = along[c.length - 1];
        if (length < 1 || length > 50_000) {
            throw ApiException.badRequest("INVALID_LINE", "The profile line must be between 1 m and 50 km long.");
        }
        Grid grid = grid(LandShapes.expand(line.getEnvelopeInternal(), 60));
        int n = (int) Math.clamp(length / Math.max(1, grid.cell() / 2), 20, 240);
        var inside = new org.locationtech.jts.algorithm.locate.IndexedPointInAreaLocator(boundary);
        List<ProfilePoint> points = new ArrayList<>();
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        double climb = 0;
        double descent = 0;
        int part = 0;
        for (int i = 0; i <= n; i++) {
            double d = length * i / n;
            while (part < c.length - 2 && along[part + 1] < d) {
                part++;
            }
            double t = along[part + 1] == along[part] ? 0 : Math.clamp((d - along[part]) / (along[part + 1] - along[part]), 0, 1);
            double lon = c[part].x + t * (c[part + 1].x - c[part].x);
            double lat = c[part].y + t * (c[part + 1].y - c[part].y);
            double h = grid.between(Raster.world(lon, lat));
            if (!points.isEmpty()) {
                double change = h - points.getLast().elevation();
                climb += Math.max(0, change);
                descent += Math.max(0, -change);
            }
            min = Math.min(min, h);
            max = Math.max(max, h);
            points.add(new ProfilePoint(round(d), round(h), round6(lat), round6(lon),
                    inside.locate(new Coordinate(lon, lat)) != org.locationtech.jts.geom.Location.EXTERIOR));
        }
        return new Profile(round(length), round(min), round(max), round(climb), round(descent), points, round(grid.cell()));
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    private static double round6(double v) {
        return Math.round(v * 1e6) / 1e6;
    }
}
