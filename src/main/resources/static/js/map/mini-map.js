/**
 * A small map inside a page: satellite or street tiles, zoom buttons and the provider's credit.
 */
import { prefersReducedMotion } from '../core/motion.js';
import { el, iconButton } from '../core/ui.js';
import { buildBaseMaps, imageryProvider } from './basemaps.js';
import { keepPageScrolling } from './page-scroll.js';

export function createMiniMap(container, { provider = null, base = 'satellite', controls = true } = {}) {
    const L = window.L;
    const still = prefersReducedMotion();
    const map = L.map(container, { zoomControl: false, zoomAnimation: !still, fadeAnimation: !still, minZoom: 1, maxZoom: 19 })
        .setView([20, 0], 1);
    map.attributionControl.setPrefix(false);
    const bases = buildBaseMaps(imageryProvider(provider));
    let shown = [];

    function setBase(id) {
        const definition = bases.find((b) => b.id === id);
        shown.forEach((layer) => layer.remove());
        shown = definition.layers.map((spec) => L.tileLayer(spec.url, { ...spec.options, maxZoom: 19 }).addTo(map));
        map.getContainer().classList.toggle('app-on-imagery', definition.imagery);
        map.fire('basemapchange', { id, imagery: definition.imagery });
    }
    setBase(base);

    if (controls) {
        const Zoom = L.Control.extend({
            options: { position: 'topright' },
            onAdd() {
                const bar = el('div', 'map-buttons leaflet-control');
                bar.append(iconButton('bi-plus-lg', 'Zoom in', () => map.zoomIn()), iconButton('bi-dash-lg', 'Zoom out', () => map.zoomOut()));
                L.DomEvent.disableClickPropagation(bar);
                return bar;
            },
        });
        new Zoom().addTo(map);
    }

    keepPageScrolling(map, container);
    new ResizeObserver(() => map.invalidateSize({ debounceMoveend: true })).observe(container);
    return Object.freeze({ map, setBase });
}

/** Draws land outlines in a map; hovering or focusing a list row can highlight one. */
export function drawOutlines(map, outlines, { onPick = () => {}, nameOf }) {
    const L = window.L;
    const byId = new Map();
    const all = L.latLngBounds([]);
    const dark = () => map.getContainer().classList.contains('app-on-imagery');
    for (const outline of outlines) {
        if (!outline.coordinates) {
            continue;
        }
        const rings = L.GeoJSON.coordsToLatLngs(outline.coordinates, 2);
        const casing = L.polygon(rings, { weight: 4.5, opacity: 0.75, fill: false, interactive: false }).addTo(map);
        const line = L.polygon(rings, { weight: 2, fillOpacity: 0.12 }).addTo(map).bindTooltip(nameOf(outline), { sticky: true });
        const dot = L.circleMarker(line.getBounds().getCenter(), { radius: 6, weight: 2, fillOpacity: 1 }).bindTooltip(nameOf(outline));
        line.on('click', () => onPick(outline));
        dot.on('click', () => onPick(outline));
        all.extend(line.getBounds());
        byId.set(outline.id, { casing, line, dot });
    }
    const paint = () => {
        const [line, casing] = dark() ? ['#ffffff', '#1d1d1f'] : ['#234b36', '#ffffff'];
        for (const item of byId.values()) {
            item.casing.setStyle({ color: casing });
            item.line.setStyle({ color: line, fillColor: line });
            item.dot.setStyle({ color: '#ffffff', fillColor: '#234b36' });
        }
    };
    /** A parcel too small to see at this zoom is marked with a dot. */
    const dots = () => {
        for (const { line, dot } of byId.values()) {
            const b = line.getBounds();
            const size = map.latLngToLayerPoint(b.getSouthEast()).distanceTo(map.latLngToLayerPoint(b.getNorthWest()));
            if (size < 22) {
                dot.addTo(map);
            } else {
                dot.remove();
            }
        }
    };
    map.on('zoomend', dots);
    map.on('basemapchange', paint);
    paint();
    return {
        bounds: all.isValid() ? all : null,
        refresh: dots,
        remove() {
            map.off('zoomend', dots);
            map.off('basemapchange', paint);
            byId.forEach((layers) => Object.values(layers).forEach((layer) => layer.remove()));
            byId.clear();
        },
        highlight(id) {
            paint();
            for (const [key, { casing, line, dot }] of byId) {
                const on = key === id;
                casing.setStyle({ weight: on ? 9 : 4.5 });
                line.setStyle({ weight: on ? 4 : 2, fillOpacity: on ? 0.35 : 0.12 });
                dot.setRadius(on ? 11 : 6);
                if (on) {
                    [casing, line, dot].forEach((layer) => map.hasLayer(layer) && layer.bringToFront());
                    (map.hasLayer(dot) ? dot : line).openTooltip();
                } else {
                    dot.closeTooltip();
                    line.closeTooltip();
                }
            }
        },
    };
}
