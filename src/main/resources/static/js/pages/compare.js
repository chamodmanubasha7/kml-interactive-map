/**
 * Two maps of the same place: under a divider, side by side, or one faded over the other.
 * Each side has its own picture (today's maps or an earlier release of the satellite pictures), its own version of
 * the boundary and, if there is one, a placed survey plan. Both maps are made once and only change their layers.
 */
import { fetchLand, fetchLandGeometry, fetchLandHistory, fetchLandVersion, fetchSettings } from '../core/api.js';
import { field, notice } from '../core/forms.js';
import { formatAcres, formatDate } from '../core/format.js';
import { fetchAllLands, fetchImageryArchive, fetchOverlays, pageUrl } from '../core/platform.js';
import { describeError, displayFileName, el, installGlobalErrorReporting, showToast } from '../core/ui.js';
import { buildBaseMaps, imageryProvider } from '../map/basemaps.js';
import { planLayer } from '../map/plan-layer.js';

installGlobalErrorReporting();

const L = window.L;
const byId = (id) => document.getElementById(id);
const stage = byId('stage');
const day = (iso) => formatDate(`${iso}T12:00:00`, { time: false });
let bases = [];
let archive = null;
let lands = [];
let land = null;       // { id, bounds, versions, current, overlays }
let mode = 'swipe';
let split = 50;
let fade = 50;

const sides = ['a', 'b'].map((key) => makeSide(key));
keepTogether(sides[0].map, sides[1].map);
bind();
setMode('swipe');
start();

function makeSide(key) {
    const map = L.map(`map-${key}`, { zoomControl: false, attributionControl: true, zoomAnimation: false, fadeAnimation: false, minZoom: 1, maxZoom: 20 }).setView([20, 0], 2);
    map.attributionControl.setPrefix(false);
    // The credits stand under the maps, where neither the divider nor the other map can cover them.
    byId(`credits-${key}`).append(map.attributionControl.getContainer());
    if (key === 'a') {
        L.control.scale({ position: 'bottomleft' }).addTo(map);
    }
    const box = el('section');
    box.setAttribute('aria-label', key === 'a' ? 'Left map' : 'Right map');
    const picture = field({ name: `picture-${key}`, label: key === 'a' ? 'Left picture' : 'Right picture', type: 'select' });
    const boundary = field({ name: `boundary-${key}`, label: 'Boundary', type: 'select', options: [['', 'No boundary']] });
    const plan = field({ name: `plan-${key}`, label: 'Survey plan', type: 'select', options: [['', 'No plan']] });
    plan.hidden = true;
    const time = field({ name: `time-${key}`, label: 'Through the releases', type: 'range', min: 0, max: 0, step: 1 });
    time.classList.add('is-time');
    time.hidden = true;
    box.append(picture, boundary, plan, time);
    byId('sides').append(box);
    const side = { key, map, tiles: [], shape: L.featureGroup().addTo(map), plan: null, picture: picture.input, boundary: boundary.input, planSelect: plan.input, planBox: plan, time: time.input, timeBox: time, asked: 0, waiting: 0 };
    side.picture.addEventListener('change', () => showPicture(side));
    side.boundary.addEventListener('change', () => showBoundary(side));
    side.planSelect.addEventListener('change', () => showPlan(side));
    side.time.addEventListener('input', () => {
        const release = archive.releases[archive.releases.length - 1 - Number(side.time.value)];
        side.picture.value = `release:${release.date}`;
        side.time.setAttribute('aria-valuetext', day(release.date));
        clearTimeout(side.waiting);
        side.waiting = setTimeout(() => showPicture(side), 220);
    });
    new ResizeObserver(() => map.invalidateSize({ pan: false })).observe(map.getContainer());
    return side;
}

/** Moving one map moves the other. The zoom during a pinch is not a whole number, so snapping is off while copying. */
function keepTogether(a, b) {
    let busy = false;
    const copy = (from, to) => {
        if (busy) {
            return;
        }
        busy = true;
        const snap = to.options.zoomSnap;
        to.options.zoomSnap = 0;
        to.setView(from.getCenter(), from.getZoom(), { animate: false });
        to.options.zoomSnap = snap;
        busy = false;
    };
    a.on('move zoomend', () => copy(a, b));
    b.on('move zoomend', () => copy(b, a));
}

async function start() {
    const [settings, list, releases] = await Promise.allSettled([fetchSettings(), fetchAllLands(), fetchImageryArchive()]);
    bases = buildBaseMaps(imageryProvider(settings.value?.imagery)).filter((b) => b.group === 'main');
    archive = releases.value ?? null;
    for (const side of sides) {
        const now = el('optgroup');
        now.label = 'Maps of today';
        now.append(...bases.map((b) => new Option(b.name, b.id)));
        side.picture.append(now);
        if (archive?.releases?.length) {
            const old = el('optgroup');
            old.label = 'Earlier satellite pictures';
            old.append(...archive.releases.map((r) => new Option(`Released ${day(r.date)}`, `release:${r.date}`)));
            side.picture.append(old);
            side.time.max = archive.releases.length - 1;
            side.timeBox.hidden = false;
        }
    }
    const oldest = archive?.releases?.at(-1);
    sides[0].picture.value = oldest ? `release:${oldest.date}` : 'street';
    sides[1].picture.value = 'satellite';
    sides.forEach((side) => showPicture(side));
    if (!archive) {
        byId('sides').before(notice(`Earlier satellite pictures are not available now. ${releases.reason ? describeError(releases.reason) : ''}`));
    }
    if (list.status === 'rejected') {
        showToast({ type: 'error', title: 'Your lands could not be loaded', message: describeError(list.reason) });
        return;
    }
    lands = list.value;
    byId('land-select').append(...(lands.length ? lands.map((l) => new Option(`${l.name ?? 'Unnamed polygon'} (${displayFileName(l.fileName)})`, l.id)) : [new Option('No land yet', '')]));
    route();
}

// ---- What each side shows -------------------------------------------------------------------------------------

/** @param native  the deepest level this release has here, once it is known */
function showPicture(side, native = 19) {
    const [kind, date] = side.picture.value.split(':');
    const release = kind === 'release' ? archive.releases.find((r) => r.date === date) : null;
    const base = release ? null : bases.find((b) => b.id === kind);
    const old = side.tiles;
    const specs = release ? [{ url: release.url, options: { maxNativeZoom: native, attribution: archive.attribution } }] : base.layers;
    side.tiles = specs.map((s) => L.tileLayer(s.url, { ...s.options, maxZoom: 20 }).addTo(side.map));
    // The earlier picture stays until the new one has arrived, so the map never flashes empty.
    const clear = () => old.forEach((layer) => layer.remove());
    side.tiles[0].once('load', clear);
    if (release) {
        // Many releases have no pictures at the deepest levels of a place: go one level up and enlarge those.
        side.tiles[0].on('tileerror', ({ coords, target }) => {
            if (side.tiles[0] === target && coords.z > 12) {
                showPicture(side, coords.z - 1);
            }
        });
    }
    setTimeout(clear, 4000);
    side.map.getContainer().classList.toggle('app-on-imagery', Boolean(release || base.imagery));
    side.name = release ? `Released ${day(release.date)}` : base.imagery ? `${base.name}, newest` : base.name;
    if (archive) {
        const at = release ? archive.releases.length - 1 - archive.releases.indexOf(release) : archive.releases.length - 1;
        side.time.value = at;
        side.time.setAttribute('aria-valuetext', side.name);
    }
    tag(side);
    paint(side);
    byId('note').textContent = archive ? `${archive.name}: ${archive.note}` : 'Satellite pictures are never live. Their date differs from place to place.';
}

function tag(side) {
    const version = side.boundary.selectedOptions[0];
    byId(`tag-${side.key}`).replaceChildren(el('strong', '', side.name), ...(version?.value ? [el('span', '', version.dataset.short)] : []));
}

function paint(side) {
    const on = side.map.getContainer().classList.contains('app-on-imagery');
    side.shape.getLayers().forEach((layer, i) => layer.setStyle({ color: (i === 0) === on ? '#1d1d1f' : '#ffffff' }));
    if (!on) {
        side.shape.getLayers()[1]?.setStyle({ color: '#234b36' });
        side.shape.getLayers()[0]?.setStyle({ color: '#ffffff' });
    }
}

async function showBoundary(side) {
    const asked = ++side.asked;
    const version = Number(side.boundary.value);
    tag(side);
    if (!version) {
        side.shape.clearLayers();
        return;
    }
    try {
        const { geometry } = await (land.edited ? fetchLandVersion(land.id, version) : fetchLandGeometry(land.id));
        if (asked !== side.asked) {
            return;
        }
        side.shape.clearLayers();
        const rings = L.GeoJSON.coordsToLatLngs(geometry.coordinates, geometry.type === 'Polygon' ? 1 : 2);
        side.shape.addLayer(L.polygon(rings, { weight: 6, opacity: 0.7, fill: false, interactive: false })).addLayer(L.polygon(rings, { weight: 2.5, fill: false, interactive: false }));
        paint(side);
    } catch (error) {
        showToast({ type: 'error', title: 'The boundary could not be drawn', message: describeError(error), key: 'boundary', replace: true });
    }
}

function showPlan(side) {
    side.plan?.remove();
    const o = land.overlays.find((x) => String(x.id) === side.planSelect.value);
    side.plan = o ? planLayer(pageUrl(o.documentId, o.pageNo), o.transform.corners, { opacity: o.opacity }).addTo(side.map) : null;
}

// ---- The land ----------------------------------------------------------------------------------------------------

async function route() {
    const id = Number(new URLSearchParams(window.location.hash.slice(1)).get('land')) || lands[0]?.id;
    if (!id) {
        return;
    }
    byId('land-select').value = id;
    try {
        const [detail, history, overlays] = await Promise.all([fetchLand(id), fetchLandHistory(id), fetchOverlays(id)]);
        const b = lands.find((l) => l.id === id) ?? detail.bounds;
        land = { id, bounds: L.latLngBounds([b.south, b.west], [b.north, b.east]), overlays, edited: history.versions.length > 0 };
        // A land that was never edited has no saved versions: its only boundary is the one from the file.
        const versions = land.edited ? [...history.versions].sort((x, y) => y.version - x.version) : [{ version: 1, netArea: detail.measurements.netArea }];
        sides.forEach((side, i) => {
            side.boundary.replaceChildren(new Option('No boundary', ''), ...versions.map((v) => {
                const short = v.version === 1 ? 'Original boundary' : `Boundary version ${v.version}`;
                const option = new Option(`${v.version === 1 ? 'Original from the file' : `Version ${v.version}`}, ${formatAcres(v.netArea.squareMetres)}`, v.version);
                option.dataset.short = `${short}, ${formatAcres(v.netArea.squareMetres)}`;
                return option;
            }));
            side.boundary.value = i === 0 ? versions.at(-1).version : versions[0].version;
            side.planBox.hidden = overlays.length === 0;
            side.planSelect.replaceChildren(new Option('No plan', ''), ...overlays.map((o) => new Option(`${o.title}, estimated position`, o.id)));
            showPlan(side);
            showBoundary(side);
        });
        fitLand();
    } catch (error) {
        showToast({ type: 'error', title: 'The land could not be loaded', message: describeError(error) });
    }
}

function fitLand() {
    if (land) {
        sides[0].map.fitBounds(land.bounds, { padding: mode === 'split' ? [40, 40] : [90, 60], maxZoom: 18, animate: false });
    }
}

// ---- Ways to compare ------------------------------------------------------------------------------------------------

function setMode(next) {
    const [centre, zoom] = [sides[0].map.getCenter(), sides[0].map.getZoom()];
    mode = next;
    stage.dataset.mode = mode;
    document.querySelectorAll('[data-mode].segment').forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.mode === mode)));
    byId('handle').hidden = mode !== 'swipe';
    byId('fade-row').hidden = mode !== 'fade';
    apply();
    sides.forEach(({ map }) => map.invalidateSize({ pan: false }));
    sides[0].map.setView(centre, zoom, { animate: false });
}

function apply() {
    const top = byId('map-b');
    top.style.clipPath = mode === 'swipe' ? `inset(0 0 0 ${split}%)` : '';
    top.style.opacity = mode === 'fade' ? fade / 100 : '';
    byId('handle').style.left = `${split}%`;
    byId('handle').setAttribute('aria-valuenow', Math.round(split));
}

function bind() {
    document.querySelectorAll('.segment[data-mode]').forEach((b) => b.addEventListener('click', () => setMode(b.dataset.mode)));
    byId('fade').addEventListener('input', (event) => { fade = Number(event.target.value); apply(); });
    byId('zoom-in').addEventListener('click', () => sides[0].map.zoomIn());
    byId('zoom-out').addEventListener('click', () => sides[0].map.zoomOut());
    byId('to-land').addEventListener('click', fitLand);
    byId('land-select').addEventListener('change', (event) => { window.location.hash = `land=${event.target.value}`; });
    window.addEventListener('hashchange', route);
    const handle = byId('handle');
    handle.addEventListener('pointerdown', (event) => { event.preventDefault(); handle.focus(); handle.setPointerCapture(event.pointerId); });
    handle.addEventListener('pointermove', (event) => {
        if (handle.hasPointerCapture(event.pointerId)) {
            const r = stage.getBoundingClientRect();
            split = Math.max(2, Math.min(98, ((event.clientX - r.left) / r.width) * 100));
            apply();
        }
    });
    handle.addEventListener('keydown', (event) => {
        const step = { ArrowLeft: -2, ArrowDown: -2, ArrowRight: 2, ArrowUp: 2, PageDown: -10, PageUp: 10, Home: -100, End: 100 }[event.key];
        if (step) {
            event.preventDefault();
            split = Math.max(2, Math.min(98, split + step));
            apply();
        }
    });
    const main = byId('main');
    const full = byId('fullscreen');
    full.hidden = !document.fullscreenEnabled;
    full.addEventListener('click', () => (document.fullscreenElement ? document.exitFullscreen() : main.requestFullscreen()).catch((error) => showToast({ type: 'error', title: 'Full screen is not possible', message: describeError(error) })));
    document.addEventListener('fullscreenchange', () => {
        const on = Boolean(document.fullscreenElement);
        full.setAttribute('aria-pressed', String(on));
        full.setAttribute('aria-label', on ? 'Leave full screen' : 'Full screen');
        full.firstElementChild.className = `bi ${on ? 'bi-fullscreen-exit' : 'bi-arrows-fullscreen'}`;
    });
}
