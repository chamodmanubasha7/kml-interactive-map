/** What is known about a placemark that is not a land record: a point, a route or a combined shape. */
import { descriptionOf, firstPosition } from './kml-parse.js';
import { formatLatLng, formatMetres, integer } from '../core/format.js';
import { safeHtmlFragment } from '../core/safe-html.js';
import { copyText, el } from '../core/ui.js';

export const KIND_INFO = Object.freeze({
    POINT: { label: 'Location', icon: 'bi-geo-alt' },
    LINE: { label: 'Route', icon: 'bi-bezier2' },
    POLYGON: { label: 'Polygon', icon: 'bi-pentagon' },
    MIXED: { label: 'Combined shape', icon: 'bi-collection' },
    NONE: { label: 'No location', icon: 'bi-question-circle' },
});

function positionsOf(geometry, out = []) {
    if (!geometry) {
        return out;
    }
    switch (geometry.type) {
        case 'Point':
            out.push(geometry.coordinates);
            break;
        case 'MultiPoint':
        case 'LineString':
            out.push(...geometry.coordinates);
            break;
        case 'MultiLineString':
        case 'Polygon':
            geometry.coordinates.forEach((part) => out.push(...part));
            break;
        case 'MultiPolygon':
            geometry.coordinates.forEach((polygon) => polygon.forEach((ring) => out.push(...ring)));
            break;
        case 'GeometryCollection':
            geometry.geometries.forEach((part) => positionsOf(part, out));
            break;
        default:
            break;
    }
    return out;
}

function lineLength(map, geometry) {
    const lines = geometry.type === 'LineString' ? [geometry.coordinates]
        : geometry.type === 'MultiLineString' ? geometry.coordinates : [];
    let meters = 0;
    for (const line of lines) {
        for (let i = 1; i < line.length; i += 1) {
            meters += map.distance([line[i - 1][1], line[i - 1][0]], [line[i][1], line[i][0]]);
        }
    }
    return meters;
}

function geometryLabel(geometry) {
    if (!geometry) {
        return 'None';
    }
    if (geometry.type === 'GeometryCollection') {
        return `MultiGeometry (${geometry.geometries.map((g) => g.type).join(', ')})`;
    }
    if (geometry.type === 'Polygon' && geometry.coordinates.length > 1) {
        const holes = geometry.coordinates.length - 1;
        return `Polygon with ${holes} ${holes === 1 ? 'hole' : 'holes'}`;
    }
    return geometry.type;
}

/** @param centre the middle of the drawn shape (Leaflet LatLng) or null */
export function describePlacemark(state, feature, centre, map) {
    const box = el('div', 'sel-body');
    const list = el('dl', 'measures');
    const row = (label, value) => {
        const line = el('div', 'measure');
        line.append(el('dt', '', label), el('dd', '', value));
        list.append(line);
    };
    row('Type', (KIND_INFO[feature.kind] ?? KIND_INFO.NONE).label);
    const first = firstPosition(feature.geometry);
    let at = null;
    if (feature.geometry?.type === 'Point') {
        at = formatLatLng(first[1], first[0]);
        row('Latitude, longitude', at);
    } else if (centre) {
        at = formatLatLng(centre.lat, centre.lng);
        row('Centre (latitude, longitude)', at);
    }
    if (feature.kind === 'LINE') {
        row('Length', formatMetres(lineLength(map, feature.geometry)));
    }
    if (feature.kind === 'MIXED') {
        row('Shapes', geometryLabel(feature.geometry));
    }
    const positions = positionsOf(feature.geometry);
    if (positions.length > 1) {
        row('Points', integer(positions.length));
    }
    const altitudes = positions.filter((p) => p.length > 2 && Number.isFinite(p[2])).map((p) => p[2]);
    if (altitudes.length > 0) {
        const low = altitudes.reduce((a, b) => Math.min(a, b));
        const high = altitudes.reduce((a, b) => Math.max(a, b));
        row('Altitude in the file', low === high ? `${low.toLocaleString('en-US')} m` : `${low.toLocaleString('en-US')} to ${high.toLocaleString('en-US')} m`);
    }
    if (feature.folders.length > 0) {
        row('Folder', feature.folders.join(', '));
    }
    box.append(list);
    if (feature.kind === 'NONE') {
        box.append(el('p', 'notice mt-3', 'This placemark has no usable coordinates, so it is not drawn.'));
    }
    if (at) {
        const copy = el('button', 'link-btn', 'Copy coordinates');
        copy.type = 'button';
        copy.addEventListener('click', () => copyText(at, copy));
        box.append(copy);
    }
    const description = descriptionOf(feature);
    if (description) {
        const text = el('div', 'kml-description');
        if (description.html) {
            text.append(safeHtmlFragment(description.html));
        } else {
            text.textContent = description.text;
        }
        box.append(el('h3', '', 'Description'), text);
    }
    const attributes = Object.entries(feature.attributes);
    if (attributes.length > 0) {
        const facts = el('dl', 'facts');
        for (const [name, value] of attributes) {
            const line = el('div');
            line.append(el('dt', '', name), el('dd', '', value));
            facts.append(line);
        }
        box.append(el('h3', '', 'Attributes in the KML file'), facts);
    }
    return box;
}
