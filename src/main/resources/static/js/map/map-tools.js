/**
 * Extra map tools:
 * - "Show all boundaries": fits the map to all visible KML data.
 * - Distance and area measurement: click points on the map; the length (or the area and perimeter) is
 *   shown, measured on the WGS 84 ellipsoid like the land measurements.
 * - The coordinates under the mouse pointer (or of the map centre on touch screens).
 */
import { area as geodesicArea, distance as geodesicDistance } from './geodesy.js';
import { formatAcres, formatHectares, formatMetres } from '../core/format.js';
import { mapMotion } from '../core/motion.js';
import { el, iconButton } from '../core/ui.js';

const SURROUNDING_ZOOM_OUT = 2;

/**
 * @param {object} view   the map view (createMapView)
 * @param {object} options
 *   getAllBounds(): area of all visible KML data or null
 *   getSelectionBounds(): area of the selected feature or null
 *   onMessage({type, title, message}): shows a short notice
 */
export function createMapTools(view, { getAllBounds, getSelectionBounds, onMessage, getPadding = () => undefined }) {
    const L = window.L;
    const map = view.map;

    const fitBoundary = () => {
        const bounds = getAllBounds();
        if (!bounds) {
            onMessage({ type: 'info', title: 'Nothing to show yet', message: 'Upload a KML file or show a hidden one first.' });
            return;
        }
        fit(map, bounds, { padding: getPadding() });
    };

    const showSurroundings = () => {
        const bounds = getSelectionBounds() ?? getAllBounds();
        if (!bounds) {
            onMessage({ type: 'info', title: 'Nothing selected', message: 'Select a location or upload a KML file first.' });
            return;
        }
        const zoom = Math.min(map.getBoundsZoom(bounds, false, L.point(40, 40)), 18);
        map.setView(bounds.getCenter(), Math.max(3, zoom - SURROUNDING_ZOOM_OUT), mapMotion());
    };

    const measure = createMeasureTool(L, map, 'distance');
    const measureArea = createMeasureTool(L, map, 'area');
    measure.onStateChange((active) => active && measureArea.stop());
    measureArea.onStateChange((active) => active && measure.stop());

    const Tools = L.Control.extend({
        options: { position: 'bottomright' },
        onAdd() {
            const bar = el('div', 'map-buttons leaflet-control');
            const add = (tool, iconName, label, onClick, toggle = null) => {
                const b = iconButton(iconName, label, onClick);
                b.dataset.tool = tool;
                if (toggle) {
                    b.setAttribute('aria-pressed', 'false');
                    toggle.onStateChange((active) => b.setAttribute('aria-pressed', String(active)));
                }
                bar.append(b);
            };
            add('fit', 'bi-bounding-box', 'Show everything', fitBoundary);
            add('measure', 'bi-rulers', 'Measure a distance', () => measure.toggle(), measure);
            add('measure-area', 'bi-pentagon', 'Measure an area', () => measureArea.toggle(), measureArea);
            L.DomEvent.disableClickPropagation(bar);
            L.DomEvent.disableScrollPropagation(bar);
            return bar;
        },
    });
    new Tools().addTo(map);
    addCoordinateDisplay(L, map);

    return Object.freeze({ fitBoundary, showSurroundings, isMeasuring: () => measure.isActive() || measureArea.isActive() });
}

/** Fits the map to an area; a single point is shown at street level instead of the highest zoom. */
export function fit(map, bounds, { maxZoom = 19, padding = { paddingTopLeft: [40, 40], paddingBottomRight: [40, 40] } } = {}) {
    if (!bounds) {
        return;
    }
    if (bounds.getNorthEast().equals(bounds.getSouthWest())) {
        // The point is placed in the middle of the part of the map that no panel covers.
        const zoom = Math.max(map.getZoom(), 16);
        const [left, top] = padding.paddingTopLeft;
        const [right, bottom] = padding.paddingBottomRight;
        const centre = map.project(bounds.getCenter(), zoom).add([(right - left) / 2, (bottom - top) / 2]);
        map.setView(map.unproject(centre, zoom), zoom, mapMotion());
    } else {
        map.fitBounds(bounds, { ...padding, maxZoom, ...mapMotion() });
    }
}

export const formatDistance = formatMetres;

function formatArea(m2) {
    return `${formatAcres(m2)}, ${formatHectares(m2)}`;
}

export function formatCoordinate(value) {
    return Number(value).toFixed(6);
}

/**
 * Distance or area measurement: each click adds a point; the line (or the
 * shape) and its length (or area and perimeter) on the WGS 84 ellipsoid are
 * shown. Finish with a double click, Esc or the button; a second use starts a
 * new measurement.
 */
function createMeasureTool(L, map, mode) {
    const isArea = mode === 'area';
    let active = false;
    let points = [];
    const listeners = [];
    const layer = L.layerGroup();
    const line = isArea
        ? L.polygon([], { color: '#1d1d1f', weight: 3, dashArray: '6 6', fillColor: '#ffffff', fillOpacity: 0.25, interactive: false })
        : L.polyline([], { color: '#1d1d1f', weight: 3, dashArray: '6 6', interactive: false });
    const guide = L.polyline([], { color: '#1d1d1f', weight: 2, dashArray: '2 6', opacity: 0.6, interactive: false });
    let label = null;

    const total = (list) => list.reduce((sum, point, i) => (i === 0 ? 0 : sum + geodesicDistance(list[i - 1], point)), 0);
    const describe = (list) => {
        if (!isArea) {
            return `Distance: ${formatDistance(total(list))}`;
        }
        const perimeter = total([...list, list[0]]);
        return `Area: ${formatArea(geodesicArea(list))}. Perimeter: ${formatDistance(perimeter)}`;
    };
    const minimum = isArea ? 3 : 2;

    function render(extra = null) {
        line.setLatLngs(points);
        guide.setLatLngs(extra && points.length > 0 ? [points[points.length - 1], extra] : []);
        const shown = extra ? [...points, extra] : points;
        if (shown.length === 0) {
            return;
        }
        const text = shown.length < minimum ? 'Click the next point' : describe(shown);
        const at = shown[shown.length - 1];
        if (!label) {
            label = L.tooltip({ permanent: true, direction: 'right', offset: [10, 0], className: 'app-measure-label' })
                .setLatLng(at).setContent(text);
            layer.addLayer(label);
        } else {
            label.setLatLng(at).setContent(text);
        }
    }

    function onClick(event) {
        points.push(event.latlng);
        layer.addLayer(L.circleMarker(event.latlng, { radius: 4, color: '#1d1d1f', fillColor: '#fff', fillOpacity: 1, weight: 2, interactive: false }));
        render();
    }

    const onMove = (event) => render(event.latlng);
    const onKey = (event) => {
        if (event.key === 'Escape') {
            stop();
        }
    };

    function start() {
        active = true;
        points = [];
        layer.clearLayers();
        label = null;
        layer.addLayer(line).addLayer(guide).addTo(map);
        line.setLatLngs([]);
        guide.setLatLngs([]);
        map.getContainer().classList.add('is-measuring');
        map.doubleClickZoom.disable();
        map.on('click', onClick);
        map.on('mousemove', onMove);
        map.on('dblclick', stop);
        document.addEventListener('keydown', onKey);
        listeners.forEach((fn) => fn(true));
    }

    function stop() {
        if (!active) {
            return;
        }
        active = false;
        map.off('click', onClick);
        map.off('mousemove', onMove);
        map.off('dblclick', stop);
        document.removeEventListener('keydown', onKey);
        map.getContainer().classList.remove('is-measuring');
        setTimeout(() => map.doubleClickZoom.enable(), 0);
        guide.setLatLngs([]);
        if (points.length < minimum) {
            map.removeLayer(layer); // nothing measured
        } else if (label) {
            line.setLatLngs(points);
            label.setContent(`${describe(points)}`);
        }
        listeners.forEach((fn) => fn(false));
    }

    return {
        toggle: () => (active ? stop() : start()),
        isActive: () => active,
        stop,
        onStateChange: (fn) => listeners.push(fn),
    };
}

/** Shows the latitude and longitude under the mouse (or of the map centre on touch screens). */
function addCoordinateDisplay(L, map) {
    const Display = L.Control.extend({
        options: { position: 'bottomleft' },
        onAdd() {
            const box = el('div', 'app-coordinates leaflet-control');
            box.setAttribute('aria-live', 'off');
            const show = (latlng, prefix) => {
                box.textContent = `${prefix}${formatCoordinate(latlng.lat)}, ${formatCoordinate(L.Util.wrapNum(latlng.lng, [-180, 180], true))}`;
            };
            show(map.getCenter(), 'Centre ');
            map.on('mousemove', (event) => show(event.latlng, 'Pointer '));
            map.on('moveend', () => show(map.getCenter(), 'Centre '));
            map.getContainer().addEventListener('mouseleave', () => show(map.getCenter(), 'Centre '));
            return box;
        },
    });
    new Display().addTo(map);
}
