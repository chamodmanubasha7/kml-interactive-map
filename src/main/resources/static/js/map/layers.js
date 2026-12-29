/**
 * The layer manager: the one place that knows which KML files are on the map.
 *
 * - Every saved file has exactly one entry (by its id), so a file is never
 *   drawn twice, however often the list is loaded.
 * - A file's content is downloaded and converted only when it is shown (at
 *   most 3 files at the same time); hidden files cost nothing.
 * - Showing or hiding a file is saved on the server, so the next visit (or a
 *   refresh) shows the same files.
 * - A file that cannot be loaded is marked with its error and can be retried;
 *   the map and all other files keep working.
 * - Removing a file stops its loading and releases all its layers.
 */
import { deleteFile, fetchKmlContent, saveVisibility } from '../core/api.js';
import { buildFileLayer } from './kml-layer.js';
import { parseKml } from './kml-parse.js';

const MAX_PARALLEL_LOADS = 3;

/**
 * @param {L.Map} map
 * @param {object} options
 *   getStyle(): the current style settings
 *   onChange(fileId|null): something about a file (or the whole list) changed
 *   onSelect(fileState, feature, layer, latlng): a feature was clicked
 *   onLoadError(fileState, error): a file could not be drawn
 */
export function createLayerManager(map, { getStyle, onChange = () => {}, onSelect = () => {}, onLoadError = () => {} }) {
    if (!map.getPane('selectionPane')) {
        const pane = map.createPane('selectionPane');
        pane.style.zIndex = '440';
        pane.style.pointerEvents = 'none';
    }
    const files = new Map(); // id -> state
    const queue = [];
    let running = 0;

    function notify(id = null) {
        try {
            onChange(id);
        } catch (error) {
            console.error('Updating the page after a layer change failed.', error);
        }
    }

    function createState(meta) {
        return {
            id: meta.id,
            meta,
            status: 'idle', // idle | queued | loading | ready | error
            error: null,
            parsed: null,   // { documentName, features, skipped }
            layer: null,    // the result of buildFileLayer()
            controller: null,
            waiters: [],
        };
    }

    /** Adds the files of the server's list (or updates their details); returns the states. */
    function sync(list) {
        const seen = new Set();
        for (const meta of list) {
            seen.add(meta.id);
            const existing = files.get(meta.id);
            if (existing) {
                existing.meta = { ...existing.meta, ...meta };
                applyVisibility(existing);
            } else {
                const state = createState(meta);
                files.set(meta.id, state);
                applyVisibility(state);
            }
        }
        for (const id of [...files.keys()]) {
            if (!seen.has(id)) {
                release(files.get(id)); // deleted elsewhere (another tab)
                files.delete(id);
            }
        }
        notify(null);
        return [...files.values()];
    }

    /** Adds one newly uploaded file and returns a promise that settles once it is drawn. */
    function add(meta) {
        const state = files.get(meta.id) ?? createState(meta);
        state.meta = { ...state.meta, ...meta };
        files.set(meta.id, state);
        applyVisibility(state);
        notify(meta.id);
        return whenReady(state);
    }

    function applyVisibility(state) {
        if (state.meta.visible) {
            if (state.status === 'ready') {
                if (!map.hasLayer(state.layer.group)) {
                    state.layer.group.addTo(map);
                    state.layer.animateIn?.();
                }
            } else if (state.status === 'idle') {
                enqueue(state);
            }
        } else if (state.layer && map.hasLayer(state.layer.group)) {
            map.removeLayer(state.layer.group);
        }
    }

    function enqueue(state) {
        state.status = 'queued';
        state.error = null;
        queue.push(state);
        pump();
    }

    function pump() {
        while (running < MAX_PARALLEL_LOADS && queue.length > 0) {
            const state = queue.shift();
            if (state.status !== 'queued' || !files.has(state.id)) {
                continue;
            }
            if (!state.meta.visible && state.waiters.length === 0) {
                state.status = 'idle'; // hidden again while waiting: loaded when it is shown
                continue;
            }
            running += 1;
            load(state).finally(() => {
                running -= 1;
                pump();
            });
        }
    }

    async function load(state) {
        state.status = 'loading';
        state.controller = new AbortController();
        const { signal } = state.controller;
        notify(state.id);
        try {
            // A file with saved land edits is drawn with them (the original upload stays unchanged).
            const buffer = await fetchKmlContent(state.id, { signal, edits: state.meta.editRevision ?? 0 });
            signal.throwIfAborted();
            const parsed = await parseKml(buffer, { signal });
            const layer = await buildFileLayer(parsed.features, getStyle(), {
                signal,
                onSelect: (feature, featureLayer, latlng) => onSelect(state, feature, featureLayer, latlng),
            });
            signal.throwIfAborted();
            state.parsed = parsed;
            state.layer = layer;
            state.status = 'ready';
            if (state.meta.visible) {
                layer.group.addTo(map);
                layer.animateIn?.();
            }
            settleWaiters(state, null);
        } catch (error) {
            if (signal.aborted) {
                state.status = 'idle';
                settleWaiters(state, new DOMException('Loading was stopped.', 'AbortError'));
                return;
            }
            console.error(`The KML file "${state.meta.originalFileName}" (${state.id}) could not be drawn.`, error);
            state.status = 'error';
            state.error = error;
            settleWaiters(state, error);
            onLoadError(state, error);
        } finally {
            state.controller = null;
            notify(state.id);
        }
    }

    function whenReady(state) {
        if (state.status === 'ready') {
            return Promise.resolve(state);
        }
        if (state.status === 'error') {
            return Promise.reject(state.error);
        }
        if (state.status === 'idle') {
            enqueue(state);
        }
        return new Promise((resolve, reject) => state.waiters.push({ resolve, reject }));
    }

    function settleWaiters(state, error) {
        const waiters = state.waiters;
        state.waiters = [];
        for (const waiter of waiters) {
            if (error) {
                waiter.reject(error);
            } else {
                waiter.resolve(state);
            }
        }
    }

    function release(state) {
        state.controller?.abort();
        if (state.layer) {
            map.removeLayer(state.layer.group);
            state.layer.destroy();
        }
        state.layer = null;
        state.parsed = null;
        settleWaiters(state, new DOMException('The file was removed.', 'AbortError'));
    }

    /** Shows or hides a file at once, saves that on the server, and undoes it if saving fails. */
    async function setVisible(id, visible) {
        const state = files.get(id);
        if (!state || state.meta.visible === visible) {
            return;
        }
        state.meta = { ...state.meta, visible };
        applyVisibility(state);
        notify(id);
        try {
            const saved = await saveVisibility(id, visible);
            if (files.has(id)) {
                state.meta = { ...state.meta, ...saved };
            }
        } catch (error) {
            if (files.has(id)) {
                state.meta = { ...state.meta, visible: !visible };
                applyVisibility(state);
                notify(id);
            }
            throw error;
        }
    }

    /** Deletes the file on the server, then removes only its own layers from the map. */
    async function remove(id) {
        const state = files.get(id);
        if (!state) {
            return;
        }
        await deleteFile(id);
        release(state);
        files.delete(id);
        notify(null);
    }

    /** Loads a file again after an error. */
    function retry(id) {
        const state = files.get(id);
        if (state && state.status === 'error') {
            state.status = 'idle';
            if (state.meta.visible) {
                enqueue(state);
            }
            notify(id);
        }
    }

    function restyle(style) {
        for (const state of files.values()) {
            state.layer?.restyle(style);
        }
    }

    /** The area of all shown files that are drawn (null when there is none). */
    function visibleBounds() {
        const L = window.L;
        const bounds = L.latLngBounds([]);
        for (const state of files.values()) {
            if (state.meta.visible && state.layer?.bounds) {
                bounds.extend(state.layer.bounds);
            }
        }
        return bounds.isValid() ? bounds : null;
    }

    /** Resolves with the file's state once it is shown and drawn (it is made visible if needed). */
    async function ensureShown(id) {
        const state = files.get(id);
        if (!state) {
            throw new Error('This file is no longer on the map. It may have been deleted.');
        }
        if (!state.meta.visible) {
            await setVisible(id, true);
        }
        return whenReady(state);
    }

    return Object.freeze({
        sync,
        add,
        setVisible,
        remove,
        retry,
        restyle,
        visibleBounds,
        ensureShown,
        get: (id) => files.get(id) ?? null,
        all: () => [...files.values()],
        has: (id) => files.has(id),
    });
}
