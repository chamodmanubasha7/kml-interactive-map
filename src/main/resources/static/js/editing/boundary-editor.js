/**
 * Editing one land boundary on the Leaflet map with Leaflet-Geoman (vendor/leaflet-geoman-2.20.9).
 *
 * - Geoman provides the vertex handles: drag a point to move it, drag or click a small middle handle to add
 *   a point between two others. Removal through Geoman is switched off: points are deleted with "Delete
 *   point" (or the Delete key) so that a ring can never drop below 3 points.
 * - This module keeps the model (land-geometry.js), the point numbers, the selected point, and the undo /
 *   redo history (whole-boundary snapshots).
 * - One polygon layer for the land, made once; changes call setLatLngs on it. Nothing else on the map is
 *   editable: other lands of the file are drawn as faint, non-interactive outlines.
 */
import { mapMotion } from '../core/motion.js';
import { clone, pointCount, sameModel } from './land-geometry.js';

const HISTORY_LIMIT = 200;
/** Point numbers are drawn for rings up to this size (bigger rings: only the selected point's number). */
const MAX_LABELLED_RING = 250;
const GEOMAN_OPTIONS = Object.freeze({
    allowSelfIntersection: true, // crossings are reported by the checks, so the user can see and fix them
    preventMarkerRemoval: true,
    draggable: false,
    snappable: false,
    hideMiddleMarkers: false,
});

/** Not editing: like everywhere else. Editing: amber, and red while the shape cannot be saved. */
const LOOK = Object.freeze({
    imagery: { color: '#ffffff', casing: '#1d1d1f', fillColor: '#ffffff', fillOpacity: 0.08 },
    street: { color: '#234b36', casing: '#ffffff', fillColor: '#315b42', fillOpacity: 0.12 },
    edit: { color: '#f2b84b', casing: '#1d1d1f', fillColor: '#f2b84b', fillOpacity: 0.14 },
    invalid: { color: '#a63d2f', casing: '#ffffff', fillColor: '#a63d2f', fillOpacity: 0.2 },
});
const LABEL_SPACING_PX = 26;
const HANDLE_RADIUS_PX = 7;
const HANDLE_SPACING_PX = window.matchMedia('(pointer: coarse)').matches ? 24 : 12;

const toLatLngs = (model) => model.map((rings) => rings.map((ring) => ring.map((p) => [p.lat, p.lng])));

/**
 * @param map Leaflet map
 * @param onChange (model, { reason, final }) after every change (final false while a point is dragged)
 * @param onSelect ({ p, r, i } | null)
 */
export function createBoundaryEditor(map, { onChange, onSelect, getPadding = () => ({ padding: [40, 40] }) }) {
    const L = window.L;
    if (!L?.PM) {
        throw new Error('The boundary editor (Leaflet-Geoman) did not load. Reload the page.');
    }
    const renderer = L.svg({ padding: 0.3 });
    const context = L.layerGroup().addTo(map);
    const labels = L.layerGroup().addTo(map);
    const marks = L.layerGroup().addTo(map);
    let layer = null;
    let casing = null;
    let imagery = map.getContainer().classList.contains('app-on-imagery');
    let model = null;
    let editing = false;
    let invalid = false;
    let selected = null;
    let undo = [];
    let redo = [];

    /** Middle handles that would sit on top of a boundary point are hidden until there is room (zoom in). */
    function thinHandles() {
        const handles = [...map.getPane('markerPane').querySelectorAll('.marker-icon')];
        const points = handles.filter((h) => !h.classList.contains('marker-icon-middle')).map((h) => L.DomUtil.getPosition(h));
        for (const h of handles) {
            // Pointer only: with the keyboard and screen readers, the point list does the same job.
            h.tabIndex = -1;
            h.removeAttribute('role');
            h.setAttribute('aria-hidden', 'true');
            if (h.classList.contains('marker-icon-middle')) {
                const at = L.DomUtil.getPosition(h);
                h.hidden = points.some((p) => p.distanceTo(at) < HANDLE_SPACING_PX);
            } else {
                // The touch area reaches halfway to the nearest point, so a tap never picks a neighbour.
                const at = L.DomUtil.getPosition(h);
                const nearest = Math.min(...points.filter((p) => p !== at).map((p) => p.distanceTo(at)));
                h.style.setProperty('--reach', `${Math.max(0, nearest / 2 - HANDLE_RADIUS_PX)}px`);
            }
        }
    }

    function emit(reason, final = true) {
        thinHandles();
        drawLabels();
        drawSelection();
        onChange?.(model, { reason, final });
    }

    function record() {
        undo.push(clone(model));
        if (undo.length > HISTORY_LIMIT) {
            undo.shift();
        }
        redo = [];
    }

    function style() {
        const look = editing ? (invalid ? LOOK.invalid : LOOK.edit) : (imagery ? LOOK.imagery : LOOK.street);
        layer?.setStyle(look);
        casing?.setStyle({ color: look.casing });
    }

    /** Puts the model on the layer; Geoman's handles are made again for the new shape. */
    function redraw() {
        if (!layer) {
            casing = L.polygon(toLatLngs(model), { renderer, pmIgnore: true, interactive: false, weight: 6.5, opacity: 0.85, fill: false }).addTo(map);
            layer = L.polygon(toLatLngs(model), { renderer, pmIgnore: false, weight: 3 }).addTo(map);
            layer.on('pm:markerdrag', onDrag);
            layer.on('pm:markerdragend', onDragEnd);
            layer.on('pm:vertexadded', onVertexAdded);
            layer.on('pm:vertexclick', (event) => select(path(event.indexPath)));
        } else {
            if (editing) {
                layer.pm.disable();
            }
            layer.setLatLngs(toLatLngs(model));
            casing.setLatLngs(toLatLngs(model));
        }
        if (editing) {
            layer.pm.enable(GEOMAN_OPTIONS);
        }
        style();
    }

    /** Geoman's index path for this three-level polygon: [section, ring, point]. */
    function path(indexPath) {
        const ip = Array.isArray(indexPath) ? indexPath : [];
        if (ip.length >= 3) {
            return { p: ip[0], r: ip[1], i: ip[2] };
        }
        if (ip.length === 2) {
            return { p: 0, r: ip[0], i: ip[1] };
        }
        return ip.length === 1 ? { p: 0, r: 0, i: ip[0] } : null;
    }

    /** The positions Geoman has now, with the altitudes of the model (a moved point keeps its altitude). */
    function readLayer() {
        const latlngs = layer.getLatLngs();
        return latlngs.map((rings, p) => rings.map((ring, r) => ring.map((ll, i) => ({
            lat: ll.lat, lng: ll.lng, alt: model[p]?.[r]?.[i]?.alt ?? null,
        }))));
    }

    let dragFrame = 0;
    function onDrag(event) {
        const at = path(event.indexPath);
        if (dragFrame || !at) {
            return;
        }
        dragFrame = requestAnimationFrame(() => {
            dragFrame = 0;
            const latlng = event.markerEvent?.target?.getLatLng?.();
            if (!latlng || !model[at.p]?.[at.r]?.[at.i]) {
                return;
            }
            casing.setLatLngs(layer.getLatLngs());
            const preview = clone(model);
            preview[at.p][at.r][at.i] = { ...preview[at.p][at.r][at.i], lat: latlng.lat, lng: latlng.lng };
            onChange?.(preview, { reason: 'drag', final: false });
        });
    }

    function onDragEnd(event) {
        cancelAnimationFrame(dragFrame);
        dragFrame = 0;
        const at = path(event.indexPath);
        record();
        model = readLayer();
        casing.setLatLngs(toLatLngs(model));
        if (at) {
            selected = at;
            onSelect?.(selected);
        }
        emit('move');
    }

    function onVertexAdded(event) {
        const at = path(event.indexPath);
        record();
        const ring = model[at.p][at.r];
        const before = ring[(at.i - 1 + ring.length) % ring.length];
        const after = ring[at.i % ring.length];
        const alt = before?.alt !== null && before?.alt !== undefined && after?.alt !== null && after?.alt !== undefined
            ? (before.alt + after.alt) / 2 : null;
        ring.splice(at.i, 0, { lat: event.latlng.lat, lng: event.latlng.lng, alt });
        casing.setLatLngs(toLatLngs(model));
        selected = at;
        onSelect?.(selected);
        emit('add');
    }

    function drawLabels() {
        labels.clearLayers();
        if (!model) {
            return;
        }
        const used = [];
        const room = (pt) => {
            const at = map.latLngToLayerPoint([pt.lat, pt.lng]);
            const free = !used.some((u) => u.distanceTo(at) < LABEL_SPACING_PX);
            if (free) {
                used.push(at);
            }
            return free;
        };
        const chosen = selected && model[selected.p]?.[selected.r]?.[selected.i];
        if (chosen) {
            room(chosen);
        }
        model.forEach((rings, p) => rings.forEach((ring, r) => {
            const all = ring.length <= MAX_LABELLED_RING;
            ring.forEach((pt, i) => {
                const isSelected = selected && selected.p === p && selected.r === r && selected.i === i;
                if (!isSelected && (!all || !room(pt))) {
                    return;
                }
                const text = model.length > 1 || rings.length > 1 ? `${r === 0 ? '' : `H${r}·`}${i + 1}` : String(i + 1);
                labels.addLayer(L.marker([pt.lat, pt.lng], {
                    interactive: false,
                    keyboard: false,
                    // The text is made of numbers only, so it is safe as the icon's HTML.
                    icon: L.divIcon({ className: `app-vertex-label${isSelected ? ' is-selected' : ''}${r > 0 ? ' is-hole' : ''}`, html: text, iconSize: null, iconAnchor: [-7, 22] }),
                }));
            });
        }));
    }

    function drawSelection() {
        marks.clearLayers();
        const pt = selected && model?.[selected.p]?.[selected.r]?.[selected.i];
        if (!pt) {
            return;
        }
        marks.addLayer(L.marker([pt.lat, pt.lng], {
            interactive: false,
            keyboard: false,
            zIndexOffset: -100,
            icon: L.divIcon({ className: 'app-vertex-selected', iconSize: [26, 26], iconAnchor: [13, 13] }),
        }));
    }

    function select(at) {
        selected = at && model?.[at.p]?.[at.r]?.[at.i] ? at : null;
        drawLabels();
        drawSelection();
        onSelect?.(selected);
    }

    function setModel(next, reason) {
        model = clone(next);
        if (selected && !model[selected.p]?.[selected.r]?.[selected.i]) {
            selected = null;
            onSelect?.(null);
        }
        redraw();
        emit(reason);
    }

    map.on('zoomend', () => {
        thinHandles();
        drawLabels();
    });
    map.on('basemapchange', (event) => {
        imagery = event.imagery;
        style();
    });
    const fitAll = () => layer && map.fitBounds(layer.getBounds(), { ...getPadding(), maxZoom: 19, ...mapMotion() });

    return Object.freeze({
        /** A new saved boundary: the history starts again. */
        load(next, { fit = true } = {}) {
            undo = [];
            redo = [];
            selected = null;
            model = clone(next);
            redraw();
            if (fit) {
                map.fitBounds(layer.getBounds(), { ...getPadding(), maxZoom: 19, animate: false });
            }
            emit('load');
        },
        model: () => clone(model),
        pointCount: () => (model ? pointCount(model) : 0),
        bounds: () => layer?.getBounds() ?? null,
        isEditing: () => editing,
        setEditing(on) {
            editing = Boolean(on);
            if (!layer) {
                return;
            }
            if (editing) {
                layer.pm.enable(GEOMAN_OPTIONS);
                thinHandles();
            } else {
                layer.pm.disable();
            }
            style();
        },
        /** Red outline while the boundary has errors. */
        setInvalid(value) {
            invalid = Boolean(value);
            style();
        },
        selected: () => selected,
        select,
        /** Adds a point in the middle of the side that starts at the selected point. */
        addPointAfterSelected() {
            if (!selected) {
                return false;
            }
            const ring = model[selected.p][selected.r];
            const a = ring[selected.i];
            const b = ring[(selected.i + 1) % ring.length];
            record();
            const alt = a.alt !== null && b.alt !== null ? (a.alt + b.alt) / 2 : null;
            const next = clone(model);
            next[selected.p][selected.r].splice(selected.i + 1, 0, { lat: (a.lat + b.lat) / 2, lng: (a.lng + b.lng) / 2, alt });
            selected = { ...selected, i: selected.i + 1 };
            setModel(next, 'add');
            onSelect?.(selected);
            return true;
        },
        /** Deletes the selected point; refused when the ring would keep fewer than 3 points. */
        deleteSelected() {
            if (!selected) {
                return 'none';
            }
            const ring = model[selected.p][selected.r];
            if (ring.length <= 3) {
                return 'minimum';
            }
            record();
            const next = clone(model);
            next[selected.p][selected.r].splice(selected.i, 1);
            const ringLength = next[selected.p][selected.r].length;
            selected = { ...selected, i: Math.min(selected.i, ringLength - 1) };
            setModel(next, 'delete');
            onSelect?.(selected);
            return 'deleted';
        },
        /** Typed coordinates for one point. */
        movePoint(at, lat, lng) {
            const pt = model?.[at.p]?.[at.r]?.[at.i];
            if (!pt || (pt.lat === lat && pt.lng === lng)) {
                return;
            }
            record();
            const next = clone(model);
            next[at.p][at.r][at.i] = { ...pt, lat, lng };
            selected = at;
            setModel(next, 'type');
            onSelect?.(selected);
        },
        /** Replaces the whole boundary (reset, cancel) as one step that can be undone. */
        replace(next, reason = 'reset') {
            if (sameModel(next, model)) {
                return;
            }
            record();
            setModel(next, reason);
        },
        undo() {
            if (!undo.length) {
                return;
            }
            redo.push(clone(model));
            setModel(undo.pop(), 'undo');
        },
        redo() {
            if (!redo.length) {
                return;
            }
            undo.push(clone(model));
            setModel(redo.pop(), 'redo');
        },
        canUndo: () => undo.length > 0,
        canRedo: () => redo.length > 0,
        /** Other lands of the same file, for orientation only (never editable). */
        setContext(geometries) {
            context.clearLayers();
            for (const g of geometries) {
                L.geoJSON(g, { interactive: false, pmIgnore: true, style: { color: imagery ? '#ffffff' : '#4d5852', weight: 1.5, opacity: 0.55, dashArray: '3 5', fill: false } })
                    .addTo(context);
            }
        },
        /** Moves the map only as far as needed to see the selected point. */
        showSelected(padding) {
            const pt = selected && model[selected.p][selected.r][selected.i];
            if (pt) {
                map.panInside([pt.lat, pt.lng], { ...padding, ...mapMotion() });
            }
        },
        fit: fitAll,
    });
}
