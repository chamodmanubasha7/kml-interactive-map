/**
 * The selected land on the map: its boundary, numbered points, side lengths, centroid, dimensions, the
 * point or side chosen in the panel, and the surrounding OpenStreetMap features. Every part is a layer that
 * can be switched on and off in the map options.
 *
 * Numbers and lengths are only written where there is room for them at the current zoom, so the map stays
 * readable for boundaries with many points.
 */
import { formatMetres } from '../core/format.js';
import { mapMotion } from '../core/motion.js';
import { el } from '../core/ui.js';

/** The boundary line: white with a dark casing on imagery, dark green with a white casing on street maps. */
const LINE = Object.freeze({
    imagery: { line: '#ffffff', casing: '#1d1d1f', fill: '#ffffff', fillOpacity: 0.08 },
    street: { line: '#234b36', casing: '#ffffff', fill: '#315b42', fillOpacity: 0.12 },
});
const MAX_POINT_MARKERS = 3000;
const MAX_LABELS = 250;
const LABEL_SPACING_PX = 26;
const SIDE_LABEL_MIN_PX = 70;

export const CATEGORY_COLORS = Object.freeze({
    ROAD: '#4b5563',
    BUILDING: '#a16207',
    RESIDENTIAL: '#f59e0b',
    AGRICULTURE: '#65a30d',
    FOREST: '#166534',
    WATER: '#0284c7',
    RIVER: '#0ea5e9',
    SCHOOL: '#7c3aed',
    HEALTH: '#dc2626',
    BUSINESS: '#db2777',
    PARK: '#16a34a',
    LANDMARK: '#4338ca',
    OTHER_LAND: '#94a3b8',
});

/**
 * @param {L.Map} map
 * @param {L.Control.Layers} layerControl
 * @param {object} handlers onPointClick(ringIndex, pointIndex)
 */
export function createLandOverlay(map, layerControl, { onPointClick }) {
    const L = window.L;
    map.createPane('landPane').style.zIndex = '450';
    map.createPane('landLabelPane').style.zIndex = '620';
    map.createPane('surroundingsPane').style.zIndex = '420';

    const groups = {
        boundary: L.layerGroup(),
        points: L.layerGroup(),
        numbers: L.layerGroup(),
        sides: L.layerGroup(),
        centroid: L.layerGroup(),
        dimensions: L.layerGroup(),
        surroundings: L.layerGroup(),
    };
    const selection = L.layerGroup().addTo(map);
    const names = {
        boundary: 'Boundary line',
        points: 'Boundary points',
        numbers: 'Point numbers',
        sides: 'Side lengths',
        centroid: 'Centre',
        dimensions: 'Width and height',
        surroundings: 'Surroundings from OpenStreetMap',
    };
    for (const [key, group] of Object.entries(groups)) {
        if (key !== 'dimensions') {
            group.addTo(map);
        }
        layerControl.addOverlay(group, names[key]);
    }

    let rings = []; // [{ section, ring, points: [{number, latitude, longitude, distanceToNext, ...}] }]
    let measurements = null;
    let surroundingLayers = new Map(); // category -> L.GeoJSON
    let look = map.getContainer().classList.contains('app-on-imagery') ? LINE.imagery : LINE.street;

    function latLngs(ring) {
        return ring.points.map((p) => [p.latitude, p.longitude]);
    }

    // Another base map: the land drawn is recoloured in place (its surroundings and selection stay).
    map.on('basemapchange', ({ imagery }) => {
        look = imagery ? LINE.imagery : LINE.street;
        for (const key of ['boundary', 'points', 'dimensions']) {
            groups[key].eachLayer((layer) => layer.setStyle?.(styleOf(layer.part)));
        }
    });

    function styleOf(part) {
        switch (part) {
            case 'casing': return { color: look.casing };
            case 'line': return { color: look.line, fillColor: look.fill, fillOpacity: look.fillOpacity };
            case 'point': return { color: look.casing === '#ffffff' ? look.line : look.casing };
            default: return { color: look.line };
        }
    }

    const part = (layer, name) => {
        layer.part = name;
        return layer.setStyle(styleOf(name));
    };

    function show(detail, boundary) {
        clear();
        rings = boundary;
        measurements = detail.measurements;
        const sections = [];
        for (const ring of rings) {
            if (ring.ring === 0) {
                sections.push([]);
            }
            sections[sections.length - 1].push(latLngs(ring));
        }
        const options = { pane: 'landPane', interactive: false };
        groups.boundary.addLayer(part(L.polygon(sections, { ...options, weight: 6, opacity: 0.8, fill: false }), 'casing'));
        groups.boundary.addLayer(part(L.polygon(sections, { ...options, weight: 3 }), 'line'));

        const total = rings.reduce((n, r) => n + r.points.length, 0);
        if (total <= MAX_POINT_MARKERS) {
            rings.forEach((ring, r) => ring.points.forEach((p, i) => {
                const marker = part(L.circleMarker([p.latitude, p.longitude], {
                    pane: 'landPane', radius: 4.5, weight: 2, fillColor: '#fff', fillOpacity: 1,
                }), 'point');
                marker.bindTooltip(`Point ${p.number}${rings.length > 1 ? ` (section ${ring.section}${ring.ring ? `, hole ${ring.ring}` : ''})` : ''}`,
                    { direction: 'top', offset: [0, -4] });
                marker.on('click', (event) => {
                    L.DomEvent.stop(event);
                    onPointClick(r, i);
                });
                groups.points.addLayer(marker);
            }));
        }

        const c = [measurements.centroidLatitude, measurements.centroidLongitude];
        const cross = L.marker(c, {
            pane: 'landLabelPane',
            icon: L.divIcon({ className: 'app-centroid', html: '<span></span>', iconSize: [22, 22] }),
            keyboard: false,
        });
        cross.bindTooltip(`Calculated centre${measurements.centroidInside ? '' : ': outside the land'}`,
            { direction: 'right', offset: [10, 0] });
        groups.centroid.addLayer(cross);
        // The land's name from the KML file, just above the centroid.
        const name = String(detail.edit?.details?.name ?? detail.kml?.name ?? '').trim();
        if (name) {
            groups.centroid.addLayer(label(c, name.length > 60 ? `${name.slice(0, 57)}…` : name, 'app-land-title'));
        }

        const b = measurements.bounds;
        groups.dimensions.addLayer(part(L.rectangle([[b.south, b.west], [b.north, b.east]], {
            pane: 'landPane', interactive: false, weight: 1.5, dashArray: '6 5', fill: false,
        }), 'extent'));
        groups.dimensions.addLayer(label([b.north, (b.west + b.east) / 2], `${formatMetres(measurements.width)} east–west`, 'app-dimension-label'));
        groups.dimensions.addLayer(label([(b.south + b.north) / 2, b.east], `${formatMetres(measurements.height)} north–south`, 'app-dimension-label is-vertical'));
        refreshLabels();
    }

    function label(latlng, text, className) {
        const box = el('span', '', text);
        return L.marker(latlng, {
            pane: 'landLabelPane', interactive: false, keyboard: false,
            icon: L.divIcon({ className, html: box.outerHTML, iconSize: null }),
        });
    }

    /** Point numbers and side lengths, only where there is room. */
    function refreshLabels() {
        groups.numbers.clearLayers();
        groups.sides.clearLayers();
        if (rings.length === 0) {
            return;
        }
        const view = map.getBounds().pad(0.1);
        const used = [];
        let count = 0;
        for (const ring of rings) {
            for (const p of ring.points) {
                if (count >= MAX_LABELS) {
                    break;
                }
                const latlng = L.latLng(p.latitude, p.longitude);
                if (!view.contains(latlng)) {
                    continue;
                }
                const at = map.latLngToContainerPoint(latlng);
                if (used.some((u) => u.distanceTo(at) < LABEL_SPACING_PX)) {
                    continue;
                }
                used.push(at);
                count += 1;
                groups.numbers.addLayer(L.marker(latlng, {
                    pane: 'landLabelPane', interactive: false, keyboard: false,
                    icon: L.divIcon({ className: 'app-vertex-number', html: String(p.number), iconSize: null }),
                }));
            }
        }
        count = 0;
        for (const ring of rings) {
            ring.points.forEach((p, i) => {
                const next = ring.points[(i + 1) % ring.points.length];
                const a = L.latLng(p.latitude, p.longitude);
                const b = L.latLng(next.latitude, next.longitude);
                if (count >= MAX_LABELS || !(view.contains(a) || view.contains(b))) {
                    return;
                }
                const pa = map.latLngToContainerPoint(a);
                const pb = map.latLngToContainerPoint(b);
                if (pa.distanceTo(pb) < SIDE_LABEL_MIN_PX) {
                    return;
                }
                count += 1;
                groups.sides.addLayer(label(L.latLng((a.lat + b.lat) / 2, (a.lng + b.lng) / 2),
                    formatMetres(p.distanceToNext), 'app-side-label'));
            });
        }
    }
    map.on('zoomend moveend', refreshLabels);

    function clear() {
        Object.values(groups).forEach((g) => g.clearLayers());
        selection.clearLayers();
        surroundingLayers = new Map();
        rings = [];
        measurements = null;
    }

    function boundsOfLand() {
        if (!measurements) {
            return null;
        }
        const b = measurements.bounds;
        return L.latLngBounds([[b.south, b.west], [b.north, b.east]]);
    }

    /** A point and the side that starts there. */
    function highlightPoint(r, i) {
        selection.clearLayers();
        const ring = rings[r];
        const p = ring?.points[i];
        if (!p) {
            return;
        }
        const next = ring.points[(i + 1) % ring.points.length];
        for (const [color, weight] of [['#ffffff', 9], ['#234b36', 5]]) {
            selection.addLayer(L.polyline([[p.latitude, p.longitude], [next.latitude, next.longitude]], {
                pane: 'landPane', color, weight, interactive: false,
            }));
        }
        selection.addLayer(L.circleMarker([p.latitude, p.longitude], {
            pane: 'landLabelPane', radius: 8, color: '#ffffff', weight: 3, fillColor: '#234b36', fillOpacity: 1, interactive: false,
        }));
        selection.addLayer(L.tooltip({ permanent: true, direction: 'top', offset: [0, -10], className: 'app-measure-label' })
            .setLatLng([p.latitude, p.longitude])
            .setContent(`Point ${p.number}, ${formatMetres(p.distanceToNext)} to point ${next.number}`));
        const latlng = L.latLng(p.latitude, p.longitude);
        if (!map.getBounds().pad(-0.1).contains(latlng)) {
            map.panTo(latlng, mapMotion());
        }
    }

    /** The straight distance between two chosen points. */
    function showPair(a, b, text) {
        selection.clearLayers();
        const line = [[a.latitude, a.longitude], [b.latitude, b.longitude]];
        selection.addLayer(L.polyline(line, { pane: 'landPane', color: '#ffffff', weight: 6, interactive: false }));
        selection.addLayer(L.polyline(line, { pane: 'landPane', color: '#1d1d1f', weight: 3, dashArray: '7 6', interactive: false }));
        for (const p of [a, b]) {
            selection.addLayer(L.circleMarker([p.latitude, p.longitude], {
                pane: 'landLabelPane', radius: 8, color: '#1d1d1f', weight: 3, fillColor: '#fff', fillOpacity: 1, interactive: false,
            }));
        }
        selection.addLayer(L.tooltip({ permanent: true, direction: 'center', className: 'app-measure-label' })
            .setLatLng([(a.latitude + b.latitude) / 2, (a.longitude + b.longitude) / 2]).setContent(text));
        map.fitBounds(line, { padding: [80, 80], maxZoom: map.getZoom(), ...mapMotion() });
    }

    function setDimensions(on) {
        if (on) {
            groups.dimensions.addTo(map);
        } else {
            map.removeLayer(groups.dimensions);
        }
    }

    // ---- Surroundings -------------------------------------------------------------------------

    function popupFor(f, sourceText) {
        const box = el('div', 'app-popup');
        box.append(el('div', 'app-popup-title', f.name ?? '(no name in OpenStreetMap)'),
            el('div', 'app-popup-meta', f.kind),
            el('div', 'app-popup-text', relationText(f)),
            el('div', 'app-popup-meta mt-1', sourceText));
        const link = el('a', 'small', 'Open in OpenStreetMap');
        link.href = `https://www.openstreetmap.org/${f.osmType}/${f.osmId}`;
        link.target = '_blank';
        link.rel = 'noopener noreferrer';
        box.append(link);
        return box;
    }

    function setSurroundings(features, visibleCategories, sourceText) {
        groups.surroundings.clearLayers();
        surroundingLayers = new Map();
        const byCategory = new Map();
        for (const f of features) {
            if (!byCategory.has(f.category)) {
                byCategory.set(f.category, []);
            }
            byCategory.get(f.category).push(f);
        }
        for (const [category, list] of byCategory) {
            const color = CATEGORY_COLORS[category] ?? '#64748b';
            const layer = L.geoJSON(list.map((f) => ({ type: 'Feature', geometry: f.geometry, properties: f })), {
                pane: 'surroundingsPane',
                style: (feature) => ({
                    color,
                    weight: feature.geometry.type.includes('Line') ? 3 : 1.5,
                    fillColor: color,
                    fillOpacity: feature.properties.relation === 'SURROUNDS' ? 0.04 : 0.18,
                }),
                pointToLayer: (feature, latlng) => L.circleMarker(latlng, {
                    pane: 'surroundingsPane', radius: 5, color: '#fff', weight: 1.5, fillColor: color, fillOpacity: 1,
                }),
                onEachFeature: (feature, layer) => layer.bindPopup(() => popupFor(feature.properties, sourceText)),
            });
            surroundingLayers.set(category, layer);
            if (visibleCategories.has(category)) {
                groups.surroundings.addLayer(layer);
            }
        }
    }

    function setCategoryVisible(category, visible) {
        const layer = surroundingLayers.get(category);
        if (!layer) {
            return;
        }
        if (visible) {
            groups.surroundings.addLayer(layer);
        } else {
            groups.surroundings.removeLayer(layer);
        }
        if (!map.hasLayer(groups.surroundings)) {
            groups.surroundings.addTo(map);
        }
    }

    function focusFeature(f) {
        const layer = surroundingLayers.get(f.category);
        if (!layer) {
            return;
        }
        setCategoryVisible(f.category, true);
        layer.eachLayer((sub) => {
            if (sub.feature?.properties === f) {
                const bounds = sub.getBounds ? sub.getBounds() : L.latLngBounds([sub.getLatLng(), sub.getLatLng()]);
                const all = boundsOfLand()?.extend(bounds) ?? bounds;
                map.fitBounds(all, { padding: [50, 50], maxZoom: 18, ...mapMotion() });
                map.once('moveend', () => sub.openPopup(sub.getLatLng ? sub.getLatLng() : bounds.getCenter()));
            }
        });
    }

    return Object.freeze({
        show, clear, bounds: boundsOfLand, highlightPoint, showPair, setDimensions,
        isDimensionsShown: () => map.hasLayer(groups.dimensions),
        clearSelection: () => selection.clearLayers(),
        setSurroundings, setCategoryVisible, focusFeature,
    });
}

export function relationText(f) {
    switch (f.relation) {
        case 'INSIDE': return 'Inside the land';
        case 'SURROUNDS': return 'The land lies inside this area';
        case 'CROSSES': return 'Touches or crosses the land boundary';
        default: return `${formatMetres(f.distance)} ${f.direction ?? ''} of the land boundary`;
    }
}
