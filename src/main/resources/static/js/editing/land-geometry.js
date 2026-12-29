/**
 * Land boundaries in the browser while they are edited.
 *
 * The model is a list of polygon sections; each section is a list of rings (outer boundary first, then
 * holes); each ring is a list of points { lat, lng, alt } without the repeated closing point.
 *
 * Measurements here are geodesic (WGS 84, see geodesy.js), never in raw degrees, and appear instantly while a
 * point moves. The server checks and measures every boundary again (validate-geometry) and its values are the
 * ones that are saved; the page shows which of the two it displays.
 */
import { area as ringArea, inverse } from '../map/geodesy.js';

export const SQ_M_PER_ACRE = 4046.8564224;
export const PERCHES_PER_ACRE = 160;

/** GeoJSON Polygon / MultiPolygon → model. */
export function fromGeoJson(geometry) {
    const polygons = geometry.type === 'Polygon' ? [geometry.coordinates] : geometry.coordinates;
    return polygons.map((rings) => rings.map((ring) => {
        const points = ring.map(([lng, lat, alt]) => ({ lat, lng, alt: Number.isFinite(alt) ? alt : null }));
        const first = points[0];
        const last = points[points.length - 1];
        if (points.length > 1 && first.lat === last.lat && first.lng === last.lng) {
            points.pop();
        }
        return points;
    }));
}

/** Model → GeoJSON (closed rings; the server orders the rings as RFC 7946 asks). */
export function toGeoJson(model) {
    const polygons = model.map((rings) => rings.map((ring) => {
        const line = ring.map((p) => (p.alt === null || p.alt === undefined ? [p.lng, p.lat] : [p.lng, p.lat, p.alt]));
        line.push([...line[0]]);
        return line;
    }));
    return polygons.length === 1 ? { type: 'Polygon', coordinates: polygons[0] } : { type: 'MultiPolygon', coordinates: polygons };
}

export const clone = (model) => model.map((rings) => rings.map((ring) => ring.map((p) => ({ ...p }))));

export function sameModel(a, b) {
    return JSON.stringify(a) === JSON.stringify(b);
}

export function pointCount(model) {
    return model.reduce((n, rings) => n + rings.reduce((m, r) => m + r.length, 0), 0);
}

export function ringName(model, p, r) {
    const section = model.length > 1 ? `Section ${p + 1}, ` : '';
    return r === 0 ? `${section}outer boundary` : `${section}inner boundary ${r}`;
}

function perimeter(ring) {
    let total = 0;
    for (let i = 0; i < ring.length; i += 1) {
        const a = ring[i];
        const b = ring[(i + 1) % ring.length];
        total += inverse(a.lat, a.lng, b.lat, b.lng).distance;
    }
    return total;
}

/** Distance (m) and bearing from each point to the next one of its ring. */
export function segments(ring) {
    return ring.map((a, i) => {
        const b = ring[(i + 1) % ring.length];
        return inverse(a.lat, a.lng, b.lat, b.lng);
    });
}

/**
 * Area (outer boundaries minus holes), perimeters, centre and extents. The centre is the centre of gravity of
 * the area on a flat map around the land (an approximation that the server's value replaces).
 */
export function measure(model) {
    let outer = 0;
    let holes = 0;
    let outerPerimeter = 0;
    let holePerimeter = 0;
    let north = -90;
    let south = 90;
    let east = -180;
    let west = 180;
    const origin = model[0][0][0];
    const k = Math.cos((origin.lat * Math.PI) / 180);
    let cx = 0;
    let cy = 0;
    let weight = 0;
    model.forEach((rings) => rings.forEach((ring, r) => {
        const a = ringArea(ring);
        const length = perimeter(ring);
        if (r === 0) {
            outer += a;
            outerPerimeter += length;
        } else {
            holes += a;
            holePerimeter += length;
        }
        // Planar centroid of the ring, weighted by its (signed) area; holes count negative.
        let twice = 0;
        let sx = 0;
        let sy = 0;
        for (let i = 0; i < ring.length; i += 1) {
            const p = ring[i];
            const q = ring[(i + 1) % ring.length];
            const x1 = (p.lng - origin.lng) * k;
            const y1 = p.lat - origin.lat;
            const x2 = (q.lng - origin.lng) * k;
            const y2 = q.lat - origin.lat;
            const c = x1 * y2 - x2 * y1;
            twice += c;
            sx += (x1 + x2) * c;
            sy += (y1 + y2) * c;
            north = Math.max(north, p.lat);
            south = Math.min(south, p.lat);
            east = Math.max(east, p.lng);
            west = Math.min(west, p.lng);
        }
        if (twice !== 0) {
            const sign = (r === 0 ? 1 : -1) * Math.sign(twice);
            const w = Math.abs(twice / 2) * sign;
            cx += (sx / (3 * twice)) * w;
            cy += (sy / (3 * twice)) * w;
            weight += w;
        }
    }));
    const net = outer - holes;
    const centre = weight !== 0
        ? { lat: origin.lat + cy / weight, lng: origin.lng + cx / weight / k }
        : { lat: (north + south) / 2, lng: (east + west) / 2 };
    return {
        netArea: net, outerArea: outer, holeArea: holes, outerPerimeter, holePerimeter,
        centroidLatitude: centre.lat, centroidLongitude: centre.lng,
        bounds: { north, south, east, west },
        points: pointCount(model), sections: model.length, holes: model.reduce((n, rings) => n + rings.length - 1, 0),
    };
}

export const units = (m2) => ({ squareMetres: m2, hectares: m2 / 10_000, acres: m2 / SQ_M_PER_ACRE, perches: (m2 / SQ_M_PER_ACRE) * PERCHES_PER_ACRE });

// ---- Checks while editing ------------------------------------------------------------------------

/** Segment crossing test on a flat map (enough to tell whether two boundary lines cross). */
function crosses(a, b, c, d) {
    const o = (p, q, r) => (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x);
    const d1 = o(c, d, a);
    const d2 = o(c, d, b);
    const d3 = o(a, b, c);
    const d4 = o(a, b, d);
    if (((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))) {
        return true;
    }
    const on = (p, q, r) => Math.min(p.x, q.x) <= r.x && r.x <= Math.max(p.x, q.x)
        && Math.min(p.y, q.y) <= r.y && r.y <= Math.max(p.y, q.y);
    return (d1 === 0 && on(c, d, a)) || (d2 === 0 && on(c, d, b)) || (d3 === 0 && on(a, b, c)) || (d4 === 0 && on(a, b, d));
}

function inside(point, ring) {
    let hit = false;
    for (let i = 0, j = ring.length - 1; i < ring.length; j = i, i += 1) {
        const a = ring[i];
        const b = ring[j];
        if ((a.y > point.y) !== (b.y > point.y) && point.x < ((b.x - a.x) * (point.y - a.y)) / (b.y - a.y) + a.x) {
            hit = !hit;
        }
    }
    return hit;
}

/** Above this many points per ring, crossings are left to the server (the check grows with the square). */
const MAX_CROSSING_CHECK = 2000;

/**
 * Problems of the boundary: { severity, message, polygon, ring, point } (indexes from 0). Errors make the
 * boundary unsaveable; the server checks everything again.
 */
export function check(model) {
    const problems = [];
    const error = (message, polygon, ring = null, point = null) => problems.push({ severity: 'error', message, polygon, ring, point });
    if (!model.length) {
        error('The land has no boundary.', null);
        return problems;
    }
    const origin = model[0][0][0];
    const k = Math.cos((origin.lat * Math.PI) / 180);
    const flat = (p) => ({ x: (p.lng - origin.lng) * k, y: p.lat - origin.lat });
    model.forEach((rings, p) => {
        const planes = rings.map((ring) => ring.map(flat));
        rings.forEach((ring, r) => {
            const where = ringName(model, p, r);
            if (ring.length < 3) {
                error(`${where}: a boundary needs at least 3 points (it has ${ring.length}).`, p, r);
                return;
            }
            ring.forEach((pt, i) => {
                if (!(Number.isFinite(pt.lat) && Number.isFinite(pt.lng)) || pt.lat < -90 || pt.lat > 90 || pt.lng < -180 || pt.lng > 180) {
                    error(`${where}, point ${i + 1}: the coordinates are outside the valid range.`, p, r, i);
                }
                const next = ring[(i + 1) % ring.length];
                if (next.lat === pt.lat && next.lng === pt.lng) {
                    error(`${where}: points ${i + 1} and ${((i + 1) % ring.length) + 1} are at the same place. Delete one of them.`, p, r, i);
                }
            });
            if (ringArea(ring) < 0.01) {
                error(`${where} encloses no area.`, p, r);
            }
            const plane = planes[r];
            const n = plane.length;
            if (n <= MAX_CROSSING_CHECK) {
                outer: for (let i = 0; i < n; i += 1) {
                    for (let j = i + 2; j < n; j += 1) {
                        if (i === 0 && j === n - 1) {
                            continue; // neighbours through the closing side
                        }
                        if (crosses(plane[i], plane[(i + 1) % n], plane[j], plane[(j + 1) % n])) {
                            error(`${where} crosses itself between points ${i + 1}–${i + 2} and ${j + 1}–${((j + 1) % n) + 1}.`, p, r, j);
                            break outer;
                        }
                    }
                }
            }
            if (r > 0 && planes[0].length >= 3) {
                if (!inside(plane[0], planes[0])) {
                    error(`${where} lies outside the outer boundary.`, p, r, 0);
                } else if (n * planes[0].length <= MAX_CROSSING_CHECK * MAX_CROSSING_CHECK) {
                    const shell = planes[0];
                    for (let i = 0; i < n; i += 1) {
                        const hit = shell.findIndex((s, j) => crosses(plane[i], plane[(i + 1) % n], s, shell[(j + 1) % shell.length]));
                        if (hit >= 0) {
                            error(`${where} crosses the outer boundary near its point ${i + 1}.`, p, r, i);
                            break;
                        }
                    }
                }
            }
        });
    });
    return problems;
}
