/** Draws a point, a line or an area on the map by clicking. One drawing at a time; Escape cancels, Enter finishes. */
import { el, icon } from '../core/ui.js';

let cancelCurrent = null;

/**
 * @param {'point'|'line'|'area'} kind
 * @param {number} [exact]  number of points after which the drawing is finished by itself
 * @returns {Promise<Array<[number, number]>|null>} longitude and latitude of each point, or null when cancelled
 */
export function draw(map, kind, { text = null, exact = kind === 'point' ? 1 : Infinity } = {}) {
    cancelCurrent?.();
    const L = window.L;
    const least = { point: 1, line: 2, area: 3 }[kind];
    return new Promise((resolve) => {
        const container = map.getContainer();
        const points = [];
        const layer = L.layerGroup().addTo(map);
        const look = { color: '#1d1d1f', weight: 3, dashArray: '6 6', interactive: false };
        const under = { color: '#ffffff', weight: 6, opacity: 0.8, interactive: false };
        const make = kind === 'area' ? L.polygon : L.polyline;
        const casing = make([], { ...under, fill: false }).addTo(layer);
        const shape = make([], { ...look, fillColor: '#ffffff', fillOpacity: kind === 'area' ? 0.25 : 0 }).addTo(layer);
        const marks = L.layerGroup().addTo(layer);
        const bar = el('div', 'draw-bar');
        bar.setAttribute('role', 'group');
        bar.setAttribute('aria-label', 'Drawing');
        const words = el('span', '', text ?? { point: 'Click the place on the map', line: 'Click the points of the line', area: 'Click the corners of the area' }[kind]);
        words.setAttribute('role', 'status');
        const tool = (iconName, label, fn) => {
            const b = el('button', 'btn btn-light btn-sm');
            b.type = 'button';
            b.append(icon(iconName), label);
            b.addEventListener('click', fn);
            return b;
        };
        const undo = tool('bi-arrow-counterclockwise', 'Undo', () => { points.pop(); render(); });
        const done = tool('bi-check-lg', 'Finish', () => finish(true));
        bar.append(words, ...(exact === 1 ? [] : [undo, done]), tool('bi-x-lg', 'Cancel', () => finish(false)));
        L.DomEvent.disableClickPropagation(bar);
        container.parentElement.append(bar);

        function render(extra = null) {
            const line = extra ? [...points, extra] : points;
            casing.setLatLngs(line);
            shape.setLatLngs(line);
            undo.disabled = points.length === 0;
            done.disabled = points.length < least;
            if (!extra) {
                marks.clearLayers();
                points.forEach((p) => marks.addLayer(L.circleMarker(p, { radius: 5, color: '#1d1d1f', weight: 2, fillColor: '#ffffff', fillOpacity: 1, interactive: false })));
            }
        }
        const onClick = (event) => {
            const last = points[points.length - 1];
            if (last && map.latLngToContainerPoint(last).distanceTo(event.containerPoint) < 4) {
                return; // the second click of a double click
            }
            points.push(event.latlng.wrap());
            render();
            if (points.length >= exact) {
                finish(true);
            }
        };
        const onMove = (event) => points.length && render(event.latlng);
        const onDouble = () => points.length >= least && finish(true);
        const onKey = (event) => {
            if (event.key === 'Escape') {
                event.stopPropagation();
                finish(false);
            } else if (event.key === 'Enter' && !event.target.closest?.('button') && points.length >= least) {
                finish(true);
            }
        };
        function finish(ok) {
            cancelCurrent = null;
            map.off('click', onClick).off('mousemove', onMove).off('dblclick', onDouble);
            document.removeEventListener('keydown', onKey, true);
            container.classList.remove('is-measuring', 'is-drawing');
            setTimeout(() => map.doubleClickZoom.enable(), 0);
            layer.remove();
            bar.remove();
            resolve(ok && points.length >= least ? points.map((p) => [Number(p.lng.toFixed(9)), Number(p.lat.toFixed(9))]) : null);
        }
        cancelCurrent = () => finish(false);
        container.classList.add('is-measuring', 'is-drawing');
        map.doubleClickZoom.disable();
        map.on('click', onClick).on('mousemove', onMove).on('dblclick', onDouble);
        document.addEventListener('keydown', onKey, true);
        render();
    });
}

export const cancelDrawing = () => cancelCurrent?.();
export const isDrawing = () => cancelCurrent !== null;
export const lineString = (points) => ({ type: 'LineString', coordinates: points });
export const polygon = (points) => ({ type: 'Polygon', coordinates: [[...points, points[0]]] });
