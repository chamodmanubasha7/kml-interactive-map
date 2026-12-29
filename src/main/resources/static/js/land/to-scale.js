/**
 * Land records side by side, all drawn at one scale from their real outlines. This picture is for comparing by
 * eye; every area written under it is the one the server measured.
 */
import { el } from '../core/ui.js';

const SVG = 'http://www.w3.org/2000/svg';
const METRES_PER_DEGREE = 111_195;
const SMALLEST = 5; // pixels: a very small parcel is still a visible mark

/** Rings of [longitude, latitude] in metres, north up, from their own north-west corner. */
export function flattenRings(rings) {
    const all = rings.flat();
    const lats = all.map((p) => p[1]);
    const north = Math.max(...lats);
    const west = Math.min(...all.map((p) => p[0]));
    const across = METRES_PER_DEGREE * Math.cos((((north + Math.min(...lats)) / 2) * Math.PI) / 180);
    const flat = rings.map((ring) => ring.map(([lng, lat]) => [(lng - west) * across, (north - lat) * METRES_PER_DEGREE]));
    const points = flat.flat();
    return { rings: flat, width: Math.max(...points.map((p) => p[0])), height: Math.max(...points.map((p) => p[1])) };
}

export function outlineSvg({ rings, width, height }, scale) {
    const svg = document.createElementNS(SVG, 'svg');
    const w = Math.max(SMALLEST, width * scale);
    const h = Math.max(SMALLEST, height * scale);
    svg.setAttribute('width', w.toFixed(1));
    svg.setAttribute('height', h.toFixed(1));
    svg.setAttribute('viewBox', `0 0 ${width} ${height}`);
    svg.setAttribute('aria-hidden', 'true');
    const path = document.createElementNS(SVG, 'path');
    path.setAttribute('fill-rule', 'evenodd');
    path.setAttribute('d', rings.map((ring) => `M${ring.map((p) => p.map((v) => v.toFixed(1)).join(' ')).join('L')}Z`).join(''));
    svg.append(path);
    return svg;
}

/** 1, 2 or 5 times a power of ten: the longest such distance that fits in `limit` metres. */
function roundDistance(limit) {
    const ten = 10 ** Math.floor(Math.log10(limit));
    return [5, 2, 1].map((n) => n * ten).find((n) => n <= limit);
}

/**
 * @param row, bar  where the parcels and the scale go
 * @param items     { href, name, area, coordinates }, the largest first
 */
export function drawToScale(row, bar, items) {
    const lands = items.map((item) => ({ ...item, shape: flattenRings(item.coordinates.flat(1)) }));
    const draw = () => {
        const room = row.clientWidth;
        if (!room || lands.length === 0) {
            return;
        }
        const phone = room < 900; // the row may wrap
        const [gap, least, tall] = phone ? [16, 128, 190] : [28, 118, 250];
        const widest = Math.max(...lands.map((l) => l.shape.width));
        let scale = Math.min(tall / Math.max(...lands.map((l) => l.shape.height)), (room * (phone ? 0.9 : 0.6)) / widest);
        const used = () => lands.reduce((sum, l) => sum + Math.max(least, l.shape.width * scale) + gap, 0);
        while (!phone && used() > room && scale * widest > least) {
            scale *= 0.96;
        }
        row.replaceChildren(...lands.map(({ href, name, area, shape }) => {
            const a = el('a');
            a.href = href;
            a.append(outlineSvg(shape, scale), el('strong', '', name), el('span', '', area));
            const li = el('li');
            li.style.width = `${Math.max(least, shape.width * scale).toFixed(0)}px`;
            li.append(a);
            return li;
        }));
        const metres = roundDistance(130 / scale);
        const line = el('i');
        line.style.width = `${(metres * scale).toFixed(1)}px`;
        bar.replaceChildren(line, `${metres >= 1000 ? `${metres / 1000} km` : `${metres} m`}, the same for all`);
        bar.hidden = false;
    };
    let width = 0;
    new ResizeObserver(() => {
        if (row.clientWidth !== width) {
            width = row.clientWidth;
            requestAnimationFrame(draw);
        }
    }).observe(row);
}
