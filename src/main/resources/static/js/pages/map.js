/**
 * The map viewer: one map, the files and land records beside it, and the details of what is selected.
 *
 * Files and their visibility come from the server, so a refresh shows the same map. The base map is
 * remembered by this browser, the position and the selection by this tab. If one part fails, its error is
 * shown and the other parts keep working.
 */
import { downloadUrl, fetchBoundary, fetchFiles, fetchHealth, fetchLand, fetchLands, fetchOutlines, landFileUrl } from '../core/api.js';
import { saveFile } from '../core/download.js';
import { decimal, formatAcres, formatHectares, formatLatLng, formatMetres, integer, landName } from '../core/format.js';
import { arrive, prefersReducedMotion } from '../core/motion.js';
import { parcelPreview } from '../core/parcel-preview.js';

import { createTabs } from '../core/tabs.js';
import { button, copyText, describeError, displayFileName, el, icon, installGlobalErrorReporting, showToast } from '../core/ui.js';
import { createDeleteDialog } from '../files/delete-dialog.js';
import { createFileList } from '../files/file-list.js';
import { createUploader } from '../files/uploader.js';
import { describePlacemark } from '../map/locations.js';
import { createLayerManager } from '../map/layers.js';
import { createMapTools, fit } from '../map/map-tools.js';
import { createMapView } from '../map/map-view.js';
import { createSearch } from '../map/search.js';
import { createSheet } from '../map/sheet.js';
import { createStudio } from '../map/studio.js';
import { bindStyleForm, loadStyle } from '../map/style-settings.js';

installGlobalErrorReporting();

const byId = (id) => document.getElementById(id);
const SHEET = window.matchMedia('(max-width: 575.98px), (max-width: 899.98px) and (orientation: portrait)');
const NARROW = window.matchMedia('(max-width: 1179.98px)'); // both side panels do not fit beside each other
const VIEW_KEY = 'kmlmap.view';
const POINTS_LISTED = 100;

const viewer = byId('main');
const side = byId('side');
const panel = byId('selection');

let currentStyle = loadStyle();
let lands = [];
let outlines = new Map();       // land id -> outline
let selection = null;           // { state, feature, land }
let sideOpen = !(NARROW.matches && window.innerHeight < 500);
let restoring = null;
let lastRestore = 0;

const view = startMap();
const layers = view && startLayers();
const pointMark = view && window.L.layerGroup().addTo(view.map);
const askDelete = createDeleteDialog(byId('delete-dialog'));
const sideSheet = createSheet(side, byId('side-handle'), { active: () => SHEET.matches, peek: () => 104, onHeight: applyLayout });
const panelSheet = createSheet(panel, byId('selection-handle'), { active: () => SHEET.matches, peek: () => 190, onHeight: applyLayout });
const tabs = createTabs(side.querySelector('[role="tablist"]'), (tab) => {
    if (tab === 'tab-tools') {
        studio?.start();
    }
    if (SHEET.matches && sideSheet.step() === 'peek') {
        sideSheet.go('half');
    }
});
const fileList = createFileList({
    list: byId('file-list'), empty: byId('files-empty'), loading: byId('files-loading'), error: byId('files-error'),
    noMatch: byId('files-no-match'), count: byId('files-count'),
}, {
    previewOf: filePicture, setVisible, zoomTo: zoomToFile, retry: (id) => layers.retry(id), reload: restore,
    askDelete: (meta, trigger) => askDelete(meta, lands.filter((l) => l.fileId === meta.id).length, trigger, () => deleteFile(meta)),
    pick: (state, feature) => focusFeature(state.id, feature.index),
});
const tools = view && createMapTools(view, {
    getAllBounds: () => layers.visibleBounds(),
    getSelectionBounds: selectionBounds,
    getPadding: padding,
    onMessage: showToast,
});

const studio = view && createStudio(view, {
    box: byId('studio'), viewer, getOut: lowerSheet,
    landPoints: () => lands.map((l) => [(l.bounds.south + l.bounds.north) / 2, (l.bounds.west + l.bounds.east) / 2]),
    onNewFile: async (saved) => {
        await layers.add(saved).catch((error) => console.warn('The file was saved but could not be drawn.', error));
        await loadLands();
        const land = lands.find((l) => l.fileId === saved.id);
        if (land) {
            focusFeature(land.fileId, land.featureIndex);
        }
    },
});

setUpPanels();
setUpSearch();
setUpUpload();
setUpStyle();
watchServer();
if (view) {
    rememberView();
    start();
}

// ---- Start and refresh ------------------------------------------------------------------------

async function start() {
    const remembered = readView();
    if (remembered) {
        view.map.setView([remembered.lat, remembered.lng], remembered.zoom, { animate: false });
    }
    const wantedFile = new URLSearchParams(window.location.search).get('file');
    const [list] = await Promise.all([restore(), loadLands()]);
    if (!list) {
        return;
    }
    const wantedLand = Number(new URLSearchParams(window.location.hash.slice(1)).get('land')) || null;
    const land = lands.find((l) => l.id === wantedLand);
    if (land) {
        const same = remembered?.selected?.fileId === land.fileId && remembered.selected.index === land.featureIndex;
        focusFeature(land.fileId, land.featureIndex, { move: !same });
    } else if (wantedFile && layers.has(wantedFile)) {
        zoomToFile(wantedFile);
    } else if (remembered?.selected && layers.has(remembered.selected.fileId)) {
        focusFeature(remembered.selected.fileId, remembered.selected.index, { move: false });
    } else if (!remembered) {
        fit(view.map, boundsOfFiles(list.filter((meta) => meta.visible)), { padding: padding(), maxZoom: 17 });
    }
}

/** Reads the saved files and draws the visible ones; files already on the map are kept. */
function restore() {
    if (!layers || restoring) {
        return restoring;
    }
    lastRestore = Date.now();
    restoring = fetchFiles().then((list) => {
        layers.sync(list);
        return list;
    }).catch((error) => {
        console.error('The saved KML files could not be loaded.', error);
        fileList.showLoadError(error);
        return null;
    }).finally(() => {
        restoring = null;
    });
    return restoring;
}

async function loadLands() {
    try {
        lands = await fetchLands();
        byId('lands-message').textContent = lands.length ? '' : 'Every polygon in your files becomes a land record with its area and perimeter. There are none yet.';
        renderLands();
        outlines = new Map((await fetchOutlines()).map((o) => [o.id, o]));
        renderLands();
        studio?.redraw();
        fileList.refresh();
    } catch (error) {
        console.error('The land records could not be loaded.', error);
        const retry = button('Try again', 'btn-secondary btn-sm mt-2', null, loadLands);
        byId('lands-message').replaceChildren(`The land records could not be loaded. ${describeError(error)} `, retry);
    }
}

/** The outlines of a file over imagery; `key` changes when the picture has to be made again. */
function filePicture(meta) {
    const own = lands.filter((l) => l.fileId === meta.id).map((l) => outlines.get(l.id)).filter((o) => o?.coordinates);
    return {
        key: own.map((o) => `${o.id}:${o.netArea}`).join() || 'none',
        make: () => parcelPreview({ polygons: own.map((o) => o.coordinates), bounds: meta.bounds, iconName: own.length ? null : meta.lineCount ? 'bi-bezier2' : 'bi-geo-alt-fill' }, { width: 48, height: 48 }),
    };
}

function renderLands() {
    const text = byId('lands-filter').value.trim().toLowerCase();
    const shown = lands.filter((l) => `${landName(l)} ${l.reference} ${l.fileName}`.toLowerCase().includes(text));
    byId('lands-count').textContent = integer(lands.length);
    byId('lands-tools').hidden = lands.length === 0;
    if (lands.length) {
        byId('lands-message').textContent = shown.length ? '' : 'No land record matches.';
    }
    byId('lands-message').hidden = !byId('lands-message').textContent;
    byId('land-list').replaceChildren(...shown.map((land) => {
        const row = el('button', 'land-row');
        row.type = 'button';
        row.dataset.key = `${land.fileId}/${land.featureIndex}`;
        const words = el('span');
        words.append(el('span', 'land-row-name', landName(land)), el('span', 'land-row-meta', `${formatAcres(land.netArea)}, ${displayFileName(land.fileName)}`));
        const outline = outlines.get(land.id);
        row.append(parcelPreview({ polygons: outline?.coordinates ? [outline.coordinates] : [], bounds: land.bounds }, { width: 56, height: 42 }), words);
        row.addEventListener('click', () => focusFeature(land.fileId, land.featureIndex));
        const li = el('li');
        li.append(row);
        return li;
    }));
    markRows();
}

// ---- The map and its files --------------------------------------------------------------------

function startMap() {
    try {
        return createMapView(byId('map'), {
            fullscreenElement: viewer, styleSlot: byId('style-slot'), fullscreenSlot: byId('fullscreen-slot'),
            onTileError: (layerName, { allFailed, reason }) => showToast({
                type: 'warning', key: 'tile-error', delayMs: 10_000,
                title: allFailed ? `The ${layerName} map is not available` : 'Some map tiles are missing',
                message: reason ?? (allFailed ? 'Its provider does not answer. Your files stay on the map; choose another map type to continue.'
                    : 'Check the internet connection. Your files are not affected.'),
            }),
        });
    } catch (error) {
        console.error('The map could not be started.', error);
        const box = el('div', 'map-failed');
        const inner = el('div', 'empty');
        inner.setAttribute('role', 'alert');
        inner.append(el('h2', '', 'The map could not start'), el('p', '', describeError(error)), button('Reload the page', 'btn-primary', null, () => window.location.reload()));
        box.append(inner);
        viewer.append(box);
        return null;
    }
}

function styled() {
    return { ...currentStyle, onImagery: view.map.getContainer().classList.contains('app-on-imagery') };
}

function startLayers() {
    const manager = createLayerManager(view.map, {
        getStyle: styled,
        onChange: () => {
            fileList.render(manager.all());
            byId('files-tools').hidden = manager.all().length === 0;
            byId('files-filter').parentElement.hidden = manager.all().length < 7; // a short list needs no filter
            markRows();
            if (selection && (!manager.has(selection.state.id) || !selection.state.meta.visible || selection.state.status !== 'ready')) {
                clearSelection();
            }
        },
        onSelect: (state, feature) => tools.isMeasuring() || select(state, feature),
        onLoadError: () => showToast({ type: 'error', title: 'A file could not be drawn', message: 'The reason is shown beside the file. The other files are not affected.', key: 'load-error' }),
    });
    view.map.on('basemapchange', () => manager.restyle(styled()));
    return manager;
}

function boundsOfFiles(metas) {
    const bounds = window.L.latLngBounds([]);
    for (const { bounds: b } of metas) {
        if (b && [b.west, b.south, b.east, b.north].every(Number.isFinite)) {
            bounds.extend([[b.south, b.west], [b.north, b.east]]);
        }
    }
    return bounds.isValid() ? bounds : null;
}

function zoomToFile(id) {
    const state = layers.get(id);
    const bounds = state?.layer?.bounds ?? (state ? boundsOfFiles([state.meta]) : null);
    if (!bounds) {
        showToast({ type: 'info', title: 'Nothing to zoom to', message: 'This file has no shapes or points with coordinates.', key: 'zoom' });
        return;
    }
    if (!state.meta.visible) {
        setVisible(id, true);
    }
    lowerSheet();
    fit(view.map, bounds, { padding: padding() });
}

async function setVisible(id, visible) {
    try {
        await layers.setVisible(id, visible);
    } catch (error) {
        showToast({ type: 'error', title: visible ? 'The file could not be shown' : 'The file could not be hidden', message: describeError(error), key: 'visible', replace: true });
    }
}

async function deleteFile(meta) {
    await layers.remove(meta.id);
    await loadLands();
    showToast({ type: 'success', title: 'File deleted', message: displayFileName(meta.originalFileName), key: 'delete', replace: true });
}

// ---- Selection --------------------------------------------------------------------------------

/** Shows a placemark: makes its file visible if needed, waits until it is drawn, zooms and selects it. */
async function focusFeature(fileId, index, { move = true } = {}) {
    try {
        const state = await layers.ensureShown(fileId);
        const feature = state.parsed.features[index];
        if (!feature) {
            throw new Error('It is no longer in the file.');
        }
        if (!move || feature.kind === 'NONE') {
            select(state, feature);
            return;
        }
        state.layer.reveal(index, () => {
            select(state, feature, { adjustView: false }); // Leaflet ignores a zoom that starts during another one
            fit(view.map, selectionBounds(), { padding: padding() });
        });
    } catch (error) {
        if (error?.name !== 'AbortError') {
            showToast({ type: 'error', title: 'The placemark could not be shown', message: describeError(error), key: 'focus', replace: true });
        }
    }
}

function selectionBounds() {
    const layer = selection?.state.layer?.layerOf(selection.feature.index);
    if (!layer) {
        return null;
    }
    const bounds = layer.getBounds ? layer.getBounds() : window.L.latLngBounds([layer.getLatLng(), layer.getLatLng()]);
    return bounds.isValid() ? bounds : null;
}

function select(state, feature, { adjustView = true } = {}) {
    if (selection && selection.state !== state) {
        selection.state.layer?.clearHighlight();
    }
    state.layer?.highlight(feature.index);
    pointMark.clearLayers();
    const land = lands.find((l) => l.fileId === state.id && l.featureIndex === feature.index) ?? null;
    selection = { state, feature, land };
    history.replaceState(null, '', land ? `#land=${land.id}` : window.location.pathname);
    if (NARROW.matches && !SHEET.matches) {
        sideOpen = false; // both panels do not fit
    }
    byId('sel-title').textContent = land ? landName(land) : feature.name ?? 'Unnamed placemark';
    byId('sel-sub').textContent = land ? `${land.reference}, ${displayFileName(state.meta.originalFileName)}` : displayFileName(state.meta.originalFileName);
    byId('sel-zoom').hidden = feature.kind === 'NONE';
    byId('sel-content').scrollTop = 0;
    if (land) {
        showLand(land);
    } else {
        byId('sel-content').replaceChildren(describePlacemark(state, feature, selectionBounds()?.getCenter() ?? null, view.map));
    }
    render();
    if (SHEET.matches) {
        panelSheet.go('half');
        if (adjustView) {
            keepInView();
        }
    }
    markRows();
    saveView();
    byId('announcer').textContent = `Selected: ${byId('sel-title').textContent}`;
}

/** On phones the chosen shape stays visible above the sheet. */
function keepInView() {
    const bounds = selectionBounds();
    const free = padding();
    const map = view.map;
    if (!bounds) {
        return;
    }
    const size = map.getSize();
    const area = window.L.latLngBounds(map.containerPointToLatLng(free.paddingTopLeft),
        map.containerPointToLatLng([size.x - free.paddingBottomRight[0], size.y - free.paddingBottomRight[1]]));
    if (!area.contains(bounds)) {
        fit(map, bounds, { padding: free, maxZoom: Math.max(map.getZoom(), 3) });
    }
}

async function showLand(land) {
    const content = byId('sel-content');
    const wait = el('div', 'sel-body late');
    wait.setAttribute('role', 'status');
    wait.setAttribute('aria-label', 'Loading the land record');
    for (const height of [34, 20, 48, 120]) {
        const line = el('span', 'skeleton mb-3');
        line.style.height = `${height}px`;
        wait.append(line);
    }
    content.replaceChildren(wait);
    try {
        const [detail, rings] = await Promise.all([fetchLand(land.id), fetchBoundary(land.id)]);
        if (selection?.land?.id === land.id) {
            byId('sel-title').textContent = detail.edit?.details?.name ?? landName(land);
            content.replaceChildren(landArea(detail), landActions(land, detail), landBody(land, detail, rings));
            arrive(content.children, { step: 60 });
        }
    } catch (error) {
        if (selection?.land?.id === land.id) {
            const box = el('div', 'sel-body');
            const problem = el('div', 'notice is-error');
            problem.setAttribute('role', 'alert');
            problem.append(`The land record could not be loaded. ${describeError(error)}`);
            box.append(problem, button('Try again', 'btn-secondary btn-sm mt-3', null, () => showLand(land)));
            content.replaceChildren(box);
        }
    }
}

function landArea(detail) {
    const box = el('div', 'sel-hero');
    box.append(el('div', 'sel-area', formatAcres(detail.measurements.netArea.squareMetres)),
        el('p', '', detail.edit?.geometryEdited ? `Total area, boundary edited, version ${detail.edit.version}` : 'Total area'));
    return box;
}

function landActions(land, detail) {
    const box = el('div', 'sel-actions');
    const link = (text, href, className) => {
        const a = el('a', `btn ${className}`, text);
        a.href = href;
        return a;
    };
    const drop = el('div', 'dropdown');
    const toggle = el('button', 'btn btn-secondary w-100', 'Export');
    toggle.type = 'button';
    toggle.dataset.bsToggle = 'dropdown';
    toggle.dataset.bsConfig = '{"popperConfig":{"strategy":"fixed"}}';
    toggle.setAttribute('aria-expanded', 'false');
    toggle.append(icon('bi-chevron-down'));
    const list = el('ul', 'dropdown-menu dropdown-menu-end');
    const file = detail.kml.fileName.replace(/\.kml$/i, '');
    for (const [iconName, text, url, name] of [
        ['bi-file-earmark-pdf', 'PDF report', 'report.pdf', `${land.reference}-report.pdf`],
        ['bi-filetype-csv', 'Boundary points (CSV)', 'boundary.csv', `${land.reference}-boundary.csv`],
        ['bi-filetype-json', 'GeoJSON', 'download/geojson', `${land.reference}.geojson`],
        ['bi-file-earmark-code', 'Updated KML', 'download/updated-kml', `${file}-updated.kml`]]) {
        const item = el('button', 'dropdown-item');
        item.type = 'button';
        item.append(icon(iconName), text);
        item.addEventListener('click', () => saveFile(landFileUrl(land.id, url), name, toggle));
        const li = el('li');
        li.append(item);
        list.append(li);
    }
    const original = el('a', 'dropdown-item');
    original.href = downloadUrl(land.fileId);
    original.setAttribute('download', '');
    original.append(icon('bi-download'), 'Original KML');
    const li = el('li');
    li.append(original);
    list.append(li);
    drop.append(toggle, list);
    box.append(link('Edit boundary', `land-edit.html#land=${land.id}&mode=boundary`, 'btn-primary'),
        link('Full analysis', `land.html#land=${land.id}`, 'btn-secondary'), link('Land intelligence', `intel.html#land=${land.id}`, 'btn-secondary'), drop);
    return box;
}

function landBody(land, detail, rings) {
    const m = detail.measurements;
    const box = el('div', 'sel-body');
    const list = el('dl', 'tiles');
    const tile = (label, value, className = '', extra = null) => {
        const box = el('div', className);
        const dd = el('dd', '', value);
        if (extra) {
            dd.append(extra);
        }
        box.append(el('dt', '', label), dd);
        list.append(box);
    };
    const centre = formatLatLng(m.centroidLatitude, m.centroidLongitude);
    const copy = el('button', 'link-btn', 'Copy');
    copy.type = 'button';
    copy.addEventListener('click', () => copyText(centre, copy));
    tile('Hectares', formatHectares(m.netArea.squareMetres).replace(' ha', ''));
    tile('Perches', decimal(m.netArea.perches));
    tile('Perimeter', formatMetres(m.outerPerimeter));
    tile('Boundary points', integer(detail.kml.pointCount));
    tile('Centre (latitude, longitude)', centre, 'is-wide', copy);
    box.append(list);
    for (const warning of detail.warnings) {
        box.append(el('div', 'notice is-warning mt-3', warning));
    }

    box.append(el('h3', '', 'Boundary coordinates'));
    const table = el('table', 'table point-rows');
    const head = el('tr');
    head.append(el('th', '', 'Point'), el('th', 'n', 'Latitude'), el('th', 'n', 'Longitude'));
    [...head.children].forEach((th) => { th.scope = 'col'; });
    const thead = el('thead');
    thead.append(head);
    const tbody = el('tbody');
    let listed = 0;
    for (const ring of rings) {
        for (const point of ring.points) {
            if (listed >= POINTS_LISTED) {
                break;
            }
            listed += 1;
            const tr = el('tr', 'point-row');
            tr.tabIndex = 0;
            tr.append(el('td', '', String(point.number)), el('td', 'n', Number(point.latitude).toFixed(6)), el('td', 'n', Number(point.longitude).toFixed(6)));
            const mark = () => markPoint(point, tr);
            tr.addEventListener('mouseenter', mark);
            tr.addEventListener('focus', mark);
            tr.addEventListener('click', () => { mark(); view.map.panTo([point.latitude, point.longitude], { animate: !prefersReducedMotion() }); });
            tbody.append(tr);
        }
    }
    table.append(thead, tbody);
    tbody.addEventListener('mouseleave', () => markPoint(null));
    box.append(table);
    const total = rings.reduce((n, ring) => n + ring.points.length, 0);
    if (total > listed) {
        const all = el('a', '', `See all ${integer(total)} points`);
        all.href = `land.html#land=${land.id}&section=boundary`;
        box.append(all);
    }
    box.append(el('p', 'sel-note', 'Calculated from map data. This does not replace a licensed survey.'));
    return box;
}

function markPoint(point, row = null) {
    pointMark.clearLayers();
    panel.querySelectorAll('.point-row.is-current').forEach((r) => r.classList.remove('is-current'));
    if (point) {
        row.classList.add('is-current');
        pointMark.addLayer(window.L.circleMarker([point.latitude, point.longitude], { pane: 'selectionPane', radius: 8, color: '#ffffff', weight: 3, fillColor: '#234b36', fillOpacity: 1, interactive: false }));
        pointMark.addLayer(window.L.tooltip({ permanent: true, direction: 'top', offset: [0, -8], className: 'app-measure-label' })
            .setLatLng([point.latitude, point.longitude]).setContent(`Point ${point.number}`));
    }
}

function clearSelection() {
    if (!selection) {
        return;
    }
    selection.state.layer?.clearHighlight();
    selection = null;
    pointMark.clearLayers();
    history.replaceState(null, '', window.location.pathname);
    render();
    markRows();
    saveView();
}

/** The rows of the selected placemark in both lists. */
function markRows() {
    const key = selection && `${selection.state.id}/${selection.feature.index}`;
    fileList?.mark(selection?.state.id ?? null, selection?.feature.index);
    for (const row of byId('land-list').querySelectorAll('.land-row')) {
        const on = row.dataset.key === key;
        row.setAttribute('aria-current', String(on));
        if (on && !byId('pane-lands').hidden && side.contains(row)) {
            row.scrollIntoView({ block: 'nearest' });
        }
    }
}

// ---- Panels -----------------------------------------------------------------------------------

function setUpPanels() {
    byId('panel-close').addEventListener('click', () => { sideOpen = false; render(); byId('panel-open').focus(); });
    byId('panel-open').addEventListener('click', () => { sideOpen = true; render(); byId('panel-close').focus(); });
    byId('sel-close').addEventListener('click', () => {
        const key = selection && `${selection.state.id}/${selection.feature.index}`;
        clearSelection();
        (byId('land-list').querySelector(`[data-key="${CSS.escape(key ?? '')}"]`)?.checkVisibility?.()
            ? byId('land-list').querySelector(`[data-key="${CSS.escape(key)}"]`) : byId('map')).focus({ preventScroll: true });
    });
    panel.addEventListener('keydown', (event) => event.key === 'Escape' && !event.defaultPrevented && !panel.querySelector('.dropdown-menu.show') && byId('sel-close').click());
    byId('sel-zoom').addEventListener('click', () => fit(view.map, selectionBounds(), { padding: padding() }));
    byId('files-filter').addEventListener('input', (event) => fileList.filter(event.target.value));
    byId('lands-filter').addEventListener('input', renderLands);
    byId('show-all').addEventListener('click', () => layers.all().forEach((s) => setVisible(s.id, true)));
    byId('hide-all').addEventListener('click', () => layers.all().forEach((s) => setVisible(s.id, false)));
    byId('zoom-all').addEventListener('click', () => { lowerSheet(); tools.fitBoundary(); });
    for (const query of [SHEET, NARROW]) {
        query.addEventListener('change', () => { sideSheet.layout(); panelSheet.layout(); render(); });
    }
    window.addEventListener('resize', () => { sideSheet.layout(); panelSheet.layout(); });
    document.addEventListener('visibilitychange', () => {
        if (!document.hidden && Date.now() - lastRestore > 30_000) {
            restore(); // files may have changed in another tab
        }
    });
    window.addEventListener('hashchange', () => {
        const id = Number(new URLSearchParams(window.location.hash.slice(1)).get('land'));
        const land = lands.find((l) => l.id === id);
        if (land && land.id !== selection?.land?.id) {
            focusFeature(land.fileId, land.featureIndex);
        }
    });
    if (new URLSearchParams(window.location.search).get('panel') === 'lands') {
        tabs.select('tab-lands', { silent: true });
    }
    sideSheet.layout();
    panelSheet.layout();
    render();
}

/** Opens and closes the panels and keeps the map's own controls clear of them. */
function render() {
    const sheet = SHEET.matches;
    const showPanel = Boolean(selection) && (sheet || !NARROW.matches || !sideOpen);
    const showSide = sheet ? !selection : sideOpen;
    side.classList.toggle('is-closed', !showSide);
    panel.classList.toggle('is-closed', !showPanel);
    byId('panel-open').hidden = sheet || showSide;
    applyLayout();
}

function applyLayout() {
    if (!viewer || !panelSheet) {
        return; // called while the sheets are being made
    }
    const sheet = SHEET.matches;
    viewer.classList.toggle('is-covered', sheet && (selection ? panelSheet : sideSheet).height() > 260);
    const open = (box) => !box.classList.contains('is-closed');
    viewer.style.setProperty('--left', `${!sheet && open(side) ? side.offsetLeft + side.offsetWidth : 0}px`);
    viewer.style.setProperty('--right', `${!sheet && open(panel) ? viewer.clientWidth - panel.offsetLeft : 0}px`);
    viewer.style.setProperty('--bottom', `${sheet ? (selection ? panelSheet : sideSheet).height() : 0}px`);
}

/** The part of the map that the bar and the panels leave free. */
function padding() {
    const px = (name) => parseFloat(viewer.style.getPropertyValue(name)) || 0;
    const top = byId('viewer-bar').offsetHeight + 28;
    const bottom = Math.min(px('--bottom'), viewer.clientHeight * 0.55);
    return { paddingTopLeft: [px('--left') + 28, top], paddingBottomRight: [px('--right') + (SHEET.matches ? 28 : 64), bottom + (SHEET.matches ? 104 : 76)] };
}

/** On phones the list goes down so the map can be seen. */
function lowerSheet() {
    if (SHEET.matches && !selection) {
        sideSheet.go('peek');
    }
}

// ---- Search, upload, style --------------------------------------------------------------------

function setUpSearch() {
    createSearch({ form: byId('search-form'), input: byId('search-input'), results: byId('search-results'), clear: byId('search-clear') },
        { getFiles: () => layers?.all().map((s) => s.meta) ?? [], getLands: () => lands },
        ({ type, value }) => {
            if (type === 'coordinates') {
                lowerSheet();
                const at = window.L.latLng(value.lat, value.lng);
                fit(view.map, window.L.latLngBounds([at, at]), { padding: padding() });
                window.L.popup({ autoPan: false }).setLatLng(at).setContent(el('div', 'app-popup-title', formatLatLng(value.lat, value.lng))).openOn(view.map);
            } else if (type === 'file') {
                zoomToFile(value.id);
            } else {
                focusFeature(value.fileId, value.featureIndex);
            }
        });
}

function setUpUpload() {
    const first = { count: 0 };
    createUploader({
        buttons: [byId('upload-button'), byId('empty-upload')], input: byId('file-input'), list: byId('uploads'),
        announcer: byId('announcer'), overlay: byId('drop-overlay'),
    }, {
        reveal: () => {
            byId('upload-box').hidden = false;
            clearSelection();
            sideOpen = true;
            tabs.select('tab-files', { silent: true });
            render();
            if (SHEET.matches) {
                sideSheet.go('half');
            }
            first.count = 0;
        },
        onUploaded: (saved) => layers?.add(saved).catch((error) => console.warn('The file was saved but could not be drawn.', error)),
        onDuplicate: (id) => (layers?.has(id) ? zoomToFile(id) : restore()),
        onFinished: async (saved) => {
            if (saved.length === 0) {
                return;
            }
            await loadLands();
            const found = lands.filter((l) => saved.some((f) => f.id === l.fileId));
            if (found.length === 1) {
                focusFeature(found[0].fileId, found[0].featureIndex); // straight to the land that was uploaded
            } else {
                fit(view.map, boundsOfFiles(saved), { padding: padding() });
            }
        },
    });
    byId('uploads-close').addEventListener('click', () => { byId('upload-box').hidden = true; });
}

function setUpStyle() {
    bindStyleForm(byId('style-form'), currentStyle, (style) => {
        currentStyle = style;
        layers?.restyle(styled());
        if (style.labels && layers?.all().some((state) => state.layer?.labelsLimited)) {
            showToast({ type: 'info', title: 'Names appear on hover', key: 'labels', message: 'A file with more than 500 placemarks shows a name when the pointer is over a placemark.' });
        }
    });
}

// ---- Remembered position ----------------------------------------------------------------------

function readView() {
    try {
        const saved = JSON.parse(window.sessionStorage.getItem(VIEW_KEY));
        return saved && [saved.lat, saved.lng, saved.zoom].every(Number.isFinite) ? saved : null;
    } catch {
        return null;
    }
}

function saveView() {
    const centre = view.map.getCenter();
    try {
        window.sessionStorage.setItem(VIEW_KEY, JSON.stringify({ lat: centre.lat, lng: centre.lng, zoom: view.map.getZoom(),
            selected: selection ? { fileId: selection.state.id, index: selection.feature.index } : null }));
    } catch { /* storage is switched off: the map starts at the visible files */ }
}

function rememberView() {
    view.map.on('moveend', saveView);
}

/** Tells the person when the server or its database stops answering, and when it is back. */
function watchServer() {
    let healthy = true;
    let timer = 0;
    const check = async () => {
        clearTimeout(timer);
        let ok = false;
        try {
            ok = (await fetchHealth()).status === 'UP';
        } catch { /* reported below */ }
        if (ok !== healthy) {
            healthy = ok;
            showToast(ok ? { type: 'success', title: 'Connected again', key: 'server', replace: true }
                : { type: 'warning', title: 'The server does not answer', key: 'server', replace: true, delayMs: 15_000,
                    message: 'The map stays open, but files cannot be loaded or changed until it is back.' });
        }
        if (!document.hidden) {
            timer = setTimeout(check, ok ? 60_000 : 10_000);
        }
    };
    document.addEventListener('visibilitychange', () => (document.hidden ? clearTimeout(timer) : check()));
    window.addEventListener('online', check);
    timer = setTimeout(check, 30_000);
}
