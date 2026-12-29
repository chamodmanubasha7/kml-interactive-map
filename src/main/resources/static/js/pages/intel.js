/**
 * Land intelligence: everything known about one land, one tool at a time, beside its map.
 * Address: intel.html#land=12&tool=terrain, or intel.html#share=TOKEN for a private link.
 */
import { ApiError, fetchBoundary, fetchLand } from '../core/api.js';
import { formatAcres, landName } from '../core/format.js';
import { prefersReducedMotion } from '../core/motion.js';
import { failure, loading } from '../core/forms.js';
import { fetchAllLands, fetchRights, openSharedLink, setBookmark } from '../core/platform.js';
import { button, describeError, displayFileName, el, icon, installGlobalErrorReporting, showToast } from '../core/ui.js';
import { cancelDrawing, isDrawing } from '../map/draw.js';
import { createLandOverlay } from '../map/land-overlay.js';
import { createMapTools, fit } from '../map/map-tools.js';
import { createMapView } from '../map/map-view.js';
import { createSheet } from '../map/sheet.js';
import * as access from '../intel/access.js';
import * as ask from '../intel/ask.js';
import * as discuss from '../intel/discuss.js';
import * as environment from '../intel/environment.js';
import * as inspections from '../intel/inspections.js';
import * as neighbours from '../intel/neighbours.js';
import * as overview from '../intel/overview.js';
import * as plans from '../intel/plans.js';
import * as shapes from '../intel/shapes.js';
import * as terrain from '../intel/terrain.js';
import * as timeline from '../intel/timeline.js';

installGlobalErrorReporting();

const TOOLS = [
    ['overview', 'Overview', 'bi-card-list', overview], ['neighbours', 'Neighbours', 'bi-intersect', neighbours], ['access', 'Roads', 'bi-signpost-split', access],
    ['terrain', 'Terrain', 'bi-triangle', terrain], ['environment', 'Nature', 'bi-tree', environment], ['plans', 'Plans', 'bi-file-earmark-image', plans],
    ['inspections', 'Field', 'bi-clipboard-check', inspections], ['shapes', 'Shapes', 'bi-bounding-box-circles', shapes], ['timeline', 'Timeline', 'bi-clock-history', timeline],
    ['discuss', 'Team', 'bi-people', discuss], ['ask', 'Ask', 'bi-chat-square-text', ask],
];
const byId = (id) => document.getElementById(id);
const SHEET = window.matchMedia('(max-width: 575.98px), (max-width: 899.98px) and (orientation: portrait)');
const viewer = byId('main');
const side = byId('side');
const box = byId('tool');
let lands = [];
let land = null;      // { id, detail, rings, rights }
let tool = null;      // { name, module }
let open = true;
let run = 0;          // counts openings, so a late answer never lands in another tool
let sheet = null;

const view = startMap();
const overlay = view && createLandOverlay(view.map, view.layerControl, { onPointClick: () => {} });
const layer = view && window.L.featureGroup().addTo(view.map);
if (view) {
    for (const { layer: group, name } of view.layerControl.entries()) {
        if (['Point numbers', 'Side lengths', 'Boundary points', 'Surroundings from OpenStreetMap'].includes(name)) {
            view.layerControl.setShown(group, false);
        }
    }
    view.layerControl.addOverlay(layer, 'Results of the open tool');
    createMapTools(view, { getAllBounds: () => overlay.bounds(), getSelectionBounds: () => null, getPadding: padding, onMessage: showToast });
}
sheet = createSheet(side, byId('side-handle'), { active: () => SHEET.matches, peek: () => 176, onHeight: layout });
buildRail();
byId('panel-close').addEventListener('click', () => { open = false; layout(); byId('panel-open').focus(); });
byId('panel-open').addEventListener('click', () => { open = true; layout(); byId('panel-close').focus(); });
byId('land-select').addEventListener('change', (event) => { window.location.hash = `land=${event.target.value}&tool=${tool?.name ?? 'overview'}`; });
byId('bookmark').addEventListener('click', toggleBookmark);
SHEET.addEventListener('change', () => { sheet.layout(); layout(); });
window.addEventListener('resize', () => sheet.layout());
window.addEventListener('hashchange', route);
sheet.layout();
if (SHEET.matches) {
    sheet.go('half', { animate: false });
}
layout();
start();

function startMap() {
    try {
        return createMapView(byId('map'), {
            fullscreenElement: viewer, styleSlot: byId('style-slot'), fullscreenSlot: byId('fullscreen-slot'),
            onTileError: (name, { reason }) => showToast({ type: 'warning', key: 'tile-error', title: `The ${name} map is not loading`, message: reason ?? 'Its provider does not answer. The results are not affected.' }),
        });
    } catch (error) {
        console.error('The map could not be started.', error);
        byId('map').append(el('div', 'empty', `The map could not start. ${describeError(error)}`));
        return null;
    }
}

function readAddress() {
    const params = new URLSearchParams(window.location.hash.slice(1));
    return { id: Number(params.get('land')) || null, name: params.get('tool'), share: params.get('share') };
}

async function start() {
    const { share } = readAddress();
    box.replaceChildren(loading('Loading your lands'));
    if (share) {
        try {
            const { landId } = await openSharedLink(share);
            history.replaceState(null, '', `#land=${landId}`); // the secret does not stay in the address
        } catch (error) {
            box.replaceChildren(message('This link does not open', describeError(error)));
            return;
        }
    }
    try {
        lands = await fetchAllLands();
    } catch (error) {
        box.replaceChildren(failure('Your lands could not be loaded.', error, start));
        return;
    }
    route();
}

function message(title, text, action = null) {
    const m = el('div', 'empty');
    m.append(el('h2', '', title), el('p', '', text));
    if (action) {
        m.append(action);
    }
    return m;
}

async function route() {
    const { id, name } = readAddress();
    const wanted = TOOLS.find(([key]) => key === name)?.[0] ?? 'overview';
    const target = id ?? lands[0]?.id;
    if (!target) {
        const link = el('a', 'btn btn-primary', 'Upload a file');
        link.href = 'files.html';
        box.replaceChildren(message('No land yet', 'Upload a file with a polygon. Each polygon becomes a land you can analyse here.', link));
        return;
    }
    if (land?.id === target) {
        openTool(wanted);
        return;
    }
    await loadLand(target, wanted);
}

async function loadLand(id, wanted) {
    closeTool();
    land = null;
    const mine = ++run;
    box.replaceChildren(loading('Loading the land'));
    try {
        const [detail, rings, rights] = await Promise.all([fetchLand(id), fetchBoundary(id), fetchRights(id)]);
        if (mine !== run) {
            return;
        }
        land = { id, detail, rings, rights };
    } catch (error) {
        if (mine === run) {
            const gone = error instanceof ApiError && error.status === 404;
            box.replaceChildren(gone ? message('This land cannot be opened', 'It does not exist, or it is not shared with your account.')
                : failure('The land could not be loaded.', error, () => loadLand(id, wanted)));
        }
        return;
    }
    fillSelect();
    const name = land.detail.edit?.details?.name ?? land.detail.kml.name ?? `Unnamed polygon ${land.detail.kml.featureIndex + 1}`;
    document.title = `${name}: KML MAP`;
    byId('land-sub').textContent = `${formatAcres(land.detail.measurements.netArea.squareMetres)}, ${displayFileName(land.detail.kml.fileName)}${land.rights.owner ? '' : `, shared by ${land.rights.ownerName}`}`;
    showBookmark();
    if (overlay) {
        overlay.show(land.detail, land.rings);
        view.map.invalidateSize();
        view.map.fitBounds(overlay.bounds(), { ...padding(), maxZoom: 19, animate: false });
    }
    openTool(wanted);
}

function fillSelect() {
    const select = byId('land-select');
    const list = lands.some((l) => l.id === land.id) ? lands : [{ id: land.id, name: land.detail.kml.name, featureIndex: land.detail.kml.featureIndex }, ...lands];
    select.replaceChildren(...list.map((l) => new Option(l.name ?? landName(l), l.id, false, l.id === land.id)));
}

function showBookmark() {
    const known = lands.find((l) => l.id === land.id);
    const b = byId('bookmark');
    b.hidden = !known;
    b.setAttribute('aria-pressed', String(Boolean(known?.bookmarked)));
    b.firstElementChild.className = `bi ${known?.bookmarked ? 'bi-bookmark-fill' : 'bi-bookmark'}`;
}

async function toggleBookmark() {
    const known = lands.find((l) => l.id === land?.id);
    if (!known) {
        return;
    }
    try {
        await setBookmark(known.id, !known.bookmarked);
        known.bookmarked = !known.bookmarked;
        showBookmark();
    } catch (error) {
        showToast({ type: 'error', title: 'The bookmark was not saved', message: describeError(error), key: 'bookmark', replace: true });
    }
}

// ---- Tools ------------------------------------------------------------------------------------------

function buildRail() {
    const rail = byId('rail');
    for (const [name, label, iconName] of TOOLS) {
        const b = el('button', 'rail-tab');
        b.type = 'button';
        b.id = `tool-${name}`;
        b.setAttribute('role', 'tab');
        b.setAttribute('aria-controls', 'tool');
        b.setAttribute('aria-selected', 'false');
        b.tabIndex = -1;
        b.append(icon(iconName), el('span', '', label));
        b.addEventListener('click', () => {
            choose(name);
            if (SHEET.matches && sheet.step() === 'peek') {
                sheet.go('half');
            }
        });
        rail.append(b);
    }
    rail.addEventListener('keydown', (event) => {
        const at = TOOLS.findIndex(([name]) => name === tool?.name);
        const next = { ArrowDown: at + 1, ArrowRight: at + 1, ArrowUp: at - 1, ArrowLeft: at - 1, Home: 0, End: TOOLS.length - 1 }[event.key];
        if (next !== undefined && land) {
            event.preventDefault();
            const [name] = TOOLS[(next + TOOLS.length) % TOOLS.length];
            choose(name);
            byId(`tool-${name}`).focus();
        }
    });
}

function choose(name) {
    if (land && name !== tool?.name) {
        history.replaceState(null, '', `#land=${land.id}&tool=${name}`);
        openTool(name);
    }
}

function closeTool() {
    run += 1;
    cancelDrawing();
    tool?.module.close?.();
    tool = null;
    layer?.clearLayers();
}

function openTool(name) {
    closeTool();
    const [, label, , module] = TOOLS.find(([key]) => key === name);
    tool = { name, module };
    for (const [key] of TOOLS) {
        const tab = byId(`tool-${key}`);
        tab.setAttribute('aria-selected', String(key === name));
        tab.tabIndex = key === name ? 0 : -1;
        if (key === name && tab.parentElement.scrollWidth > tab.parentElement.clientWidth) {
            tab.parentElement.scrollLeft = tab.offsetLeft - (tab.parentElement.clientWidth - tab.offsetWidth) / 2;
        }
    }
    box.setAttribute('aria-labelledby', `tool-${name}`);
    box.scrollTop = 0;
    const content = el('div', 'tool-content');
    box.replaceChildren(content);
    if (!prefersReducedMotion()) {
        content.animate([{ opacity: 0, transform: 'translateY(10px)' }, { opacity: 1, transform: 'none' }], { duration: 300, easing: 'cubic-bezier(.32,.72,0,1)' });
    }
    const mine = run;
    module.open(content, context(() => mine === run));
    byId('announcer').textContent = label;
}

/** What a tool gets to work with. */
function context(isOpen) {
    return {
        ...land, lands, map: view?.map, layer, isOpen, choose,
        lowerSheet: () => SHEET.matches && sheet.go('peek'),
        raiseSheet: () => SHEET.matches && sheet.go('half'),
        fit: (bounds, options = {}) => bounds?.isValid?.() !== false && fit(view.map, bounds, { padding: padding(), ...options }),
        fitLand: () => fit(view.map, overlay.bounds(), { padding: padding() }),
        /** Draws geometry with a light edge, so that it reads on satellite pictures and on street maps. */
        show(geometry, { colour = '#234b36', weight = 3, fill = 0.2, dash = null, tip = null, onClick = null, casing = true } = {}) {
            if (!geometry) {
                return null;
            }
            const L = window.L;
            const group = L.featureGroup();
            if (casing) {
                L.geoJSON(geometry, { interactive: false, pane: 'landPane', style: { color: '#ffffff', weight: weight + 3, opacity: 0.85, fill: false } }).addTo(group);
            }
            const main = L.geoJSON(geometry, { pane: 'landPane', interactive: Boolean(tip || onClick), style: { color: colour, weight, dashArray: dash, fillColor: colour, fillOpacity: fill },
                pointToLayer: (f, at) => L.circleMarker(at, { pane: 'landPane', radius: 7, color: '#ffffff', weight: 2.5, fillColor: colour, fillOpacity: 1 }) }).addTo(group);
            if (tip) {
                main.bindTooltip(el('span', '', tip), { sticky: true });
            }
            if (onClick) {
                main.on('click', (event) => { L.DomEvent.stop(event); onClick(); });
            }
            return group.addTo(layer);
        },
        reload: async (name = tool?.name) => {
            lands = await fetchAllLands().catch(() => lands);
            await loadLand(land.id, name);
        },
        toast: showToast, button,
    };
}

// ---- Layout -------------------------------------------------------------------------------------------

function layout() {
    if (!sheet) {
        return;
    }
    const phone = SHEET.matches;
    side.classList.toggle('is-closed', !phone && !open);
    byId('panel-open').hidden = phone || open;
    viewer.style.setProperty('--left', `${!phone && open ? side.offsetLeft + side.offsetWidth : 0}px`);
    viewer.style.setProperty('--bottom', `${phone ? sheet.height() : 0}px`);
    viewer.classList.toggle('is-covered', phone && sheet.height() > 260);
}

function padding() {
    const px = (name) => parseFloat(viewer.style.getPropertyValue(name)) || 0;
    const phone = SHEET.matches;
    return { paddingTopLeft: [px('--left') + 32, 72], paddingBottomRight: [phone ? 32 : 72, Math.min(px('--bottom'), viewer.clientHeight * 0.55) + (phone ? 56 : 80)] };
}

document.addEventListener('keydown', (event) => event.key === 'Escape' && isDrawing() && cancelDrawing());
