/**
 * Land analysis: the list of land records, or one record in detail.
 * The address keeps the record and the section: land.html#land=12&section=boundary.
 */
import { ApiError, downloadUrl, fetchBoundary, fetchLand, fetchLands, fetchOutlines, landFileUrl } from '../core/api.js';
import { saveFile } from '../core/download.js';
import { decimal, formatAcres, formatDate, formatMetres, landName } from '../core/format.js';
import { parcelPreview } from '../core/parcel-preview.js';
import { createTabs } from '../core/tabs.js';
import { button, describeError, displayFileName, el, emptyOutline, installGlobalErrorReporting, showToast } from '../core/ui.js';
import { createBoundarySection } from '../land/boundary-section.js';
import { renderKml, renderMeasurements, renderOverview } from '../land/facts-sections.js';
import { createHistorySection } from '../land/history-section.js';
import { createSurroundingsSection } from '../land/surroundings-section.js';
import { flattenRings, outlineSvg } from '../land/to-scale.js';
import { createLandOverlay } from '../map/land-overlay.js';
import { fit } from '../map/map-tools.js';
import { createMapView } from '../map/map-view.js';
import { keepPageScrolling } from '../map/page-scroll.js';

installGlobalErrorReporting();

const byId = (id) => document.getElementById(id);
const SECTIONS = ['overview', 'measurements', 'boundary', 'surroundings', 'kml', 'history'];
/** Names used in links made before the redesign (#land=12&view=details). */
const OLD_VIEWS = { map: 'overview', details: 'overview', report: 'overview' };

let lands = [];
let view = null;
let overlay = null;
let current = null; // { id, detail, boundary, surroundings, history, ... }

const tabs = createTabs(byId('land-tabs'), (id) => openSection(id.slice(2)));
byId('pdf-button').addEventListener('click', (e) => exportFile('report.pdf', 'report.pdf', e.currentTarget, true));
byId('csv-button').addEventListener('click', (e) => exportFile('boundary.csv', 'boundary.csv', e.currentTarget));
for (const item of document.querySelectorAll('[data-export]')) {
    const file = item.dataset.export;
    const name = { 'download/geojson': 'boundary.geojson', 'land.geojson': 'surroundings.geojson', 'download/updated-kml': 'updated.kml' }[file];
    item.addEventListener('click', () => exportFile(file, name, byId('more-button'), file === 'land.geojson'));
}
byId('list-filter').addEventListener('input', renderList);
byId('back-to-list').addEventListener('click', (event) => {
    event.preventDefault();
    window.location.hash = 'all';
});
window.addEventListener('hashchange', route);
start();

async function start() {
    try {
        lands = await fetchLands();
    } catch (error) {
        console.error('The land records could not be loaded.', error);
        fail('The land records could not be loaded', describeError(error), button('Try again', 'btn-primary', null, () => window.location.reload()));
        return;
    }
    route();
}

function readAddress() {
    const params = new URLSearchParams(window.location.hash.slice(1));
    const name = params.get('section') ?? params.get('view') ?? 'overview';
    const section = OLD_VIEWS[name] ?? name;
    return { id: Number(params.get('land')) || null, all: params.has('all'), section: SECTIONS.includes(section) ? section : 'overview', version: Number(params.get('version')) || null };
}

function route() {
    const { id, all, section, version } = readAddress();
    if (id) {
        if (id === current?.id) {
            tabs.select(`t-${section}`, { silent: section === current.section });
        } else {
            openLand(id, section, version);
        }
    } else if (lands.length === 1 && !all) {
        openLand(lands[0].id, section, null); // nothing to choose from
    } else {
        showList();
    }
}

function showOnly(id) {
    for (const part of ['page-loading', 'page-error', 'list-view', 'land-view']) {
        byId(part).hidden = part !== id;
    }
}

function fail(title, text, action) {
    byId('page-error').replaceChildren(el('h1', 'page-title', title), el('p', '', text), action);
    showOnly('page-error');
}

// ---- The list ---------------------------------------------------------------------------------

let outlines = null;

function showList() {
    leave();
    document.title = 'Land Analysis: KML MAP';
    showOnly('list-view');
    byId('list-search').hidden = lands.length < 7;
    renderList();
    if (!outlines) {
        fetchOutlines().then((list) => {
            outlines = new Map(list.map((o) => [o.id, o]));
            renderList();
        }).catch((error) => console.warn('The previews could not be loaded.', error));
    }
}

function renderList() {
    const query = byId('list-filter').value.trim().toLowerCase();
    const shown = lands.filter((l) => `${landName(l)} ${l.reference} ${l.fileName}`.toLowerCase().includes(query));
    byId('records').replaceChildren(...shown.map((land) => {
        const a = el('a', 'record');
        a.href = `#land=${land.id}`;
        const words = el('span', 'record-text');
        words.append(el('strong', '', landName(land)), el('span', 'n', formatAcres(land.netArea)),
            el('small', '', `${land.reference}, ${displayFileName(land.fileName)}${land.geometryEdited ? `, boundary edited, version ${land.version}` : ''}`));
        const photo = el('span', 'record-photo');
        const outline = outlines?.get(land.id);
        if (outline) {
            photo.append(parcelPreview({ polygons: outline.coordinates ? [outline.coordinates] : [], bounds: land.bounds }, { width: 560, height: 250, fill: 0.68 }));
        }
        a.append(photo, words);
        const li = el('li');
        li.append(a);
        return li;
    }));
    const empty = byId('records-empty');
    empty.hidden = shown.length > 0;
    if (lands.length === 0) {
        const link = el('a', 'btn btn-primary', 'Upload KML');
        link.href = 'files.html';
        empty.replaceChildren(emptyOutline(), el('h2', '', 'No land records yet'), el('p', '', 'Upload a KML file with a polygon. Each polygon becomes a land record with its area and perimeter.'), link);
    } else {
        empty.replaceChildren(el('h2', '', 'No land record matches'), button('Show all', 'btn-secondary', null, () => {
            byId('list-filter').value = '';
            renderList();
        }));
    }
}

// ---- One land record --------------------------------------------------------------------------

function leave() {
    current?.history?.remove();
    current = null;
    overlay?.clear();
}

async function openLand(id, section, version) {
    leave();
    if (byId('land-view').hidden) {
        showOnly('page-loading');
    }
    const opening = { id, section };
    current = opening;
    try {
        [opening.detail, opening.boundary] = await Promise.all([fetchLand(id), fetchBoundary(id)]);
    } catch (error) {
        if (current === opening) {
            current = null;
            const link = el('a', 'btn btn-primary', 'See all land records');
            link.href = '#all';
            const gone = error instanceof ApiError && error.status === 404;
            fail(gone ? 'This land record does not exist' : 'The land record could not be loaded', gone ? 'It may have been deleted with its KML file.' : describeError(error), link);
        }
        return;
    }
    if (current !== opening) {
        return; // another record was opened meanwhile
    }
    showOnly('land-view');
    showHeader();
    startMap();
    byId('back-to-list').hidden = lands.length < 2;
    if (overlay) {
        overlay.show(current.detail, current.boundary);
        view.map.invalidateSize();
        view.map.fitBounds(overlay.bounds(), { ...room(), maxZoom: 19, animate: false });
    }
    for (const name of SECTIONS) {
        byId(`p-${name}`).replaceChildren();
    }
    renderOverview(byId('p-overview'), current);
    renderMeasurements(byId('p-measurements'), current);
    renderKml(byId('p-kml'), current);
    if (overlay) {
        current.boundarySection = createBoundarySection(byId('p-boundary'), { rings: current.boundary, overlay, edited: Boolean(current.detail.edit?.geometryEdited) });
        current.surroundings = createSurroundingsSection(byId('p-surroundings'), { id, overlay });
        const own = current;
        current.history = createHistorySection(byId('p-history'), { id, reference: current.detail.reference, map: view.map }, {
            onRestored: async () => {
                lands = await fetchLands().catch(() => lands);
                openLand(id, 'history', null);
            },
            onChoose: (number) => {
                own.version = number;
                writeAddress();
            },
        });
    }
    current.version = version;
    current.section = null;
    tabs.select(`t-${section}`);
}

function showHeader() {
    const { id, detail } = current;
    const m = detail.measurements;
    const name = detail.edit?.details?.name ?? detail.kml.name ?? `Unnamed polygon ${detail.kml.featureIndex + 1}`;
    document.title = `${name}: KML MAP`;
    byId('land-name').textContent = name;
    byId('land-ref').textContent = `${detail.reference}, from ${displayFileName(detail.kml.fileName)}${detail.edit?.edited ? `, last edited ${formatDate(detail.edit.lastModifiedAt, { time: false })}` : ''}`;
    byId('edit-link').href = `land-edit.html#land=${id}`;
    byId('edit-boundary-link').href = `land-edit.html#land=${id}&mode=boundary`;
    byId('original-link').href = downloadUrl(detail.kml.fileId);
    byId('intel-link').href = `intel.html#land=${detail.id}`;
    byId('fig-area').textContent = formatAcres(m.netArea.squareMetres);
    const { rings, width, height } = flattenRings(current.boundary.map((ring) => ring.points.map((p) => [p.longitude, p.latitude])));
    byId('fig-shape').replaceChildren(outlineSvg({ rings, width, height }, Math.min(150 / width, 104 / height)));
    byId('fig-rows').replaceChildren(...[
        ['Hectares', decimal(m.netArea.hectares, 4)], ['Perches', decimal(m.netArea.perches)], ['Square metres', decimal(m.netArea.squareMetres)],
        ['Perimeter', formatMetres(m.outerPerimeter)],
    ].map(([label, value]) => {
        const tile = el('div');
        tile.append(el('dt', '', label), el('dd', '', value));
        return tile;
    }));
    byId('land-notes').replaceChildren(...detail.warnings.map((warning) => el('div', 'notice is-warning', warning)));
}

/** The space kept free around the parcel: on phones the map buttons lie over the top and the bottom of the map. */
const room = () => (window.innerWidth < 1000 ? { paddingTopLeft: [28, 62], paddingBottomRight: [28, 74] } : { padding: [36, 36] });

function startMap() {
    if (view) {
        return;
    }
    try {
        view = createMapView(byId('map'), {
            fullscreenElement: byId('land-map'),
            onTileError: (layer, { reason }) => showToast({ type: 'warning', key: 'tile-error', title: `The ${layer} map is not loading`, message: reason ?? 'Its provider does not answer. The measurements are not affected.' }),
        });
        overlay = createLandOverlay(view.map, view.layerControl, {
            onPointClick: (r, i) => {
                tabs.select('t-boundary');
                current?.boundarySection.show(r, i);
            },
        });
        keepPageScrolling(view.map, byId('map'));
        const map = view.map;
        const home = window.L.Control.extend({
            options: { position: 'bottomright' },
            onAdd() {
                const box = el('div', 'map-buttons leaflet-control');
                const b = el('button', 'icon-btn');
                b.type = 'button';
                b.setAttribute('aria-label', 'Show the whole land');
                b.append(el('i', 'bi bi-bounding-box'));
                b.addEventListener('click', () => fit(map, overlay.bounds()));
                window.L.DomEvent.disableClickPropagation(box);
                box.append(b);
                return box;
            },
        });
        new home().addTo(map);
    } catch (error) {
        console.error('The map could not be started.', error);
        byId('map').replaceChildren(el('div', 'empty', `The map could not start. ${describeError(error)}`));
    }
}

function openSection(section) {
    if (!current?.detail || section === current.section) {
        return;
    }
    if (current.section === 'boundary') {
        current.boundarySection?.leave();
    }
    if (current.section === 'history') {
        current.history?.leave();
        current.version = null;
    }
    current.section = section;
    byId('land-grid').dataset.section = section;
    if (section === 'history') {
        current.history?.load(current.version);
    }
    writeAddress();
}

function writeAddress() {
    const { id, section, version } = current;
    history.replaceState(null, '', `#land=${id}${section === 'overview' ? '' : `&section=${section}`}${section === 'history' && version ? `&version=${version}` : ''}`);
}

async function exportFile(file, name, trigger, withSurroundings = false) {
    const { id, detail, surroundings } = current;
    await surroundings?.ready;
    const radius = withSurroundings ? surroundings?.radius() : null;
    saveFile(landFileUrl(id, `${file}${radius ? `?radius=${radius}` : ''}`), `${detail.reference}-${name}`, trigger);
}
