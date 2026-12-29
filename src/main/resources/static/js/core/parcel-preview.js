/**
 * A small picture of a land record: its real outline over real satellite imagery, without a map library.
 * The outline comes from GET /api/lands/outlines and is only for looking at, never for measuring.
 */
import { fetchSettings } from './api.js';
import { buildBaseMaps, imageryProvider } from '../map/basemaps.js';
import { el, icon } from './ui.js';

const TILE = 256;
const MAX_TILE_ZOOM = 17;   // imagery exists to this level almost everywhere
const SVG = 'http://www.w3.org/2000/svg';
let imagery = null;

/** The tile address of the imagery provider the server uses. */
function imageryUrl() {
    imagery ??= fetchSettings().then((s) => imageryProvider(s?.imagery), () => imageryProvider(null))
        .then((provider) => buildBaseMaps(provider).find((map) => map.id === 'satellite').layers[0].url);
    return imagery;
}

/** Longitude and latitude on the Web Mercator square, 0 to 1. */
const project = ([lng, lat]) => {
    const sin = Math.sin((Math.max(-85, Math.min(85, lat)) * Math.PI) / 180);
    return [(lng + 180) / 360, 0.5 - Math.log((1 + sin) / (1 - sin)) / (4 * Math.PI)];
};

/**
 * @param {object} what  polygons: list of GeoJSON MultiPolygon coordinates (longitude first), and/or
 *                       bounds {west, south, east, north}; iconName: shown when there is no outline
 */
export function parcelPreview({ polygons = [], bounds = null, iconName = null }, { width = 72, height = 54, fill = 0.72 } = {}) {
    const box = el('span', 'parcel-thumb');
    box.style.width = `${width}px`;
    box.style.height = `${height}px`;
    box.setAttribute('aria-hidden', 'true');
    const rings = polygons.flat(2).map((ring) => ring.map(project));
    const points = rings.length ? rings.flat() : bounds ? [project([bounds.west, bounds.north]), project([bounds.east, bounds.south])] : [];
    if (points.length === 0) {
        box.append(icon(iconName ?? 'bi-question-lg'));
        return box;
    }
    let [minX, minY, maxX, maxY] = [Infinity, Infinity, -Infinity, -Infinity];
    for (const [x, y] of points) {
        minX = Math.min(minX, x); maxX = Math.max(maxX, x);
        minY = Math.min(minY, y); maxY = Math.max(maxY, y);
    }
    // Pixels per unit of the square; a single point is shown at street level.
    const size = Math.min((width * fill) / Math.max(maxX - minX, 1e-9), (height * fill) / Math.max(maxY - minY, 1e-9), TILE * 2 ** 21);
    const scale = Math.min(size, rings.length ? size : TILE * 2 ** 16);
    const zoom = Math.max(0, Math.min(MAX_TILE_ZOOM, Math.ceil(Math.log2(scale / TILE))));
    const count = 2 ** zoom;
    const tile = scale / count;
    const left = ((minX + maxX) / 2) * scale - width / 2;
    const top = ((minY + maxY) / 2) * scale - height / 2;
    imageryUrl().then((url) => {
        const images = [];
        for (let y = Math.max(0, Math.floor(top / tile)); y * tile < top + height && y < count; y += 1) {
            for (let x = Math.floor(left / tile); x * tile < left + width; x += 1) {
                const image = el('img');
                image.alt = '';
                image.loading = 'lazy';
                image.decoding = 'async';
                image.style.cssText = `left:${x * tile - left}px;top:${y * tile - top}px;width:${tile + 0.5}px;height:${tile + 0.5}px`;
                image.addEventListener('error', () => image.remove());
                image.src = url.replace('{z}', zoom).replace('{x}', ((x % count) + count) % count).replace('{y}', y);
                images.push(image);
            }
        }
        box.prepend(...images);
    });
    if (rings.length) {
        const path = rings.map((ring) => `M${ring.map(([x, y]) => `${(x * scale - left).toFixed(1)} ${(y * scale - top).toFixed(1)}`).join('L')}Z`).join('');
        const svg = document.createElementNS(SVG, 'svg');
        svg.setAttribute('viewBox', `0 0 ${width} ${height}`);
        for (const name of ['cas', 'lin']) {
            const line = document.createElementNS(SVG, 'path');
            line.setAttribute('class', name);
            line.setAttribute('d', path);
            line.setAttribute('pathLength', '1');
            svg.append(line);
        }
        box.append(svg);
    } else if (iconName) {
        box.append(icon(iconName));
    }
    return box;
}
