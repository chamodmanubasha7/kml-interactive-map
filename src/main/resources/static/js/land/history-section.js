/** Editing history: every saved version, its shape on the map, what changed, and restoring it. */
import { fetchLandHistory, fetchLandVersion, restoreLandVersion } from '../core/api.js';
import { formatAcres, formatDate, formatHectares, formatMetres, integer, M2_PER_ACRE } from '../core/format.js';
import { mapMotion } from '../core/motion.js';
import { parcelPreview } from '../core/parcel-preview.js';
import { button, describeError, el, showToast } from '../core/ui.js';
import { DETAIL_LABELS } from './facts-sections.js';
import { signed } from './parts.js';

const TYPES = {
    ORIGINAL: 'Original from the KML file', DETAILS: 'Land details changed', GEOMETRY: 'Boundary changed',
    DETAILS_AND_GEOMETRY: 'Boundary and details changed', RESTORE: 'Earlier version restored',
};

/** @param onRestored called after a restore; onChoose(version|null) keeps the address up to date */
export function createHistorySection(box, { id, reference, map }, { onRestored, onChoose }) {
    const L = window.L;
    const layer = L.layerGroup().addTo(map);
    const versions = new Map(); // number -> full version
    let history = null;
    let chosen = null;

    const get = async (n) => {
        if (!versions.has(n)) {
            versions.set(n, await fetchLandVersion(id, n));
        }
        return versions.get(n);
    };

    async function load(wanted = null) {
        box.replaceChildren(el('div', 'loading-line late', 'Loading the history…'));
        try {
            history = await fetchLandHistory(id);
        } catch (error) {
            const problem = el('div', 'notice is-error');
            problem.setAttribute('role', 'alert');
            problem.append(el('p', '', `The history could not be loaded. ${describeError(error)}`), button('Try again', 'btn-secondary btn-sm mt-2', null, () => load(wanted)));
            box.replaceChildren(problem);
            return;
        }
        if (!history.versions.length) {
            const empty = el('div', 'panel empty');
            const link = el('a', 'btn btn-secondary', 'Edit land details');
            link.href = `land-edit.html#land=${id}`;
            empty.append(el('h2', '', 'No changes saved yet'), el('p', '', 'This land record is exactly as in its KML file. Every change you save appears here and can be undone.'), link);
            box.replaceChildren(empty);
            return;
        }
        render();
        if (history.versions.some((v) => v.version === wanted)) {
            show(wanted);
        }
    }

    function render() {
        const list = el('ol', 'versions panel');
        list.setAttribute('aria-label', 'Saved versions, newest first');
        const sorted = [...history.versions].sort((a, b) => b.version - a.version);
        sorted.forEach((v, i) => {
            const before = sorted[i + 1];
            const li = el('li', 'version');
            li.dataset.version = String(v.version);
            const thumb = el('span');
            const words = el('div');
            const title = v.changeType === 'RESTORE' && v.restoredFrom ? `Version ${v.restoredFrom} restored` : TYPES[v.changeType] ?? v.changeType;
            words.append(el('h2', '', `${title}${v.current ? ' (current)' : ''}`),
                el('p', '', `Version ${v.version}, ${formatDate(v.modifiedAt)}${v.modifiedBy ? `, ${v.modifiedBy}` : ''}`));
            if (v.changeDescription) {
                words.append(el('p', '', v.changeDescription));
            }
            const now = v.netArea.squareMetres;
            const then = before?.netArea.squareMetres;
            words.append(el('div', 'version-area', before && v.geometryChanged
                ? `${formatAcres(then)} before, ${formatAcres(now)} after (${signed((now - then) / M2_PER_ACRE, 2)})` : formatAcres(now)));
            const actions = el('div', 'version-actions');
            const look = el('button', 'link-btn', 'Show on the map');
            look.type = 'button';
            look.setAttribute('aria-pressed', 'false');
            look.addEventListener('click', () => (chosen === v.version ? hide() : show(v.version)));
            actions.append(look);
            if (!v.current) {
                const restore = el('button', 'link-btn', 'Restore this version');
                restore.type = 'button';
                restore.addEventListener('click', () => askRestore(v, restore));
                actions.append(restore);
            }
            const save = el('button', 'link-btn', 'Download GeoJSON');
            save.type = 'button';
            save.addEventListener('click', () => download(v.version));
            actions.append(save);
            words.append(actions);
            li.append(thumb, words);
            list.append(li);
            if (i < 30) {
                get(v.version).then((full) => {
                    const g = full.geometry;
                    thumb.replaceWith(parcelPreview({ polygons: [g.type === 'Polygon' ? [g.coordinates] : g.coordinates] }, { width: 96, height: 72 }));
                }).catch(() => {});
            }
        });
        box.replaceChildren(list, el('p', 'mt-3', 'No version is ever overwritten. Restoring one saves it again as the newest version.'));
    }

    async function show(number) {
        let full;
        try {
            full = await get(number);
        } catch (error) {
            showToast({ type: 'error', title: 'The version could not be loaded', message: describeError(error), key: 'version', replace: true });
            return;
        }
        chosen = number;
        layer.clearLayers();
        const current = await get(history.currentVersion);
        const same = JSON.stringify(current.geometry) === JSON.stringify(full.geometry);
        const add = (style) => L.geoJSON(full.geometry, { pane: 'landPane', interactive: false, style: { fill: false, ...style } }).addTo(layer);
        if (!same) {
            add({ color: '#ffffff', weight: 6, opacity: 0.9 });
            add({ color: '#806a50', weight: 3, dashArray: '8 6' });
        }
        map.fitBounds(L.geoJSON(full.geometry).getBounds(), { padding: [40, 40], maxZoom: 19, ...mapMotion() });
        for (const li of box.querySelectorAll('.version')) {
            const on = Number(li.dataset.version) === number;
            li.classList.toggle('is-shown', on);
            li.querySelector('[aria-pressed]').setAttribute('aria-pressed', String(on));
            li.querySelector('[aria-pressed]').textContent = on ? 'Hide from the map' : 'Show on the map';
            li.querySelector('.version-detail')?.remove();
            if (on) {
                li.append(describe(full, current, same));
            }
        }
        onChoose(number);
    }

    function describe(full, current, same) {
        const wrap = el('div', 'version-detail');
        const s = full.summary;
        wrap.append(el('p', '', `${same ? 'Its boundary is the same as the current one.' : 'The dashed brown line is this version; the solid line is the current boundary.'} `
            + `${formatHectares(s.netArea.squareMetres)}, perimeter ${formatMetres(s.perimeter)}, ${integer(s.pointCount)} points.`));
        const changed = DETAIL_LABELS.filter(([key]) => (full.details[key] ?? null) !== (current.details[key] ?? null));
        if (changed.length) {
            wrap.append(el('p', '', `Details that differ from now: ${changed.map(([key, label]) => `${label.toLowerCase()} was “${full.details[key] ?? 'empty'}”`).join(', ')}.`));
        }
        return wrap;
    }

    function hide() {
        chosen = null;
        layer.clearLayers();
        for (const li of box.querySelectorAll('.version.is-shown')) {
            li.classList.remove('is-shown');
            li.querySelector('.version-detail')?.remove();
            li.querySelector('[aria-pressed]').setAttribute('aria-pressed', 'false');
            li.querySelector('[aria-pressed]').textContent = 'Show on the map';
        }
        onChoose(null);
    }

    function askRestore(v, trigger) {
        const dialog = document.getElementById('restore-dialog');
        const form = document.getElementById('restore-form');
        const note = document.getElementById('restore-note');
        const problem = document.getElementById('restore-error');
        const ok = document.getElementById('restore-confirm');
        const modal = window.bootstrap.Modal.getOrCreateInstance(dialog);
        document.getElementById('restore-title').textContent = `Restore version ${v.version}?`;
        document.getElementById('restore-text').textContent = `Its boundary (${formatAcres(v.netArea.squareMetres)}) and details become version ${history.currentVersion + 1}. The current version stays in the history, and the original KML file is not changed.`;
        note.value = '';
        problem.hidden = true;
        ok.disabled = false;
        dialog.addEventListener('hidden.bs.modal', () => trigger.isConnected && trigger.focus(), { once: true });
        form.onsubmit = async (event) => {
            event.preventDefault();
            ok.disabled = true;
            ok.textContent = 'Restoring…';
            try {
                const saved = await restoreLandVersion(id, v.version, { baseVersion: history.currentVersion, changeDescription: note.value.trim() || null });
                modal.hide();
                showToast({ type: 'success', title: `Version ${v.version} restored`, message: `Saved as version ${saved.edit.version}.` });
                onRestored();
            } catch (error) {
                problem.hidden = false;
                problem.textContent = `Nothing was restored. ${describeError(error)}`;
            } finally {
                ok.disabled = false;
                ok.textContent = 'Restore this version';
            }
        };
        modal.show();
    }

    async function download(number) {
        try {
            const full = await get(number);
            const s = full.summary;
            const text = JSON.stringify({ type: 'FeatureCollection', features: [{ type: 'Feature', geometry: full.geometry, properties: {
                reference, version: s.version, savedAt: s.modifiedAt, savedBy: s.modifiedBy, change: s.changeDescription, enteredByUser: full.details,
                calculated: { netArea_m2: s.netArea.squareMetres, perimeter_m: s.perimeter }, notice: 'Not an official survey or a registered legal boundary.' } }] }, null, 2);
            const link = el('a');
            link.href = URL.createObjectURL(new Blob([text], { type: 'application/geo+json' }));
            link.download = `${reference}-v${s.version}.geojson`;
            link.click();
            setTimeout(() => URL.revokeObjectURL(link.href), 60_000);
        } catch (error) {
            showToast({ type: 'error', title: 'The version could not be downloaded', message: describeError(error) });
        }
    }

    return { load, leave: () => { layer.clearLayers(); chosen = null; }, remove: () => layer.remove() };
}
