/**
 * The map: Leaflet with real satellite imagery, street, hybrid and terrain maps.
 *
 * - Exactly one map exists on the page. Calling createMapView() a second time
 *   returns the existing map instead of creating another one on the same
 *   element (which Leaflet would refuse with "Map container is already
 *   initialized").
 * - Base maps (basemaps.js): Satellite (the default), Street, Hybrid, Terrain
 *   and a few more, chosen with the Satellite / Street switch or the map style
 *   panel. Switching only swaps tile layers: the KML data, land boundaries and
 *   every other overlay stay on the map untouched. Each base map's tile layers
 *   are created once and reused, so no tile layer is ever added twice.
 * - The imagery provider comes from the server (GET /api/settings → imagery):
 *   Esri World Imagery unless another one is configured.
 * - For Esri imagery the capture date, resolution and accuracy at the map
 *   centre are read from Esri's metadata service and shown; the deepest level
 *   with real imagery there is used, so the map never zooms into "Map data not
 *   yet available" tiles (the last real tiles are enlarged instead).
 * - Failed tiles are left transparent (no broken-image icons) and reported.
 * - Buttons: zoom in and out, own location, full screen; plus a scale bar.
 * - The map follows every size change of its element (window resize, full
 *   screen, sidebar), so no grey gaps appear.
 */
import { fetchSettings } from '../core/api.js';
import { buildBaseMaps, ESRI_IMAGERY_SERVICE, imageryProvider } from './basemaps.js';
import { mapMotion, prefersReducedMotion } from '../core/motion.js';
import { el, icon, iconButton, showToast } from '../core/ui.js';

const WORLD_VIEW = Object.freeze({ center: [20, 0], zoom: 2 });
const MIN_ZOOM = 2;
const MAX_ZOOM = 21; // beyond a base map's own last level its tiles are enlarged
const DEFAULT_BASE_MAP = 'satellite';
const PREFERENCE_KEY = 'kmlmap.baseMap.v2';
const TILE_ERROR_REPORT_INTERVAL_MS = 60_000;
const ALL_FAILED_AFTER = 6; // this many failed tiles and none loaded: the provider is unreachable
const METADATA_DELAY_MS = 450;
const METADATA_TIMEOUT_MS = 20_000; // both tries together: Esri's metadata service is sometimes slow
const METADATA_RETRY_MS = 1_500;
/** Esri's resolution metadata layers (5 to 18): source, date, resolution, accuracy and levels. */
const METADATA_LAYERS = 'all:5,6,7,8,9,10,11,12,13,14,15,16,17,18';
const METADATA_MIN_ZOOM = 3;
/** A transparent image for tiles that failed, instead of the browser's broken-image icon. */
const EMPTY_TILE = 'data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7';

let current = null;

/**
 * Creates the map inside `container` (only once per page).
 *
 * @param {HTMLElement} container the element that holds the map
 * @param {object} options
 * @param {HTMLElement} [options.fullscreenElement] the element shown in full screen (default: the container's parent)
 * @param {(layerName: string, details: {allFailed: boolean, reason?: string}) => void} [options.onTileError]
 *        called (at most once a minute) when tiles fail to load; allFailed: not a single tile of this map loaded;
 *        reason: what the provider answered, when known (for example a refused API key)
 */
export function createMapView(container, { fullscreenElement, onTileError, styleSlot = null, fullscreenSlot = null } = {}) {
    if (current) {
        console.warn('createMapView() was called again; the existing map is reused instead of creating a second one.');
        return current;
    }
    const L = window.L;
    if (!L || typeof L.map !== 'function') {
        throw new Error('The map library (Leaflet) did not load. Reload the page; if this keeps happening, '
            + 'check that vendor/leaflet-1.9.4/leaflet.js can be opened.');
    }
    if (!(container instanceof HTMLElement)) {
        throw new Error('The page has no map element (#map).');
    }

    const map = L.map(container, {
        center: WORLD_VIEW.center,
        zoom: WORLD_VIEW.zoom,
        minZoom: MIN_ZOOM,
        maxZoom: MAX_ZOOM,
        zoomControl: false,
        worldCopyJump: true,
        zoomAnimation: !prefersReducedMotion(),
        fadeAnimation: !prefersReducedMotion(),
    });

    map.attributionControl.setPrefix(false); // room for the credits of the map data and imagery
    const baseMaps = createBaseMapManager(L, map, onTileError);
    const overlays = createOverlayRegistry(map);
    const imagery = createImageryInfo(L, map, baseMaps);
    // The Satellite / Street switch: in the page's own bar when it has one, otherwise on the map.
    const styleControl = createStyleControl(L, map, baseMaps, overlays, imagery);
    if (styleSlot) {
        styleSlot.append(styleControl.onAdd(map));
    } else {
        styleControl.addTo(map);
    }

    let fullscreen = null;

    const zoomButtons = createButtonGroup(L, [
        { id: 'in', icon: 'bi-plus-lg', title: 'Zoom in', onClick: () => map.zoomIn() },
        { id: 'out', icon: 'bi-dash-lg', title: 'Zoom out', onClick: () => map.zoomOut() },
    ]).addTo(map);
    const updateZoomButtons = () => {
        zoomButtons.buttons.in.disabled = map.getZoom() >= map.getMaxZoom();
        zoomButtons.buttons.out.disabled = map.getZoom() <= map.getMinZoom();
    };
    map.on('zoomend', updateZoomButtons);
    const toolbar = createButtonGroup(L, [
        ...(navigator.geolocation ? [{ id: 'locate', icon: 'bi-crosshair', title: 'Show my location', onClick: () => locate(L, map, toolbar.buttons.locate) }] : []),
    ]).addTo(map);
    const fullscreenButton = iconButton('bi-arrows-fullscreen', 'Full screen', () => fullscreen.toggle());
    fullscreenButton.setAttribute('aria-pressed', 'false');
    if (fullscreenSlot) {
        fullscreenSlot.append(fullscreenButton);
    } else {
        toolbar.getContainer().append(fullscreenButton);
    }
    fullscreen = setupFullscreen(map, fullscreenElement ?? container.parentElement ?? container, fullscreenButton);
    L.control.scale({ position: 'bottomleft', maxWidth: 120 }).addTo(map);
    imagery.control.addTo(map);
    keepSizeInSync(map, container);

    // The imagery provider configured on the server (Esri World Imagery is used until it is known,
    // and if the settings cannot be read).
    fetchSettings()
        .then((settings) => baseMaps.setProvider(imageryProvider(settings?.imagery)))
        .catch((error) => console.warn('The imagery settings could not be read; Esri World Imagery is used.', error));

    current = Object.freeze({
        map,
        /** Overlay list of the map style panel: addOverlay(layer, name), removeLayer(layer). */
        layerControl: overlays,
        isFullscreen: () => fullscreen.isActive(),
        /** The id of the base map shown ('satellite', 'street', 'hybrid', 'terrain', ...). */
        baseMap: () => baseMaps.activeId(),
        /** Shows another base map; the overlays stay. */
        setBaseMap: (id) => baseMaps.show(id),
    });
    return current;
}

/**
 * The base maps: builds each one's tile layers on first use, keeps them, and
 * shows exactly one base map at a time. A tile layer is identified by its
 * address, so Satellite and Hybrid share one imagery layer (switching between
 * them keeps the tiles already loaded) and no layer is ever created twice.
 */
function createBaseMapManager(L, map, onTileError) {
    let definitions = buildBaseMaps(imageryProvider(null));
    const keyOf = (spec) => `${spec.url} ${spec.options.className ?? ''}`; // Street and Dark use the same tiles
    const tiles = new Map(); // keyOf(spec) -> { layer, loaded, failed }
    const probes = new Map(); // probe url -> null (checking or fine) or the problem found
    const listeners = [];
    let activeId = null;
    let lastErrorReport = 0;

    function tileLayer(spec, index, definition) {
        const known = tiles.get(keyOf(spec));
        if (known) {
            return known;
        }
        const record = { layer: null, loaded: 0, failed: 0 };
        record.layer = L.tileLayer(spec.url, {
            ...spec.options,
            maxZoom: MAX_ZOOM,
            zIndex: index + 1,
            errorTileUrl: EMPTY_TILE,
        });
        record.layer.on('tileload', (event) => {
            if (event.tile?.getAttribute('src') !== EMPTY_TILE) {
                record.loaded += 1; // (the transparent stand-in of a failed tile also fires 'tileload')
            }
        });
        record.layer.on('tileerror', (event) => {
            record.failed += 1;
            const allFailed = record.loaded === 0 && record.failed >= ALL_FAILED_AFTER;
            const now = Date.now();
            const firstTotalFailure = allFailed && record.failed === ALL_FAILED_AFTER;
            if (now - lastErrorReport < TILE_ERROR_REPORT_INTERVAL_MS && !firstTotalFailure) {
                return; // reported less than a minute ago
            }
            lastErrorReport = now;
            const name = definitions.find((d) => d.id === activeId)?.name ?? definition.name;
            console.warn(`Map tiles of "${name}" could not be loaded, for example ${event.tile?.src}`);
            onTileError?.(name, { allFailed });
            listeners.forEach((fn) => fn(activeId));
        });
        tiles.set(keyOf(spec), record);
        return record;
    }

    const layersOf = (definition) => definition.layers.map((spec, index) => tileLayer(spec, index, definition).layer);

    function show(id) {
        const definition = definitions.find((d) => d.id === id) ?? definitions.find((d) => d.id === DEFAULT_BASE_MAP);
        const wanted = layersOf(definition);
        if (definition.id === activeId && wanted.every((layer) => map.hasLayer(layer))) {
            return; // already shown: nothing is added twice
        }
        for (const record of tiles.values()) {
            if (!wanted.includes(record.layer) && map.hasLayer(record.layer)) {
                map.removeLayer(record.layer);
            }
        }
        wanted.forEach((layer) => map.hasLayer(layer) || layer.addTo(map));
        activeId = definition.id;
        map.getContainer().classList.toggle('app-on-imagery', Boolean(definition.imagery));
        writePreference(activeId);
        map.fire('basemapchange', { id: activeId, imagery: Boolean(definition.imagery) });
        listeners.forEach((fn) => fn(activeId));
        checkProvider(definition);
    }

    /** Keyed providers: one tile is fetched once, so that a refused key is reported as such. */
    async function checkProvider(definition) {
        const url = definition.probe;
        if (!url || probes.has(url)) {
            if (url && probes.get(url) && definition.id === activeId) {
                onTileError?.(definition.name, { allFailed: true, reason: probes.get(url) });
            }
            return;
        }
        probes.set(url, null);
        try {
            const response = await fetch(url, { credentials: 'omit', cache: 'no-store' });
            if (response.ok) {
                return;
            }
            probes.set(url, response.status === 401 || response.status === 403
                ? `The imagery provider refused the API key (HTTP ${response.status}). Check the key and the websites `
                    + 'it is allowed on in the provider\'s account, or choose another map.'
                : `The imagery provider answered HTTP ${response.status}${response.status === 429 ? ' (usage limit reached)' : ''}. `
                    + 'Choose another map for now.');
        } catch (error) {
            probes.set(url, null); // offline or blocked: the failed tiles themselves are reported
            console.warn('The imagery provider could not be checked.', error);
            return;
        }
        console.warn(`${definition.name}: ${probes.get(url)}`);
        if (definitions.find((d) => d.id === activeId)?.probe === url) {
            onTileError?.(definition.name, { allFailed: true, reason: probes.get(url) });
            listeners.forEach((fn) => fn(activeId));
        }
    }

    /** Uses another imagery provider; the base map shown stays the same kind (for example Satellite). */
    function setProvider(provider) {
        const next = buildBaseMaps(provider);
        const url = (list) => list.find((d) => d.id === 'satellite').layers[0].url;
        if (url(next) === url(definitions)) {
            return; // the provider already in use
        }
        for (const record of tiles.values()) {
            map.removeLayer(record.layer);
            record.layer.off();
        }
        tiles.clear();
        definitions = next;
        const shown = activeId;
        activeId = null;
        show(shown);
    }

    show(readPreference() ?? DEFAULT_BASE_MAP);

    return {
        show,
        setProvider,
        activeId: () => activeId,
        definition: () => definitions.find((d) => d.id === activeId),
        definitions: () => definitions,
        /** The tile layer with the imagery of the base map shown, or null for maps without imagery. */
        imageryLayer() {
            const definition = definitions.find((d) => d.id === activeId);
            return definition?.imagery ? tiles.get(keyOf(definition.layers[0]))?.layer ?? null : null;
        },
        /** The provider's refusal (for example of its key), or null. */
        problem() {
            const definition = definitions.find((d) => d.id === activeId);
            return (definition?.probe && probes.get(definition.probe)) || null;
        },
        /** True when not a single tile of the base map shown has loaded yet, but several failed. */
        failing() {
            const definition = definitions.find((d) => d.id === activeId);
            return Boolean(definition) && (Boolean(definition.probe && probes.get(definition.probe)) || definition.layers.some((spec) => {
                const record = tiles.get(keyOf(spec));
                return record && record.loaded === 0 && record.failed >= ALL_FAILED_AFTER;
            }));
        },
        onChange: (fn) => listeners.push(fn),
    };
}

/**
 * The overlays listed in the map style panel ("Map layers"), for example the
 * land boundary and its point numbers. Same calls as Leaflet's layers control.
 */
function createOverlayRegistry(map) {
    const entries = []; // { layer, name }
    const listeners = [];
    const changed = () => listeners.forEach((fn) => fn());
    map.on('layeradd layerremove', (event) => {
        if (entries.some((entry) => entry.layer === event.layer)) {
            changed();
        }
    });
    return {
        addOverlay(layer, name) {
            if (!entries.some((entry) => entry.layer === layer)) {
                entries.push({ layer, name: String(name) });
                changed();
            }
            return this;
        },
        removeLayer(layer) {
            const index = entries.findIndex((entry) => entry.layer === layer);
            if (index >= 0) {
                entries.splice(index, 1);
                changed();
            }
            return this;
        },
        entries: () => entries.slice(),
        isShown: (layer) => map.hasLayer(layer),
        setShown: (layer, shown) => (shown ? map.addLayer(layer) : map.removeLayer(layer)),
        onChange: (fn) => listeners.push(fn),
    };
}

/**
 * What is known about the imagery at the map centre. For Esri World Imagery it
 * is read from Esri's metadata service: source, capture date, resolution,
 * positional accuracy and the deepest level with real imagery (used as the
 * imagery layer's maxNativeZoom). Other providers publish no such details.
 */
function createImageryInfo(L, map, baseMaps) {
    const cache = new Map();
    const listeners = [];
    let state = { status: 'none' };
    let timer = 0;
    let request = null;

    const set = (next) => {
        state = next;
        listeners.forEach((fn) => fn(state));
        render();
    };

    function schedule() {
        clearTimeout(timer);
        timer = setTimeout(refresh, METADATA_DELAY_MS);
    }

    async function refresh() {
        const definition = baseMaps.definition();
        request?.abort();
        request = null;
        if (!definition?.imagery) {
            set({ status: 'none' });
            return;
        }
        if (definition.metadata !== 'esri') {
            set({ status: 'unpublished', provider: definition.description });
            return;
        }
        const zoom = Math.round(map.getZoom());
        if (zoom < METADATA_MIN_ZOOM) {
            set({ status: 'overview' });
            return;
        }
        const centre = map.getCenter().wrap();
        // One answer per area of about 1 km: it lists the imagery of every level there.
        const key = `${centre.lat.toFixed(2)}:${centre.lng.toFixed(2)}`;
        if (cache.has(key)) {
            apply(cache.get(key), zoom);
            return;
        }
        set({ ...state, status: 'loading' });
        const controller = new AbortController();
        request = controller;
        const timeout = setTimeout(() => controller.abort(), METADATA_TIMEOUT_MS);
        try {
            const params = new URLSearchParams({
                geometry: `${centre.lng},${centre.lat}`,
                geometryType: 'esriGeometryPoint',
                sr: '4326',
                layers: METADATA_LAYERS,
                tolerance: '0',
                mapExtent: [centre.lng - 0.01, centre.lat - 0.01, centre.lng + 0.01, centre.lat + 0.01].join(','),
                imageDisplay: '256,256,96',
                returnGeometry: 'false',
                f: 'json',
            });
            const ask = async () => {
                const response = await fetch(`${ESRI_IMAGERY_SERVICE}/identify?${params}`, {
                    signal: controller.signal, credentials: 'omit', referrerPolicy: 'strict-origin-when-cross-origin',
                });
                if (!response.ok) {
                    throw new Error(`Esri answered ${response.status}`);
                }
                const answer = await response.json();
                if (answer.error) {
                    throw new Error(answer.error.message ?? 'Esri reported an error');
                }
                return answer;
            };
            let body;
            try {
                body = await ask();
            } catch (error) {
                if (controller.signal.aborted) {
                    throw error;
                }
                await new Promise((resolve) => { setTimeout(resolve, METADATA_RETRY_MS); });
                body = await ask(); // one more try: the service sometimes drops a request
            }
            const records = (body.results ?? []).map((r) => r.attributes ?? {}).filter((a) => a.SRC_RES !== undefined);
            cache.set(key, records);
            if (request === controller) {
                apply(records, zoom);
            }
        } catch (error) {
            if (request === controller) {
                console.warn('The imagery date and resolution could not be read from Esri.', error);
                set({ status: 'failed' });
            }
        } finally {
            clearTimeout(timeout);
            if (request === controller) {
                request = null;
            }
        }
    }

    function apply(records, zoom) {
        const level = (value) => (Number.isFinite(Number(value)) ? Number(value) : null);
        const usable = records.filter((a) => level(a.MinMapLevel) !== null && level(a.MaxMapLevel) !== null);
        if (usable.length === 0) {
            set({ status: 'unknown' });
            return;
        }
        const deepest = Math.max(...usable.map((a) => level(a.MaxMapLevel)));
        const atZoom = usable.filter((a) => level(a.MinMapLevel) <= zoom && zoom <= level(a.MaxMapLevel));
        const pool = atZoom.length > 0 ? atZoom : usable.filter((a) => level(a.MaxMapLevel) === deepest);
        const best = pool.reduce((a, b) => (Number(b.SRC_RES) < Number(a.SRC_RES) ? b : a));
        useDeepestLevel(deepest);
        set({
            status: 'known',
            source: [text(best.NICE_DESC), text(best.NICE_NAME)].filter(Boolean).join(', ') || 'Esri World Imagery',
            date: captureDate(best),
            resolution: Number(best.SRC_RES),
            accuracy: Number(best.SRC_ACC),
            deepest,
            enlarged: zoom > deepest,
        });
    }

    /** No tiles beyond the last level with real imagery here: those are enlarged instead. */
    function useDeepestLevel(deepest) {
        const layer = baseMaps.imageryLayer();
        if (!layer) {
            return;
        }
        const native = Math.max(1, Math.min(MAX_ZOOM, deepest));
        const before = layer.options.maxNativeZoom;
        if (before === native) {
            return;
        }
        layer.options.maxNativeZoom = native;
        if (map.getZoom() > Math.min(before ?? MAX_ZOOM, native)) {
            layer.redraw(); // the tiles of the level now used
        }
    }

    const control = new (L.Control.extend({
        options: { position: 'bottomleft' },
        onAdd() {
            const box = el('button', 'app-imagery-chip leaflet-control');
            box.type = 'button';
            box.hidden = true;
            L.DomEvent.disableClickPropagation(box);
            L.DomEvent.on(box, 'click', (event) => {
                L.DomEvent.stop(event);
                map.fire('mapstyle:open');
            });
            this._box = box;
            return box;
        },
    }))();

    function render() {
        const box = control._box;
        if (!box) {
            return;
        }
        const summary = describe(state);
        box.hidden = !summary;
        box.textContent = summary?.short ?? '';
        box.dataset.tip = summary?.long ?? '';
        box.setAttribute('aria-label', summary ? `${summary.short}. Open map options` : '');
    }

    map.on('moveend', schedule);
    baseMaps.onChange(() => { // another base map: its details at once (the metadata of a place is cached)
        clearTimeout(timer);
        refresh();
    });
    schedule();

    return {
        control,
        state: () => state,
        onChange: (fn) => listeners.push(fn),
    };
}

const text = (value) => (value === undefined || value === null || String(value).trim() === '' || String(value) === 'Null'
    ? null : String(value).trim());

/** The capture date as published (SRC_DATE is yyyymmdd); null when Esri publishes none. */
function captureDate(attributes) {
    const raw = text(attributes.SRC_DATE);
    const match = raw && /^(\d{4})(\d{2})(\d{2})$/.exec(raw);
    if (match) {
        const date = new Date(Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3])));
        if (!Number.isNaN(date.getTime())) {
            return date.toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' });
        }
    }
    return text(attributes.SRC_DATE2);
}

function formatResolution(metres) {
    if (!Number.isFinite(metres) || metres <= 0) {
        return null;
    }
    return metres < 1 ? `${Math.round(metres * 100)} cm` : `${metres.toLocaleString('en-US', { maximumFractionDigits: 1 })} m`;
}

/** Short (map chip) and long (tooltip / panel) descriptions of the imagery state, or null. */
export function describe(state) {
    switch (state.status) {
        case 'known': {
            const resolution = formatResolution(state.resolution);
            const parts = [state.date ? `Imagery ${state.date}` : 'Imagery date not published', resolution && `${resolution} per pixel`];
            const long = [
                `Source: ${state.source}.`,
                state.date ? `Captured: ${state.date}.` : 'Capture date: not published by Esri for this imagery.',
                resolution ? `Resolution: about ${resolution} per pixel.` : null,
                Number.isFinite(state.accuracy) && state.accuracy > 0
                    ? `Positional accuracy (published): about ${state.accuracy.toLocaleString('en-US', { maximumFractionDigits: 1 })} m.` : null,
                state.enlarged ? `No sharper imagery exists here: level ${state.deepest} is shown enlarged.` : null,
                'Not live: a mosaic of photographs taken on different dates.',
            ].filter(Boolean).join(' ');
            return { short: `${parts.filter(Boolean).join(', ')}${state.enlarged ? ', enlarged' : ''}`, long };
        }
        case 'loading':
            return { short: 'Imagery: reading date…', long: 'Reading the capture date and resolution of the imagery here.' };
        case 'overview':
            return { short: 'Imagery: dates vary by place', long: 'Zoom in to see the capture date and resolution of the imagery. Not live.' };
        case 'unpublished':
            return { short: 'Imagery: dates vary by place', long: `${state.provider}. The provider publishes no capture dates here; imagery is not live and its date differs from place to place.` };
        case 'failed':
            return { short: 'Imagery date unavailable', long: 'The capture date and resolution could not be read from Esri (the imagery itself is not affected). Imagery is not live.' };
        case 'unknown':
            return { short: 'Imagery date not published', long: 'Esri publishes no date or resolution for the imagery here. Imagery is not live.' };
        default:
            return null;
    }
}

/**
 * The map style control: a Satellite / Street switch and a button that opens
 * the map style panel (all base maps with live previews, the map layers, and
 * the imagery details).
 */
function createStyleControl(L, map, baseMaps, overlays, imagery) {
    const Control = L.Control.extend({
        options: { position: 'topright' },
        onAdd() {
            const root = el('div', 'app-style-control leaflet-control');
            const bar = el('div', 'app-style-bar');
            const switcher = el('div', 'segments');
            switcher.setAttribute('role', 'group');
            switcher.setAttribute('aria-label', 'Map type');
            bar.append(switcher);
            const quick = {};
            for (const [id, label] of [['satellite', 'Satellite'], ['street', 'Street']]) {
                const button = el('button', 'segment', label);
                button.type = 'button';
                button.dataset.basemap = id;
                button.addEventListener('click', () => baseMaps.show(id));
                quick[id] = button;
                switcher.append(button);
            }
            const more = iconButton('bi-layers', 'Map options');
            more.classList.add('app-style-more');
            more.setAttribute('aria-expanded', 'false');
            more.setAttribute('aria-controls', 'app-style-panel');
            bar.append(more);

            const panel = el('div', 'app-style-panel');
            panel.id = 'app-style-panel';
            panel.hidden = true;
            panel.setAttribute('role', 'dialog');
            panel.setAttribute('aria-label', 'Map options');

            const head = el('div', 'app-style-head');
            const close = el('button', 'btn-close');
            close.type = 'button';
            close.setAttribute('aria-label', 'Close');
            head.append(el('h2', 'app-style-title', 'Map options'), close);

            const grid = el('div', 'app-style-grid');
            const cards = new Map();
            const extra = el('div', 'app-style-extra');
            for (const definition of baseMaps.definitions()) {
                if (definition.group === 'main') {
                    const card = el('button', 'app-style-card');
                    card.type = 'button';
                    card.dataset.basemap = definition.id;
                    card.title = definition.description;
                    const preview = el('span', 'app-style-preview');
                    preview.setAttribute('aria-hidden', 'true');
                    card.append(preview, el('span', 'app-style-name', definition.name));
                    card.addEventListener('click', () => baseMaps.show(definition.id));
                    cards.set(definition.id, { card, preview });
                    grid.append(card);
                } else {
                    const chip = el('button', 'app-style-chip');
                    chip.type = 'button';
                    chip.dataset.basemap = definition.id;
                    chip.title = definition.description;
                    chip.append(icon(definition.icon), definition.name);
                    chip.addEventListener('click', () => baseMaps.show(definition.id));
                    cards.set(definition.id, { card: chip, preview: null });
                    extra.append(chip);
                }
            }

            const status = el('p', 'app-style-status');
            status.setAttribute('role', 'status');
            const layersTitle = el('h3', 'app-style-subtitle', 'Map layers');
            const layersList = el('div', 'app-style-layers');
            const infoTitle = el('h3', 'app-style-subtitle', 'Imagery here');
            const info = el('div', 'app-style-info');
            const note = el('p', 'app-style-note',
                'KML boundaries are drawn at their exact coordinates. Imagery is not live, and visible buildings or '
                + 'field edges are not legal property boundaries.');

            panel.append(head, grid, el('h3', 'app-style-subtitle', 'More maps'), extra, status, layersTitle, layersList,
                infoTitle, info, note);
            root.append(bar, panel);

            function renderSelection() {
                const id = baseMaps.activeId();
                const definition = baseMaps.definition();
                for (const [key, button] of Object.entries(quick)) {
                    button.setAttribute('aria-pressed', String(key === id));
                }
                for (const [key, { card }] of cards) {
                    card.setAttribute('aria-pressed', String(key === id));
                    card.classList.toggle('is-active', key === id);
                }
                root.dataset.basemap = id ?? '';
                const failing = baseMaps.failing();
                status.hidden = !failing;
                status.textContent = failing
                    ? baseMaps.problem() ?? `${definition.name} tiles are not loading from the provider. Check the internet `
                        + 'connection, or choose another map.'
                    : '';
            }

            function renderPreviews() {
                const zoom = Math.max(3, Math.min(16, Math.round(map.getZoom()) - 1));
                const tile = map.project(map.getCenter(), zoom).divideBy(256).floor();
                const count = 2 ** zoom;
                const coords = { z: zoom, x: ((tile.x % count) + count) % count, y: Math.max(0, Math.min(count - 1, tile.y)), s: 'a', r: '' };
                for (const definition of baseMaps.definitions()) {
                    const entry = cards.get(definition.id);
                    if (!entry?.preview) {
                        continue;
                    }
                    const placeholder = el('i', `bi ${definition.icon} app-style-placeholder`); // until the tiles arrive
                    entry.preview.replaceChildren(placeholder, ...definition.layers.map((spec) => {
                        const image = el('img');
                        image.alt = '';
                        image.loading = 'lazy';
                        image.decoding = 'async';
                        if (spec.options.className) {
                            image.className = spec.options.className;
                        }
                        image.addEventListener('error', () => { image.style.visibility = 'hidden'; });
                        try {
                            const z = Math.min(coords.z, spec.options.maxNativeZoom ?? coords.z);
                            const shift = 2 ** (coords.z - z);
                            image.src = L.Util.template(spec.url, { ...coords, z, x: Math.floor(coords.x / shift), y: Math.floor(coords.y / shift),
                                s: Array.isArray(spec.options.subdomains) ? spec.options.subdomains[0] : String(spec.options.subdomains ?? 'a')[0] });
                        } catch (error) {
                            console.warn('No preview for this map.', error);
                        }
                        return image;
                    }));
                }
            }

            function renderLayers() {
                const entries = overlays.entries();
                layersTitle.hidden = entries.length === 0;
                layersList.hidden = entries.length === 0;
                layersList.replaceChildren(...entries.map(({ layer, name }, index) => {
                    const row = el('label', 'app-style-layer form-check form-switch');
                    const input = el('input', 'form-check-input');
                    input.type = 'checkbox';
                    input.role = 'switch';
                    input.id = `app-style-layer-${index}`;
                    input.checked = overlays.isShown(layer);
                    input.addEventListener('change', () => overlays.setShown(layer, input.checked));
                    row.append(input, el('span', 'form-check-label', name));
                    return row;
                }));
            }

            function renderInfo() {
                const summary = describe(imagery.state());
                infoTitle.hidden = !summary;
                info.hidden = !summary;
                info.textContent = summary?.long ?? '';
            }

            const isOpen = () => !panel.hidden;
            /** The panel never reaches past the bottom of the map (small maps, phones). */
            function fitPanel() {
                panel.style.maxHeight = '';
                const room = map.getContainer().getBoundingClientRect().bottom - panel.getBoundingClientRect().top - 12;
                panel.style.maxHeight = `${Math.max(160, Math.floor(room))}px`;
            }
            function open() {
                panel.hidden = false;
                fitPanel();
                more.setAttribute('aria-expanded', 'true');
                renderPreviews();
                renderLayers();
                renderInfo();
                renderSelection();
                (cards.get(baseMaps.activeId())?.card ?? close).focus({ preventScroll: true });
            }
            function hide(returnFocus = false) {
                if (!isOpen()) {
                    return;
                }
                panel.hidden = true;
                more.setAttribute('aria-expanded', 'false');
                if (returnFocus) {
                    more.focus({ preventScroll: true });
                }
            }

            more.addEventListener('click', () => (isOpen() ? hide() : open()));
            close.addEventListener('click', () => hide(true));
            root.addEventListener('keydown', (event) => {
                if (event.key === 'Escape' && isOpen()) {
                    event.stopPropagation();
                    hide(true);
                }
            });
            document.addEventListener('pointerdown', (event) => {
                if (isOpen() && !root.contains(event.target)) {
                    hide();
                }
            });
            map.on('mapstyle:open', open);
            map.on('moveend', () => isOpen() && renderPreviews());
            map.on('resize', () => isOpen() && fitPanel());
            baseMaps.onChange(renderSelection);
            overlays.onChange(() => isOpen() && renderLayers());
            imagery.onChange(() => isOpen() && renderInfo());
            renderSelection();

            L.DomEvent.disableClickPropagation(root);
            L.DomEvent.disableScrollPropagation(root);
            return root;
        },
    });
    return new Control();
}

/*
 * The chosen base map is a display preference only, so it may be kept in the
 * browser. (Files and their data are always stored on the server.)
 */
function readPreference() {
    try {
        return window.localStorage.getItem(PREFERENCE_KEY);
    } catch (error) {
        console.warn('The base map choice cannot be read from browser storage; the default is used.', error);
        return null;
    }
}

function writePreference(id) {
    try {
        window.localStorage.setItem(PREFERENCE_KEY, id);
    } catch (error) {
        console.warn('The base map choice cannot be saved in browser storage.', error);
    }
}

/** A group of map buttons. `specs[i].id` names each button in control.buttons. */
function createButtonGroup(L, specs, position = 'bottomright') {
    const buttons = {};
    const Group = L.Control.extend({
        options: { position },
        onAdd() {
            const bar = el('div', 'map-buttons leaflet-control');
            for (const spec of specs) {
                const button = iconButton(spec.icon, spec.title, spec.onClick);
                button.dataset.tool = spec.id;
                buttons[spec.id] = button;
                bar.append(button);
            }
            L.DomEvent.disableClickPropagation(bar);
            L.DomEvent.disableScrollPropagation(bar);
            return bar;
        },
    });
    const control = new Group();
    control.buttons = buttons;
    return control;
}

let hereMarker = null;

/** Shows where the person is. The position stays in the browser: it is never sent to the server. */
function locate(L, map, button) {
    button.setAttribute('aria-busy', 'true');
    navigator.geolocation.getCurrentPosition(({ coords }) => {
        button.removeAttribute('aria-busy');
        const at = [coords.latitude, coords.longitude];
        hereMarker?.remove();
        hereMarker = L.layerGroup([
            L.circle(at, { radius: coords.accuracy, color: '#315b42', weight: 1, fillColor: '#a3b59a', fillOpacity: 0.25, interactive: false }),
            L.circleMarker(at, { radius: 7, color: '#ffffff', weight: 3, fillColor: '#234b36', fillOpacity: 1 })
                .bindTooltip(`You are here, within about ${Math.round(coords.accuracy).toLocaleString('en-US')} m`),
        ]).addTo(map);
        map.setView(at, Math.max(map.getZoom(), 16), mapMotion());
    }, (error) => {
        button.removeAttribute('aria-busy');
        showToast({ type: 'warning', title: 'Your location is not available', key: 'locate', replace: true,
            message: error.code === 1 ? 'The browser does not allow this site to use your location. You can change that in the site settings.'
                : 'The device could not find its position. Try again in a moment.' });
    }, { enableHighAccuracy: true, timeout: 12_000 });
}

/**
 * Full screen for `target`. Uses the browser's Fullscreen API; where it is not
 * available (for example Safari on iPhone) or refused, the element is made to
 * fill the browser window with CSS instead. Esc leaves both modes.
 */
function setupFullscreen(map, target, button) {
    const glyph = button.querySelector('.bi');
    const nativeAvailable = Boolean(document.fullscreenEnabled && typeof target.requestFullscreen === 'function');
    let pseudo = false;

    const isActive = () => pseudo || document.fullscreenElement === target;

    function render() {
        const active = isActive();
        const label = active ? 'Exit full screen' : 'Full screen';
        button.setAttribute('aria-label', label);
        button.setAttribute('aria-pressed', String(active));
        glyph.className = `bi ${active ? 'bi-fullscreen-exit' : 'bi-arrows-fullscreen'}`;
        map.invalidateSize({ debounceMoveend: true });
    }

    function setPseudo(on) {
        pseudo = on;
        target.classList.toggle('is-pseudo-fullscreen', on);
        render();
    }

    async function enter() {
        if (nativeAvailable) {
            try {
                await target.requestFullscreen({ navigationUI: 'hide' });
                return; // the 'fullscreenchange' event updates the button
            } catch (error) {
                console.warn('The browser refused full screen; the map fills the window instead.', error);
            }
        }
        setPseudo(true);
    }

    async function exit() {
        if (pseudo) {
            setPseudo(false);
        }
        if (document.fullscreenElement) {
            await document.exitFullscreen();
        }
    }

    document.addEventListener('fullscreenchange', render);
    document.addEventListener('keydown', (event) => {
        if (event.key === 'Escape' && pseudo) {
            setPseudo(false);
        }
    });

    return {
        isActive,
        toggle: () => (isActive() ? exit() : enter()),
    };
}

/** Tells Leaflet about every size change of the map element (at most once per frame). */
function keepSizeInSync(map, container) {
    if (typeof ResizeObserver !== 'function') {
        return; // very old browser: Leaflet still follows window resizes by itself
    }
    let frame = 0;
    new ResizeObserver(() => {
        if (frame) {
            return;
        }
        frame = requestAnimationFrame(() => {
            frame = 0;
            map.invalidateSize({ debounceMoveend: true });
        });
    }).observe(container);
}
