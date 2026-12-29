/** The KML files page: upload, find, show or hide, open, download and delete. */
import { deleteFile, downloadUrl, fetchFiles, fetchLands, fetchOutlines, saveVisibility } from '../core/api.js';
import { formatDate, plural } from '../core/format.js';
import { arrive, prefersReducedMotion } from '../core/motion.js';
import { parcelPreview } from '../core/parcel-preview.js';
import { button, describeError, displayFileName, el, emptyOutline, formatSize, iconButton, installGlobalErrorReporting, showToast } from '../core/ui.js';
import { createDeleteDialog } from '../files/delete-dialog.js';
import { countsText } from '../files/file-list.js';
import { fetchImports, importSourceUrl } from '../core/platform.js';
import { createUploader } from '../files/uploader.js';

installGlobalErrorReporting();

const byId = (id) => document.getElementById(id);
const text = byId('filter-text');
const kind = byId('filter-kind');
const sort = byId('sort');
const askDelete = createDeleteDialog(byId('delete-dialog'));

let files = [];
let lands = [];
let outlines = [];
let imports = new Map(); // file id -> the file of another format it was converted from
let added = new Set(); // uploaded just now

const params = new URLSearchParams(window.location.search);
kind.value = params.get('with') ?? '';
kind.value ||= '';
sort.value = params.get('sort') ?? 'newest';
sort.value ||= 'newest';
text.value = params.get('q') ?? '';

createUploader({
    buttons: [byId('upload-button')], input: byId('file-input'), hints: [byId('upload-hint')], list: byId('uploads'),
    announcer: byId('announcer'), overlay: byId('drop-overlay'), dropZone: byId('drop-zone'),
}, {
    reveal: () => { added = new Set(); },
    onUploaded: (saved) => { added.add(saved.id); },
    onFinished: (saved) => saved.length && load(),
});
text.addEventListener('input', render);
kind.addEventListener('change', render);
sort.addEventListener('change', render);
load();

async function load() {
    byId('page-error').hidden = true;
    try {
        let sources;
        [files, lands, outlines, sources] = await Promise.all([fetchFiles(), fetchLands(), fetchOutlines(), fetchImports()]);
        imports = new Map(sources.map((s) => [s.fileId, s]));
        const first = byId('files-body').childElementCount === 0;
        render();
        arrive(first ? byId('files-body').children : byId('files-body').querySelectorAll('.is-new'), { step: 45 });
    } catch (error) {
        console.error('The files could not be loaded.', error);
        const box = byId('page-error');
        box.replaceChildren(el('p', '', `Your files could not be loaded. ${describeError(error)}`), button('Try again', 'btn-secondary btn-sm mt-2', null, load));
        box.hidden = false;
        byId('files-panel').hidden = files.length === 0;
    }
    byId('files-loading').hidden = true;
}

const MATCH = {
    polygons: (f) => f.polygonCount + f.mixedCount > 0, routes: (f) => f.lineCount > 0, locations: (f) => f.pointCount > 0,
    shown: (f) => f.visible, hidden: (f) => !f.visible,
};
const ORDER = {
    newest: (a, b) => b.uploadedAt.localeCompare(a.uploadedAt), oldest: (a, b) => a.uploadedAt.localeCompare(b.uploadedAt),
    name: (a, b) => a.originalFileName.localeCompare(b.originalFileName, undefined, { numeric: true }), largest: (a, b) => b.sizeBytes - a.sizeBytes,
};

function render() {
    const query = text.value.trim().toLowerCase();
    const shown = files.filter((f) => `${f.originalFileName} ${f.documentName ?? ''}`.toLowerCase().includes(query) && (MATCH[kind.value]?.(f) ?? true))
        .sort(ORDER[sort.value]);
    const address = new URLSearchParams();
    query && address.set('q', text.value.trim());
    kind.value && address.set('with', kind.value);
    sort.value !== 'newest' && address.set('sort', sort.value);
    history.replaceState(null, '', address.size ? `?${address}` : window.location.pathname);

    byId('files-panel').hidden = false;
    byId('tools').hidden = files.length === 0;
    byId('tools-count').textContent = shown.length === files.length ? `${plural(files.length, 'file')}, ${formatSize(files.reduce((n, f) => n + f.sizeBytes, 0))}`
        : `${shown.length} of ${plural(files.length, 'file')}`;
    byId('files-table').hidden = shown.length === 0;
    byId('files-body').replaceChildren(...shown.map(row));
    const empty = byId('files-empty');
    empty.hidden = shown.length > 0;
    if (files.length === 0) {
        empty.replaceChildren(emptyOutline(), el('h2', '', 'No files yet'), el('p', '', 'Upload a KML file, or a KMZ, GeoJSON, GPX, CSV, Shapefile (ZIP) or GeoPackage file exported from Google Earth or a GIS.'));
    } else if (shown.length === 0) {
        empty.replaceChildren(el('h2', '', 'No file matches'), el('p', '', 'Change the search or show all files.'), button('Show all files', 'btn-secondary', null, () => {
            text.value = '';
            kind.value = '';
            render();
            text.focus();
        }));
    }
}

function row(file) {
    const name = displayFileName(file.originalFileName);
    const tr = el('tr');
    tr.setAttribute('role', 'row');
    const cell = (className, ...content) => {
        const td = el('td', className);
        td.setAttribute('role', 'cell');
        td.append(...content);
        tr.append(td);
        return td;
    };
    const own = outlines.filter((o) => o.fileId === file.id && o.coordinates).map((o) => o.coordinates);
    cell('cell-preview', parcelPreview({ polygons: own, bounds: file.bounds, iconName: own.length ? null : file.lineCount ? 'bi-bezier2' : file.bounds ? 'bi-geo-alt-fill' : 'bi-slash-circle' }));
    tr.classList.toggle('is-new', added.has(file.id));
    const about = cell('cell-name', el('div', 'file-name', name), el('div', 'file-note', countsText(file)));
    const source = imports.get(file.id);
    if (source) {
        const original = el('a', '', displayFileName(source.originalName));
        original.href = importSourceUrl(file.id);
        original.setAttribute('download', '');
        const note = el('div', 'file-note', 'Converted from ');
        note.append(original);
        about.append(note);
    }
    if (added.has(file.id)) {
        about.append(el('div', 'file-note', 'Uploaded just now'));
    }
    if (!file.contentAvailable) {
        about.append(el('div', 'file-note is-problem', 'The stored file is missing. Delete this entry and upload the file again.'));
    }
    const time = el('time', '', formatDate(file.uploadedAt));
    time.dateTime = file.uploadedAt;
    cell('cell-date', time);
    cell('cell-size n', formatSize(file.sizeBytes));

    const box = el('label', 'form-check form-switch');
    const input = el('input', 'form-check-input');
    const state = el('span', '', file.visible ? 'Shown' : 'Hidden');
    input.type = 'checkbox';
    input.setAttribute('role', 'switch');
    input.setAttribute('aria-label', `Show ${name} on the map`);
    input.checked = file.visible;
    input.addEventListener('change', async () => {
        input.disabled = true;
        state.textContent = input.checked ? 'Shown' : 'Hidden';
        try {
            file.visible = (await saveVisibility(file.id, input.checked)).visible;
        } catch (error) {
            input.checked = file.visible;
            showToast({ type: 'error', title: 'The change was not saved', message: describeError(error), key: 'visible', replace: true });
        }
        state.textContent = file.visible ? 'Shown' : 'Hidden';
        input.disabled = false;
        input.focus();
    });
    box.append(input, state);
    cell('cell-map', box);

    const actions = el('div', 'file-actions');
    const open = el('a', 'btn btn-secondary btn-sm', 'Open on map');
    open.href = `map.html?file=${encodeURIComponent(file.id)}`;
    open.setAttribute('aria-label', `Open on map: ${name}`);
    const download = iconButton('bi-download', `Download ${name}`, null, { href: downloadUrl(file.id) });
    download.setAttribute('download', '');
    download.dataset.tip = source ? 'Download converted KML' : 'Download original KML';
    const remove = iconButton('bi-trash', `Delete ${name}`, () => askDelete(file, lands.filter((l) => l.fileId === file.id).length, remove, async () => {
        await deleteFile(file.id);
        if (!prefersReducedMotion()) { // the row leaves only after the server has deleted the file
            await tr.animate({ opacity: [1, 0], transform: ['none', 'translateX(-24px)'] }, { duration: 220, easing: 'ease-in' }).finished;
        }
        files = files.filter((f) => f !== file);
        lands = lands.filter((l) => l.fileId !== file.id);
        render();
        showToast({ type: 'success', title: 'File deleted', message: name, key: 'delete', replace: true });
    }), { danger: true });
    remove.dataset.tip = 'Delete file';
    actions.append(open, download, remove);
    cell('cell-actions', actions);
    return tr;
}
