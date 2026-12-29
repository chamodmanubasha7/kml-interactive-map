/**
 * The Tools tab of the map viewer: extra map layers (order, opacity), marks (grid, north arrow, legend, density),
 * saved views, notes on the map and drawing new lands. Notes and views are stored in the database; what is switched
 * on now is remembered by this tab only.
 */
import { choices, confirmAction, failure, field, loading, openForm } from '../core/forms.js';
import { formatDate } from '../core/format.js';
import { deleteAnnotation, deleteView, fetchAnnotations, fetchMapLayers, fetchViews, saveAnnotation, saveAsFile, saveView } from '../core/platform.js';
import { button, el, icon, iconButton, showToast } from '../core/ui.js';
import { cancelDrawing, draw, lineString, polygon } from './draw.js';
import { gridLayer, heatLayer } from './marks.js';

const KEY = 'kmlmap.studio';
const SYMBOLS = [['pin', 'Pin', 'bi-geo-alt-fill'], ['flag', 'Flag', 'bi-flag-fill'], ['star', 'Star', 'bi-star-fill'], ['house', 'House', 'bi-house-fill'], ['tree', 'Tree', 'bi-tree-fill'], ['water', 'Water', 'bi-droplet-fill'], ['camera', 'Camera', 'bi-camera-fill'], ['warning', 'Attention', 'bi-exclamation-triangle-fill']];
const COLOURS = [['#234b36', 'Green'], ['#3f6fa8', 'Blue'], ['#b8741a', 'Amber'], ['#a63d2f', 'Red'], ['#1d1d1f', 'Black']];

/**
 * @param view     the map view
 * @param options  box, viewer, landPoints(): [[lat, lng]],
 *                 getOut(): makes room for the map, onNewFile(saved)
 */
export function createStudio(view, { box, viewer, landPoints, getOut, onNewFile }) {
    const L = window.L;
    const map = view.map;
    const pane = map.createPane('studioPane');
    pane.style.zIndex = '250';
    pane.style.pointerEvents = 'none';
    const notesLayer = L.featureGroup().addTo(map);
    const tiles = new Map();       // layer id -> Leaflet layer
    const marks = { grid: gridLayer(map), heat: heatLayer(map, landPoints) };
    const north = el('div', 'north-arrow');
    north.setAttribute('role', 'img');
    north.setAttribute('aria-label', 'North is up');
    north.append(icon('bi-arrow-up'), el('span', '', 'N'));
    const legend = el('div', 'map-legend');
    let available = [];
    let state = { layers: [], grid: false, heat: false, north: false, legend: false, data: 1 };
    let notes = [];
    let views = [];
    let started = false;

    const layerList = el('ul', 'studio-layers');
    const marksBox = el('div', 'stack');
    const viewsBox = el('div');
    const notesBox = el('div');
    box.append(fold('Extra map layers', true, layerList), fold('Shown on the map', true, marksBox), fold('Saved views', false, viewsBox), fold('Notes on the map', false, notesBox),
        fold('New land', false, el('p', 'studio-hint', 'Draw a boundary. It is saved as a new file with one land; your other files are not changed.'), button('Draw a new land', 'btn-secondary', 'bi-pentagon', newLand)));
    viewer.append(north, legend);
    recall();
    loadNotes();

    function fold(text, open, ...content) {
        const d = el('details', 'fold');
        d.open = open;
        d.append(el('summary', '', text), ...content);
        return d;
    }

    function recall() {
        try {
            state = { ...state, ...JSON.parse(window.sessionStorage.getItem(KEY) ?? '{}') };
        } catch { /* nothing remembered */ }
        // Layers that were on are shown again without opening the tab.
        if (state.layers.some((l) => l.on)) {
            start();
        } else {
            apply();
        }
    }

    function remember() {
        try {
            window.sessionStorage.setItem(KEY, JSON.stringify(state));
        } catch { /* storage is switched off */ }
    }

    async function start() {
        if (started) {
            return;
        }
        started = true;
        layerList.replaceChildren(loading('Loading the layers'));
        const [layers, saved] = await Promise.allSettled([fetchMapLayers(), fetchViews()]);
        if (layers.status === 'fulfilled') {
            available = layers.value.layers.filter((l) => l.id !== 'terrain'); // Terrain is one of the four main maps
            adopt(state.layers);
        } else {
            started = false;
            layerList.replaceChildren(failure('The layers could not be loaded.', layers.reason, start));
        }
        views = saved.status === 'fulfilled' ? saved.value : [];
        showViews(saved.status === 'rejected' ? saved.reason : null);
        apply();
    }

    /** Known layers in the remembered order, new ones after them. */
    function adopt(list) {
        const known = list.filter((l) => available.some((a) => a.id === l.id));
        state.layers = [...known, ...available.filter((a) => !known.some((l) => l.id === a.id)).map((a) => ({ id: a.id, on: false, opacity: 0.7 }))];
    }

    // ---- Layers ---------------------------------------------------------------------------------------------

    function make(a) {
        const options = { pane: 'studioPane', attribution: escape(a.attribution), maxZoom: 22, opacity: 0.7 };
        return a.type === 'wms' ? L.tileLayer.wms(a.url, { ...options, layers: a.wmsLayers, format: 'image/png', transparent: true, version: '1.1.1' }) : L.tileLayer(a.url, { ...options, maxNativeZoom: a.maxZoom });
    }

    function apply() {
        state.layers.forEach((l, i) => {
            const a = available.find((x) => x.id === l.id);
            if (!a) {
                return;
            }
            if (l.on && !tiles.has(l.id)) {
                const layer = make(a);
                let failed = 0;
                layer.on('tileerror', () => {
                    failed += 1;
                    if (failed === 6) {
                        showToast({ type: 'warning', key: `layer-${l.id}`, title: `${a.name} is not loading completely`, message: 'Its provider does not answer for this place or zoom level. The other layers are not affected.' });
                    }
                });
                tiles.set(l.id, layer);
            }
            const layer = tiles.get(l.id);
            if (l.on) {
                layer.addTo(map).setOpacity(l.opacity).setZIndex(state.layers.length - i);
            } else {
                layer?.remove();
            }
        });
        for (const [name, layer] of Object.entries(marks)) {
            if (state[name] !== map.hasLayer(layer)) {
                state[name] ? layer.addTo(map) : layer.remove();
            }
        }
        north.hidden = !state.north;
        map.getPane('overlayPane').style.opacity = state.data;
        showLayers();
        showMarks();
        showLegend();
        remember();
    }

    function showLayers() {
        if (!available.length) {
            return;
        }
        layerList.replaceChildren(...state.layers.map((l, i) => {
            const a = available.find((x) => x.id === l.id);
            const li = el('li');
            const on = field({ name: `layer-${l.id}`, label: a.name, type: 'switch', value: l.on, hint: `${a.description}. ${a.attribution}.` });
            on.input.addEventListener('change', () => { l.on = on.input.checked; apply(); refocus(`layer-${l.id}`); });
            li.append(on);
            if (l.on) {
                const row = el('div', 'studio-row');
                const range = el('input', 'form-range');
                Object.assign(range, { type: 'range', min: 0.1, max: 1, step: 0.05, value: l.opacity });
                range.setAttribute('aria-label', `Strength of ${a.name}`);
                range.addEventListener('input', () => { l.opacity = Number(range.value); tiles.get(l.id).setOpacity(l.opacity); remember(); });
                const move = (by) => () => { state.layers.splice(i + by, 0, ...state.layers.splice(i, 1)); apply(); refocus(`layer-${l.id}`); };
                const up = iconButton('bi-arrow-up', `Move ${a.name} up`, move(-1));
                const down = iconButton('bi-arrow-down', `Move ${a.name} down`, move(1));
                up.disabled = i === 0;
                down.disabled = i === state.layers.length - 1;
                row.append(range, up, down);
                li.append(row);
            }
            return li;
        }));
    }

    const refocus = (name) => layerList.querySelector(`[name="${name}"]`)?.focus();

    function showMarks() {
        if (marksBox.childElementCount) {
            ['grid', 'north', 'legend', 'heat'].forEach((n) => { marksBox.querySelector(`[name="${n}"]`).checked = state[n]; });
            marksBox.querySelector('[name="data"]').value = state.data;
            return;
        }
        for (const [name, label, hint] of [['grid', 'Coordinate grid'], ['north', 'North arrow'], ['legend', 'Legend'], ['heat', 'Density of my lands', 'Shows where your lands are close together. It says nothing about the land itself.']]) {
            const f = field({ name, label, type: 'switch', value: state[name], hint });
            f.input.addEventListener('change', () => { state[name] = f.input.checked; apply(); });
            marksBox.append(f);
        }
        const data = field({ name: 'data', label: 'Strength of my files on the map', type: 'range', value: state.data, min: 0.1, max: 1, step: 0.05 });
        data.input.value = state.data;
        data.input.addEventListener('input', () => { state.data = Number(data.input.value); map.getPane('overlayPane').style.opacity = state.data; remember(); });
        marksBox.append(data);
    }

    function showLegend() {
        const on = state.layers.filter((l) => l.on).map((l) => available.find((a) => a.id === l.id)).filter(Boolean);
        legend.hidden = !state.legend;
        const list = el('ul');
        const row = (mark, text) => {
            const li = el('li');
            li.append(mark, el('span', '', text));
            list.append(li);
        };
        row(el('i', 'lg-area'), 'Boundary of a land in your files');
        row(el('i', 'lg-line'), 'Route in your files');
        if (notes.length) {
            row(icon('bi-geo-alt-fill'), 'Your note');
        }
        if (state.heat) {
            row(el('i', 'lg-heat'), 'Few to many lands');
        }
        on.forEach((a) => row(icon('bi-layers'), `${a.name}: ${a.description}`));
        legend.replaceChildren(el('strong', '', 'Legend'), list);
    }

    // ---- Views ------------------------------------------------------------------------------------------------

    function showViews(error = null) {
        const list = el('ul', 'studio-list');
        list.append(...views.map((v) => {
            const li = el('li');
            const open = el('button', 'link-row');
            open.type = 'button';
            open.append(el('strong', '', v.name), el('small', '', formatDate(v.createdAt)));
            open.addEventListener('click', () => {
                const { base, ...rest } = v.layers ?? {};
                state = { ...state, grid: false, heat: false, north: false, legend: false, data: 1, ...rest };
                adopt(rest.layers ?? []);
                if (base) {
                    view.setBaseMap(base);
                }
                map.setView([v.latitude, v.longitude], v.zoom);
                apply();
                getOut();
            });
            li.append(open, iconButton('bi-trash', `Delete the view ${v.name}`, () => confirmAction({ title: 'Delete this view?', text: `“${v.name}” is removed. The map data is not affected.`, action: 'Delete view',
                onConfirm: async () => { views = await deleteView(v.id); showViews(); } }), { danger: true }));
            return li;
        }));
        viewsBox.replaceChildren(...(error ? [failure('The saved views could not be loaded.', error)] : []), views.length ? list : el('p', 'studio-hint', 'A view keeps the place, the map and the layers.'),
            button('Save this view', 'btn-secondary', 'bi-bookmark-plus', () => openForm({ title: 'Save this view', fields: [{ name: 'name', label: 'Name', required: true, maxlength: 120 }], onSubmit: async ({ name }) => {
                const c = map.getCenter().wrap();
                views = await saveView({ name, latitude: c.lat, longitude: c.lng, zoom: map.getZoom(), layers: { ...state, base: view.baseMap() } });
                showViews();
            } })));
    }

    // ---- Notes --------------------------------------------------------------------------------------------------

    async function loadNotes() {
        try {
            notes = await fetchAnnotations();
            showNotes();
        } catch (error) {
            notesBox.replaceChildren(failure('Your notes could not be loaded.', error, loadNotes));
        }
    }

    function noteLayer(n) {
        const symbol = SYMBOLS.find(([id]) => id === n.icon)?.[2] ?? 'bi-geo-alt-fill';
        const layer = L.geoJSON({ type: 'Feature', properties: {}, geometry: n.geometry }, {
            style: { color: n.colour, weight: 3, fillOpacity: 0.12, dashArray: '2 7', lineCap: 'round' },
            pointToLayer: (_, at) => {
                const pin = el('span', 'note-pin');
                pin.style.setProperty('--c', n.colour);
                pin.append(icon(symbol));
                return L.marker(at, { icon: L.divIcon({ className: 'note-icon', html: pin, iconSize: [30, 30], iconAnchor: [15, 15] }), alt: n.title, title: n.title });
            },
        });
        const words = el('div', 'note-popup');
        words.append(el('strong', '', n.title), ...(n.note ? [el('p', '', n.note)] : []), el('small', '', `Your note, ${formatDate(n.createdAt)}`));
        return layer.bindPopup(words, { maxWidth: 260 });
    }

    function showNotes() {
        notesLayer.clearLayers();
        const list = el('ul', 'studio-list');
        list.append(...notes.map((n) => {
            const layer = noteLayer(n).addTo(notesLayer);
            const li = el('li');
            const go = el('button', 'link-row');
            go.type = 'button';
            const dot = icon(SYMBOLS.find(([id]) => id === n.icon)?.[2] ?? 'bi-geo-alt-fill');
            dot.style.color = n.colour;
            const words = el('span');
            words.append(el('strong', '', n.title), ...(n.note ? [el('small', '', n.note.length > 70 ? `${n.note.slice(0, 70)}…` : n.note)] : []));
            go.append(dot, words);
            go.addEventListener('click', () => { getOut(); map.fitBounds(layer.getBounds(), { maxZoom: 18, padding: [80, 80] }); layer.openPopup(); });
            li.append(go, iconButton('bi-pencil', `Edit the note ${n.title}`, () => edit(n)), iconButton('bi-trash', `Delete the note ${n.title}`, () => confirmAction({ title: 'Delete this note?', text: `“${n.title}” is removed from your map.`, action: 'Delete note',
                onConfirm: async () => { await deleteAnnotation(n.id); notes = notes.filter((x) => x !== n); showNotes(); } }), { danger: true }));
            return li;
        }));
        const add = el('div', 'button-row');
        add.append(button('Place', 'btn-secondary btn-sm', 'bi-geo-alt', () => place('point')), button('Line', 'btn-secondary btn-sm', 'bi-slash-lg', () => place('line')), button('Area', 'btn-secondary btn-sm', 'bi-pentagon', () => place('area')));
        notesBox.replaceChildren(notes.length ? list : el('p', 'studio-hint', 'Mark a place, a line or an area and write something about it. Only you see your notes.'), add);
        showLegend();
    }

    async function place(kind) {
        getOut();
        const points = await draw(map, kind);
        if (points) {
            edit({ geometry: kind === 'point' ? { type: 'Point', coordinates: points[0] } : kind === 'line' ? lineString(points) : polygon(points), title: '', note: '', icon: 'pin', colour: COLOURS[0][0] });
        }
    }

    function edit(n) {
        let colour = n.colour;
        const swatches = el('div', 'field');
        swatches.append(el('span', 'form-label d-block', 'Colour'), choices('Colour', COLOURS, COLOURS.some(([c]) => c === colour) ? colour : COLOURS[0][0], (c) => { colour = c; }));
        openForm({ title: n.id ? 'Edit the note' : 'New note', fields: [{ name: 'title', label: 'Title', value: n.title, required: true, maxlength: 200 }, { name: 'note', label: 'Text (optional)', type: 'textarea', value: n.note ?? '', rows: 3, maxlength: 2000 },
            ...(n.geometry.type === 'Point' ? [{ name: 'icon', label: 'Symbol', type: 'select', value: n.icon, options: SYMBOLS.map(([id, text]) => [id, text]) }] : []), swatches],
        onSubmit: ({ title, note, icon: symbol }) => saveAnnotation({ id: n.id ?? null, title, note: note || null, icon: symbol ?? n.icon, colour, geometry: n.geometry }) }).then((saved) => {
            if (saved) {
                notes = n.id ? notes.map((x) => (x.id === saved.id ? saved : x)) : [saved, ...notes];
                showNotes();
            }
        });
    }

    // ---- A new land ------------------------------------------------------------------------------------------------

    async function newLand() {
        getOut();
        const points = await draw(map, 'area', { text: 'Click the corners of the new land' });
        if (!points) {
            return;
        }
        const saved = await openForm({ title: 'Save the new land', submit: 'Save land', text: 'You drew this boundary on a map or satellite picture. It is not a survey.',
            fields: [{ name: 'name', label: 'Name', required: true, maxlength: 150 }, { name: 'description', label: 'Description (optional)', type: 'textarea', rows: 2, maxlength: 2000 }],
            onSubmit: ({ name, description }) => saveAsFile({ name, origin: 'Drawn on the map', areas: [{ name, description: description || null, geometry: polygon(points) }] }) });
        if (saved) {
            onNewFile(saved);
        }
    }

    const escape = (text) => { const span = el('span', '', text); return span.innerHTML; };

    return Object.freeze({ start, stop: cancelDrawing, redraw: () => map.hasLayer(marks.heat) && marks.heat._draw() });
}
