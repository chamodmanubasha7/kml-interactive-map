package com.kmlmap.platform.field;

import com.kmlmap.exception.ApiException;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.List;

/**
 * Places a plan on the map from control points: places that can be recognised on the plan and on the map.
 *
 * <p>With two points the plan is moved, turned and scaled (similarity); with three or more it may also be stretched
 * and sheared (affine), and the best fit to all points is used (least squares). The remaining error at each point
 * tells how well the plan fits; it can only be known with more points than the method needs.</p>
 *
 * <p>All positions are on the web map (Web Mercator, 0..1 from the north-west corner), which is what the plan is
 * drawn on. Errors are given in metres on the ground.</p>
 */
public final class Georeference {

    private static final double EQUATOR = 40_075_016.685578488;

    private Georeference() {
    }

    /** {@code x} and {@code y}: position on the plan as a share of its width and height, from the top left. */
    public record ControlPoint(double x, double y, double latitude, double longitude) {
    }

    /** Where the plan's top left corner is, and where its top and left edges lead to (world 0..1). */
    public record Placement(double[] origin, double[] xAxis, double[] yAxis, List<double[]> corners, double metresPerPixel,
                            double rotation) {
    }

    public record Fit(String method, Placement placement, Double rmsError, List<Double> errors) {
    }

    public static Fit fit(List<ControlPoint> points, int width, int height) {
        if (points == null || points.size() < 2 || points.size() > 50) {
            throw ApiException.badRequest("CONTROL_POINTS", "Mark between 2 and 50 matching places on the plan and on the map.");
        }
        int n = points.size();
        double latitude = 0;
        double cu = 0;
        double cv = 0;
        double cx = 0;
        double cy = 0;
        double[][] world = new double[n][];
        for (int i = 0; i < n; i++) {
            ControlPoint p = points.get(i);
            if (!(p.x() >= 0 && p.x() <= 1 && p.y() >= 0 && p.y() <= 1) || !(Math.abs(p.latitude()) <= 85) || !(Math.abs(p.longitude()) <= 180)) {
                throw ApiException.badRequest("CONTROL_POINTS", "Point " + (i + 1) + " is not on the plan or not on the map.");
            }
            world[i] = world(p.latitude(), p.longitude());
            latitude += p.latitude() / n;
            cu += world[i][0] / n;
            cv += world[i][1] / n;
            cx += p.x() * width / n;
            cy += p.y() * height / n;
        }
        double metres = EQUATOR * Math.cos(Math.toRadians(latitude)); // per world unit
        double sxx = 0;
        double sxy = 0;
        double syy = 0;
        double sxu = 0;
        double syu = 0;
        double sxv = 0;
        double syv = 0;
        for (int i = 0; i < n; i++) {
            double x = points.get(i).x() * width - cx;
            double y = points.get(i).y() * height - cy;
            double u = (world[i][0] - cu) * metres;
            double v = (world[i][1] - cv) * metres;
            sxx += x * x;
            sxy += x * y;
            syy += y * y;
            sxu += x * u;
            syu += y * u;
            sxv += x * v;
            syv += y * v;
        }
        double spread = sxx + syy;
        double determinant = sxx * syy - sxy * sxy;
        boolean affine = n >= 3;
        // Points in one line cannot tell how the plan is stretched across that line.
        if (spread < 1 || affine && determinant < 1e-4 * spread * spread) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "CONTROL_POINTS", affine
                    ? "The points lie almost in one line. Spread them over the whole plan, for example near its corners."
                    : "The two points are at the same place on the plan. Choose places far apart.");
        }
        double a;
        double b;
        double c;
        double d;
        if (affine) {
            a = (sxu * syy - syu * sxy) / determinant;
            b = (syu * sxx - sxu * sxy) / determinant;
            c = (sxv * syy - syv * sxy) / determinant;
            d = (syv * sxx - sxv * sxy) / determinant;
        } else {
            a = (sxu + syv) / spread;
            c = (sxv - syu) / spread;
            b = -c;
            d = a;
        }
        if (Math.abs(a * d - b * c) < 1e-12) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "CONTROL_POINTS", "These points do not place the plan: "
                    + "two of them are at the same place on the map.");
        }
        List<Double> errors = new ArrayList<>();
        double sum = 0;
        for (int i = 0; i < n; i++) {
            double x = points.get(i).x() * width - cx;
            double y = points.get(i).y() * height - cy;
            double du = a * x + b * y - (world[i][0] - cu) * metres;
            double dv = c * x + d * y - (world[i][1] - cv) * metres;
            errors.add(Math.hypot(du, dv));
            sum += du * du + dv * dv;
        }
        boolean checked = affine ? n > 3 : false;
        double[] origin = {cu - (a * cx + b * cy) / metres, cv - (c * cx + d * cy) / metres};
        double[] xAxis = {a * width / metres, c * width / metres};
        double[] yAxis = {b * height / metres, d * height / metres};
        List<double[]> corners = new ArrayList<>();
        for (double[] at : new double[][] {{0, 0}, {1, 0}, {1, 1}, {0, 1}}) {
            corners.add(geographic(origin[0] + at[0] * xAxis[0] + at[1] * yAxis[0], origin[1] + at[0] * xAxis[1] + at[1] * yAxis[1]));
        }
        return new Fit(affine ? "AFFINE" : "SIMILARITY", new Placement(origin, xAxis, yAxis, corners,
                Math.sqrt(Math.abs(a * d - b * c)), Math.toDegrees(Math.atan2(c, a))), checked ? Math.sqrt(sum / n) : null,
                checked ? errors : List.of());
    }

    static double[] world(double latitude, double longitude) {
        double s = Math.sin(Math.toRadians(latitude));
        return new double[] {(longitude + 180) / 360, 0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)};
    }

    /** {latitude, longitude} */
    static double[] geographic(double u, double v) {
        return new double[] {Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * v)))), u * 360 - 180};
    }
}
