/**
 * Turns the bytes of a saved KML file into GeoJSON features with toGeoJSON.
 *
 * - The text is decoded with the encoding the file declares (BOM or XML
 *   declaration), like the server does.
 * - toGeoJSON's generator is run in small time slices, so a file with tens of
 *   thousands of placemarks does not freeze the page. (A Web Worker cannot be
 *   used: toGeoJSON needs the browser's XML parser, which workers do not have.)
 * - Coordinates are never changed. Positions that cannot be drawn (not numbers,
 *   or outside -180..180 / -90..90) are left out with exactly the server's
 *   rules (KmlCoordinates.java), so feature number N here is placemark N in
 *   the database, and the counts on the page match the counts saved there.
 */

const SLICE_MS = 12;

/** Properties toGeoJSON derives from styles and KML elements; everything else is ExtendedData. */
const STYLE_OR_KML_PROPERTIES = new Set(['name', 'address', 'description', 'styleUrl', 'styleHash',
    'styleMapHash', 'stroke', 'stroke-opacity', 'stroke-width', 'fill', 'fill-opacity', 'visibility',
    'timespan', 'timestamp', 'icon', 'icon-color', 'icon-opacity', 'icon-scale', 'icon-heading', 'icon-offset',
    'icon-offset-units', 'label-color', 'label-opacity', 'label-scale', 'coordinateProperties', '@geometry-type',
    'phoneNumber', 'snippet', 'open', 'styleMap']);

export class KmlReadError extends Error {
    constructor(message) {
        super(message);
        this.name = 'KmlReadError';
        this.code = 'KML_READ_ERROR';
    }
}

/** Decodes the file's bytes to text, following its byte-order mark or XML declaration. */
export function decodeKml(buffer) {
    const bytes = new Uint8Array(buffer);
    let label = 'utf-8';
    if (bytes[0] === 0xEF && bytes[1] === 0xBB && bytes[2] === 0xBF) {
        label = 'utf-8';
    } else if (bytes[0] === 0xFF && bytes[1] === 0xFE) {
        label = 'utf-16le';
    } else if (bytes[0] === 0xFE && bytes[1] === 0xFF) {
        label = 'utf-16be';
    } else {
        const head = new TextDecoder('latin1').decode(bytes.subarray(0, 512));
        const declared = /^\s*<\?xml[^>]*\bencoding\s*=\s*["']([A-Za-z0-9._-]+)["']/.exec(head);
        if (declared) {
            label = declared[1].toLowerCase();
        }
    }
    try {
        return new TextDecoder(label).decode(bytes);
    } catch (error) {
        console.warn(`The encoding "${label}" is not supported by this browser; UTF-8 is used.`, error);
        return new TextDecoder('utf-8').decode(bytes);
    }
}

/**
 * Reads a KML file. Returns { documentName, features, skipped } where each
 * feature is a GeoJSON Feature with extra fields:
 *   index (placemark number), kind (POINT, LINE, POLYGON, MIXED or NONE),
 *   name, folders (the names of the folders it is in), attributes (ExtendedData).
 *
 * @param {ArrayBuffer} buffer   the file's bytes
 * @param {AbortSignal} [signal] stops the work (for example when the file is deleted meanwhile)
 */
export async function parseKml(buffer, { signal } = {}) {
    const toGeoJSON = window.toGeoJSON;
    if (!toGeoJSON || typeof toGeoJSON.kmlGen !== 'function') {
        throw new KmlReadError('The KML converter (toGeoJSON) did not load. Reload the page.');
    }
    const text = decodeKml(buffer);
    const xml = new DOMParser().parseFromString(text, 'application/xml');
    const parserError = xml.getElementsByTagName('parsererror')[0];
    if (parserError) {
        throw new KmlReadError(`The file is not valid XML: ${parserError.textContent.trim().slice(0, 200)}`);
    }

    // kmlGen() yields the placemarks in document order, the same order as this list.
    const placemarks = xml.getElementsByTagName('Placemark');
    const features = [];
    const skipped = { groundOverlays: 0, networkLinks: 0 };
    const generator = toGeoJSON.kmlGen(xml);
    let deadline = performance.now() + SLICE_MS;
    for (const raw of generator) {
        const geometryType = raw?.properties?.['@geometry-type'];
        if (geometryType === 'groundoverlay') {
            skipped.groundOverlays += 1;
        } else if (geometryType === 'networklink') {
            skipped.networkLinks += 1; // never followed: the page does not load other addresses
        } else {
            const index = features.length;
            features.push(describe(raw, index, placemarks[index]));
        }
        if (performance.now() > deadline) {
            await nextSlice();
            signal?.throwIfAborted();
            deadline = performance.now() + SLICE_MS;
        }
    }
    return { documentName: documentName(xml), features, skipped };
}

function nextSlice() {
    return new Promise((resolve) => setTimeout(resolve, 0));
}

function documentName(xml) {
    const documentElement = xml.getElementsByTagName('Document')[0];
    const nameElement = documentElement ? childElement(documentElement, 'name') : null;
    return nameElement?.textContent.trim() || null;
}

function childElement(parent, localName) {
    for (const child of parent.children) {
        if (child.localName === localName) {
            return child;
        }
    }
    return null;
}

/** Folder (and Document) names around a placemark, outermost first. */
function folderPath(placemark) {
    const names = [];
    for (let node = placemark?.parentElement; node; node = node.parentElement) {
        if (node.localName === 'Folder' || node.localName === 'Document') {
            const name = childElement(node, 'name')?.textContent.trim();
            if (name) {
                names.unshift(name);
            }
        }
    }
    return names;
}

function describe(raw, index, placemark) {
    const properties = raw.properties ?? {};
    const geometry = cleanGeometry(raw.geometry);
    const attributes = {};
    for (const [key, value] of Object.entries(properties)) {
        if (!STYLE_OR_KML_PROPERTIES.has(key) && value !== null && value !== undefined && typeof value !== 'object') {
            attributes[key] = String(value);
        }
    }
    return {
        type: 'Feature',
        geometry,
        properties,
        index,
        kind: kindOf(geometry),
        name: typeof properties.name === 'string' && properties.name.trim() !== '' ? properties.name.trim() : null,
        folders: folderPath(placemark),
        attributes,
    };
}

// ---- The server's coordinate rules (KmlCoordinates.java) ---------------------------------------

function usable(position) {
    return Array.isArray(position) && position.length >= 2
        && Number.isFinite(position[0]) && Number.isFinite(position[1])
        && position[0] >= -180 && position[0] <= 180 && position[1] >= -90 && position[1] <= 90;
}

function cleanLine(positions) {
    const kept = (positions ?? []).filter(usable);
    return kept.length >= 2 ? kept : null;
}

function cleanRing(positions) {
    const kept = (positions ?? []).filter(usable);
    if (kept.length > 0) {
        const first = kept[0];
        const last = kept[kept.length - 1];
        if (first[0] !== last[0] || first[1] !== last[1]) {
            kept.push(first); // close the ring again, as KML requires
        }
    }
    return kept.length >= 4 ? kept : null;
}

function cleanPolygon(rings) {
    const outer = cleanRing(rings?.[0]);
    if (!outer) {
        return null;
    }
    return [outer, ...(rings.slice(1).map(cleanRing).filter(Boolean))]; // holes are kept
}

/** The geometry without unusable positions; null when nothing can be drawn. */
export function cleanGeometry(geometry) {
    if (!geometry) {
        return null;
    }
    switch (geometry.type) {
        case 'Point':
            return usable(geometry.coordinates) ? geometry : null;
        case 'MultiPoint': {
            const points = (geometry.coordinates ?? []).filter(usable);
            return points.length > 0 ? { type: 'MultiPoint', coordinates: points } : null;
        }
        case 'LineString': {
            // (toGeoJSON already turns a gx:Track with a single position into a Point.)
            const line = cleanLine(geometry.coordinates);
            return line ? { type: 'LineString', coordinates: line } : null;
        }
        case 'MultiLineString': {
            const lines = (geometry.coordinates ?? []).map(cleanLine).filter(Boolean);
            return lines.length > 0 ? { type: 'MultiLineString', coordinates: lines } : null;
        }
        case 'Polygon': {
            const polygon = cleanPolygon(geometry.coordinates);
            return polygon ? { type: 'Polygon', coordinates: polygon } : null;
        }
        case 'MultiPolygon': {
            const polygons = (geometry.coordinates ?? []).map(cleanPolygon).filter(Boolean);
            return polygons.length > 0 ? { type: 'MultiPolygon', coordinates: polygons } : null;
        }
        case 'GeometryCollection': {
            const parts = (geometry.geometries ?? []).map(cleanGeometry).filter(Boolean);
            if (parts.length === 0) {
                return null;
            }
            return parts.length === 1 ? parts[0] : { type: 'GeometryCollection', geometries: parts };
        }
        default:
            return null;
    }
}

function kindsIn(geometry, kinds) {
    switch (geometry.type) {
        case 'Point':
        case 'MultiPoint':
            kinds.add('POINT');
            break;
        case 'LineString':
        case 'MultiLineString':
            kinds.add('LINE');
            break;
        case 'Polygon':
        case 'MultiPolygon':
            kinds.add('POLYGON');
            break;
        case 'GeometryCollection':
            geometry.geometries.forEach((part) => kindsIn(part, kinds));
            break;
        default:
            break;
    }
    return kinds;
}

function kindOf(geometry) {
    if (!geometry) {
        return 'NONE';
    }
    const kinds = kindsIn(geometry, new Set());
    return kinds.size === 1 ? [...kinds][0] : 'MIXED';
}

/** The first position of a geometry (for the coordinates and altitude shown in the details). */
export function firstPosition(geometry) {
    if (!geometry) {
        return null;
    }
    switch (geometry.type) {
        case 'Point':
            return geometry.coordinates;
        case 'MultiPoint':
        case 'LineString':
            return geometry.coordinates[0];
        case 'MultiLineString':
        case 'Polygon':
            return geometry.coordinates[0][0];
        case 'MultiPolygon':
            return geometry.coordinates[0][0][0];
        case 'GeometryCollection':
            return firstPosition(geometry.geometries[0]);
        default:
            return null;
    }
}

/** The description as { html } or { text }, or null. toGeoJSON returns CDATA descriptions as HTML. */
export function descriptionOf(feature) {
    const value = feature.properties?.description;
    if (value && typeof value === 'object' && typeof value.value === 'string') {
        return value.value.trim() === '' ? null : { html: value.value };
    }
    if (typeof value === 'string' && value.trim() !== '') {
        return /<[a-z][\s\S]*>/i.test(value) ? { html: value } : { text: value };
    }
    return null;
}
