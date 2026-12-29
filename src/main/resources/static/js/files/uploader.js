/**
 * Upload of KML files, and of other formats that the server converts to KML: chosen with the button, or dropped anywhere on the page.
 *
 *  1. The browser checks the file first: its name must end in a known format, and it must not be empty or larger than
 *     the server's limit. A wrong file is reported at once, without sending anything.
 *  2. The bar shows what has really been sent (XMLHttpRequest progress). When everything is sent and the
 *     server reads the file, the bar has no percentage, because none is known.
 *  3. The server answers with a summary of the saved file, or with the reason why it refused the file.
 *
 * Several files are uploaded one after the other; each has its own row with its own result.
 */
import { ApiError, fetchSettings, uploadKml } from '../core/api.js';
import { describeError, displayFileName, el, formatSize, icon, showToast } from '../core/ui.js';
import { countsText } from './file-list.js';
import { ACCEPT, extensionOf, IMPORT_FORMATS, importWithDialog } from './import-dialog.js';

/** Failures caused by the connection or the server (not by the file): "Try again" is offered. */
const RETRYABLE_CODES = new Set(['NETWORK_ERROR', 'TIMEOUT', 'BAD_RESPONSE', 'DATABASE_UNAVAILABLE', 'STORAGE_ERROR', 'INTERNAL_ERROR']);

/**
 * @param elements  buttons (open the file chooser), input, hints (show the limit), list (one row per file), announcer, overlay, dropZone (optional)
 * @param options   reveal(): makes the rows visible; onUploaded(saved); onDuplicate(existingId); onFinished(savedFiles)
 */
export function createUploader({ buttons, input, hints = [], list, announcer, overlay, dropZone = null },
    { reveal = () => {}, onUploaded = () => {}, onDuplicate = () => {}, onFinished = () => {} } = {}) {
    let settings = null;
    let running = false;
    const queue = []; // { file, row }

    input.accept = ACCEPT;
    buttons.forEach((b) => b.addEventListener('click', () => input.click()));
    input.addEventListener('change', () => {
        const files = Array.from(input.files ?? []);
        input.value = ''; // so that choosing the same file again starts a new upload
        enqueue(files);
    });
    installDropTarget(overlay, dropZone, receiveDrop);
    loadSettings();

    /** The server's limits; without them the server alone checks the size. */
    function loadSettings() {
        fetchSettings().then((value) => {
            if (Number.isFinite(value?.maxFileSizeBytes)) {
                settings = value;
                hints.forEach((hint) => { hint.textContent = `KML, KMZ, GeoJSON, GPX, CSV, Shapefile (ZIP) or GeoPackage, up to ${value.maxFileSizeText} each`; });
            }
        }).catch((error) => console.warn('The upload limits could not be loaded:', describeError(error)));
    }

    function receiveDrop(dataTransfer) {
        const folders = new Set(Array.from(dataTransfer.items ?? []).filter((item) => item.kind === 'file' && item.webkitGetAsEntry?.()?.isDirectory)
            .map((item) => item.getAsFile?.()).filter(Boolean).map((f) => f.name));
        if (folders.size > 0) {
            showToast({ type: 'warning', title: 'Folders cannot be uploaded', key: 'upload-folders',
                message: 'Open the folder and drop the files themselves.' });
        }
        enqueue(Array.from(dataTransfer.files ?? []).filter((file) => !folders.has(file.name)));
    }

    function enqueue(files) {
        if (files.length === 0) {
            return;
        }
        if (!settings) {
            loadSettings();
        }
        reveal();
        list.hidden = false;
        if (!running) {
            list.replaceChildren(); // the results of the last upload make room
        }
        for (const file of files) {
            const job = { file, row: createRow(displayFileName(file.name)) };
            queue.push(job);
            job.row.set('waiting', 'bi-clock', 'Waiting');
            list.append(job.row.item);
        }
        if (!running) {
            run();
        }
    }

    async function run() {
        running = true;
        const saved = [];
        while (queue.length > 0) {
            const result = await uploadOne(queue.shift());
            if (result) {
                saved.push(result);
            }
        }
        running = false;
        onFinished(saved);
    }

    async function uploadOne({ file, row }) {
        const name = displayFileName(file.name);
        const problem = checkFile(file, name);
        if (problem) {
            fail(row, name, 'Not accepted', problem, null);
            return null;
        }
        if (IMPORT_FORMATS[extensionOf(file.name)]) {
            return convertOne(file, name, row);
        }
        const controller = new AbortController();
        row.set('uploading', null, 'Uploading');
        row.action('Cancel', () => controller.abort());
        const bar = row.bar(name);
        announcer.textContent = `Uploading ${name}.`;
        try {
            const saved = await uploadKml(file, {
                signal: controller.signal,
                onProgress: ({ phase, loaded, total }) => {
                    if (phase === 'processing') {
                        row.text.textContent = 'Reading file';
                        row.action(null);
                        bar.indeterminate();
                    } else if (total > 0) {
                        bar.set(loaded / total);
                        row.text.textContent = `${formatSize(Math.min(loaded, file.size))} of ${formatSize(file.size)}`;
                    }
                },
            });
            row.clear();
            return succeed(row, name, 'Uploaded', saved);
        } catch (error) {
            row.clear();
            if (controller.signal.aborted && !(error instanceof ApiError)) {
                row.set('cancelled', 'bi-slash-circle', 'Cancelled');
                announcer.textContent = `The upload of ${name} was cancelled.`;
            } else {
                refuse(row, name, error, file);
            }
            return null;
        }
    }

    /** Another format: checked first, converted by the server after the person agreed. */
    async function convertOne(file, name, row) {
        row.set('uploading', null, 'Checking the file');
        announcer.textContent = `Checking ${name}.`;
        try {
            const saved = await importWithDialog(file);
            if (saved) {
                return succeed(row, name, 'Converted and saved', saved);
            }
            row.set('cancelled', 'bi-slash-circle', 'Not imported');
        } catch (error) {
            refuse(row, name, error, file);
        }
        return null;
    }

    function succeed(row, name, title, saved) {
        row.set('success', 'bi-check-lg', title);
        row.text.replaceChildren(countsText(saved));
        const notes = Array.isArray(saved.warnings) ? saved.warnings : [];
        if (notes.length) {
            const ul = el('ul');
            notes.forEach((note) => ul.append(el('li', '', note)));
            row.text.append(ul);
        }
        announcer.textContent = `${name} was uploaded: ${countsText(saved)}.`;
        onUploaded(saved);
        return saved;
    }

    function refuse(row, name, error, file) {
        if (error instanceof ApiError && error.code === 'DUPLICATE_FILE') {
            row.set('duplicate', 'bi-files', 'Already uploaded');
            row.text.textContent = describeError(error);
            announcer.textContent = `${name} was already uploaded.`;
            if (error.details?.existingId) {
                onDuplicate(error.details.existingId);
            }
            return;
        }
        console.warn(`The upload of "${name}" failed:`, error);
        const retryable = RETRYABLE_CODES.has(error?.code) || error?.status >= 500;
        fail(row, name, retryable ? 'Upload failed' : 'Not accepted', describeError(error), retryable ? file : null);
    }

    function fail(row, name, label, message, retryFile) {
        row.set('error', 'bi-exclamation-octagon', label);
        row.text.textContent = message;
        announcer.textContent = `${name}: ${label}. ${message}`;
        if (retryFile) {
            row.action('Try again', () => {
                row.clear();
                row.set('waiting', 'bi-clock', 'Waiting');
                queue.push({ file: retryFile, row });
                if (!running) {
                    run();
                }
            });
        }
    }

    /** The checks the browser can make without sending the file (the server makes them again). */
    function checkFile(file, name) {
        const extension = extensionOf(name);
        if (extension !== 'kml' && !IMPORT_FORMATS[extension]) {
            return ['shp', 'dbf', 'shx', 'prj'].includes(extension) ? 'A shapefile has several parts. Put the .shp, .shx, .dbf and .prj files into one ZIP file and upload that.'
                : 'This format is not supported. Use KML, KMZ, GeoJSON, GPX, CSV, a zipped Shapefile or a GeoPackage.';
        }
        if (file.size === 0) {
            return 'The file is empty.';
        }
        const max = settings?.maxFileSizeBytes;
        return Number.isFinite(max) && file.size > max
            ? `The file is ${formatSize(file.size)}. The largest file that can be uploaded is ${formatSize(max)}.` : null;
    }

    return Object.freeze({ enqueue, isBusy: () => running, choose: () => input.click() });
}

/** One file in the list of uploads. */
function createRow(name) {
    const item = el('li', 'upload-row');
    let glyph = icon('bi-clock');
    const body = el('div');
    const label = el('div', 'upload-label');
    const text = el('div', 'upload-text');
    const side = el('div');
    body.append(el('div', 'upload-name', name), label, text);
    item.append(glyph, body, side);
    let track = null;
    const row = {
        item, text,
        set(state, iconName, title) {
            item.dataset.state = state;
            const next = iconName ? icon(iconName) : el('span', 'spinner-border spinner-border-sm');
            next.setAttribute('aria-hidden', 'true');
            glyph.replaceWith(next);
            glyph = next;
            label.textContent = title;
        },
        action(title, onClick) {
            side.replaceChildren();
            if (title) {
                const b = el('button', 'link-btn', title);
                b.type = 'button';
                b.addEventListener('click', onClick);
                side.append(b);
            }
        },
        bar() {
            track = el('div', 'upload-bar');
            const fill = el('i');
            track.append(fill);
            track.setAttribute('role', 'progressbar');
            track.setAttribute('aria-label', `Upload of ${name}`);
            body.append(track);
            return {
                set(part) {
                    fill.style.transform = `scaleX(${Math.min(1, part).toFixed(4)})`;
                    track.setAttribute('aria-valuenow', String(Math.floor(Math.min(1, part) * 100)));
                },
                indeterminate() {
                    fill.style.transform = '';
                    track.classList.add('is-indeterminate');
                    track.removeAttribute('aria-valuenow');
                },
            };
        },
        clear() {
            track?.remove();
            track = null;
            text.replaceChildren();
            row.action(null);
        },
    };
    return row;
}

/**
 * Lets the user drop a file anywhere on the page. While a file is dragged over
 * the window an overlay shows that it can be dropped. A dropped file never
 * makes the browser leave the page (by default it would open the file).
 */
function installDropTarget(overlay, dropZone, onDrop) {
    const mark = (on) => dropZone?.classList.toggle('is-over', on);
    let depth = 0;
    let watchdog = 0;
    const carriesFiles = (event) => Array.from(event.dataTransfer?.types ?? []).includes('Files');
    const hide = () => {
        depth = 0;
        clearTimeout(watchdog);
        overlay.hidden = true;
        mark(false);
    };

    window.addEventListener('dragenter', (event) => {
        if (!carriesFiles(event)) {
            return;
        }
        event.preventDefault();
        depth += 1;
        overlay.hidden = false;
        mark(true);
    });
    window.addEventListener('dragover', (event) => {
        if (!carriesFiles(event)) {
            return;
        }
        event.preventDefault(); // allows the drop
        event.dataTransfer.dropEffect = 'copy';
        overlay.hidden = false;
        // Browsers repeat dragover while a file is held over the page. When they stop without a
        // dragleave or drop event (the drag was cancelled outside the window), the overlay goes away.
        clearTimeout(watchdog);
        watchdog = setTimeout(hide, 1000);
    });
    window.addEventListener('dragleave', (event) => {
        if (!carriesFiles(event)) {
            return;
        }
        depth = Math.max(0, depth - 1);
        if (depth === 0) {
            hide();
        }
    });
    window.addEventListener('drop', (event) => {
        if (!carriesFiles(event)) {
            return;
        }
        event.preventDefault(); // the browser must not open the file instead of this page
        hide();
        onDrop(event.dataTransfer);
    });
}
