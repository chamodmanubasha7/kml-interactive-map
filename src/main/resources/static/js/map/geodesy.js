/**
 * Measurements on the WGS 84 ellipsoid in the browser, for the map's measuring tools. The server measures
 * the land itself with GeographicLib; these formulas agree with it to within millimetres for land-sized shapes.
 *
 * - distance and bearing: Vincenty's inverse formula (1975);
 * - area: the polygon on an equal-area sphere with the same surface (authalic latitudes), which is very
 *   accurate for the short sides of land boundaries.
 */

const A = 6378137;
const F = 1 / 298.257223563;
const B = A * (1 - F);
const E2 = F * (2 - F);
const E = Math.sqrt(E2);
const RAD = Math.PI / 180;

/** Distance in metres and initial bearing in degrees (clockwise from north) from point 1 to point 2. */
export function inverse(lat1, lon1, lat2, lon2) {
    if (lat1 === lat2 && lon1 === lon2) {
        return { distance: 0, bearing: null };
    }
    const L = (lon2 - lon1) * RAD;
    const U1 = Math.atan((1 - F) * Math.tan(lat1 * RAD));
    const U2 = Math.atan((1 - F) * Math.tan(lat2 * RAD));
    const sinU1 = Math.sin(U1);
    const cosU1 = Math.cos(U1);
    const sinU2 = Math.sin(U2);
    const cosU2 = Math.cos(U2);
    let lambda = L;
    let sinSigma;
    let cosSigma;
    let sigma;
    let cos2Alpha;
    let cos2SigmaM;
    for (let i = 0; i < 200; i += 1) {
        const sinLambda = Math.sin(lambda);
        const cosLambda = Math.cos(lambda);
        sinSigma = Math.hypot(cosU2 * sinLambda, cosU1 * sinU2 - sinU1 * cosU2 * cosLambda);
        if (sinSigma === 0) {
            return { distance: 0, bearing: null };
        }
        cosSigma = sinU1 * sinU2 + cosU1 * cosU2 * cosLambda;
        sigma = Math.atan2(sinSigma, cosSigma);
        const sinAlpha = (cosU1 * cosU2 * sinLambda) / sinSigma;
        cos2Alpha = 1 - sinAlpha * sinAlpha;
        cos2SigmaM = cos2Alpha === 0 ? 0 : cosSigma - (2 * sinU1 * sinU2) / cos2Alpha;
        const C = (F / 16) * cos2Alpha * (4 + F * (4 - 3 * cos2Alpha));
        const previous = lambda;
        lambda = L + (1 - C) * F * sinAlpha
            * (sigma + C * sinSigma * (cos2SigmaM + C * cosSigma * (2 * cos2SigmaM * cos2SigmaM - 1)));
        if (Math.abs(lambda - previous) < 1e-12) {
            break;
        }
    }
    const u2 = (cos2Alpha * (A * A - B * B)) / (B * B);
    const k = (u2 / 16384) * (4096 + u2 * (-768 + u2 * (320 - 175 * u2)));
    const kb = (u2 / 1024) * (256 + u2 * (-128 + u2 * (74 - 47 * u2)));
    const deltaSigma = kb * sinSigma * (cos2SigmaM + (kb / 4) * (cosSigma * (2 * cos2SigmaM * cos2SigmaM - 1)
        - (kb / 6) * cos2SigmaM * (4 * sinSigma * sinSigma - 3) * (4 * cos2SigmaM * cos2SigmaM - 3)));
    const distance = B * (1 + k) * (sigma - deltaSigma);
    const bearing = Math.atan2(cosU2 * Math.sin(lambda), cosU1 * sinU2 - sinU1 * cosU2 * Math.cos(lambda)) / RAD;
    return { distance, bearing: (bearing + 360) % 360 };
}

export function distance(a, b) {
    return inverse(a.lat, a.lng, b.lat, b.lng).distance;
}

function q(phi) {
    const s = Math.sin(phi);
    return (1 - E2) * (s / (1 - E2 * s * s) - Math.log((1 - E * s) / (1 + E * s)) / (2 * E));
}

const QP = q(Math.PI / 2);
const AUTHALIC_RADIUS_SQUARED = (A * A * QP) / 2;

/** Area in square metres of a closed ring of {lat, lng} points (the last point need not repeat the first). */
export function area(points) {
    if (points.length < 3) {
        return 0;
    }
    const sinBeta = points.map((p) => q(p.lat * RAD) / QP);
    const reference = sinBeta[0];
    let sum = 0;
    for (let i = 0; i < points.length; i += 1) {
        const j = (i + 1) % points.length;
        let dLon = (points[j].lng - points[i].lng) * RAD;
        dLon = Math.atan2(Math.sin(dLon), Math.cos(dLon)); // shortest way round
        sum += dLon * ((sinBeta[i] - reference) + (sinBeta[j] - reference)) / 2;
    }
    return Math.abs(sum) * AUTHALIC_RADIUS_SQUARED;
}

/** "N", "NE", ... for a bearing in degrees. */
export function compass(bearing) {
    return ['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'][Math.round(bearing / 45) % 8];
}
