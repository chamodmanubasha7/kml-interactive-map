/**
 * The saved KML files in the map's side panel. Each file is one map layer: a switch shows or hides it, and
 * it can be zoomed to, opened to list its placemarks, downloaded or deleted.
 * Rows are reused (keyed by file id), so updating one file does not rebuild the list.
 */
import { downloadUrl } from '../core/api.js';
import { integer, plural } from '../core/format.js';
import { describeError, displayFileName, el, icon, iconButton } from '../core/ui.js';
import { KIND_INFO } from '../map/locations.js';

const MAX_LISTED = 200;

/** "3 polygons, 1 route" */
export function countsText(meta) {
    const parts = [[meta.polygonCount, 'polygon'], [meta.lineCount, 'route'], [meta.pointCount, 'location'],
        [meta.mixedCount, 'combined shape']].filter(([n]) => n > 0).map(([n, one]) => plural(n, one));
    if (meta.noLocationCount > 0) {
        parts.push(`${integer(meta.noLocationCount)} without a location`);
    }
    return parts.length ? parts.join(', ') : 'Nothing to draw';
}

/**
 * @param elements list, empty, loading, error, noMatch, count
 * @param actions  previewOf(meta): a small picture of the file, setVisible(id, visible), zoomTo(id), askDelete(meta, trigger), retry(id), reload(), pick(state, feature)
 */
export function createFileList(elements, actions) {
    const rows = new Map(); // id -> row
    let states = [];
    let query = '';

    function render(list) {
        states = list;
        elements.loading.hidden = true;
        elements.error.hidden = true;
        elements.empty.hidden = list.length > 0;
        elements.count.textContent = integer(list.length);
        const wanted = new Set(list.map((state) => state.id));
        for (const [id, row] of rows) {
            if (!wanted.has(id)) {
                row.item.remove();
                rows.delete(id);
            }
        }
        list.forEach((state, position) => {
            let row = rows.get(state.id);
            if (!row) {
                row = createRow(state.id);
                rows.set(state.id, row);
            }
            if (elements.list.children[position] !== row.item) {
                elements.list.insertBefore(row.item, elements.list.children[position] ?? null);
            }
            update(row, state);
        });
        applyFilter();
    }

    function applyFilter() {
        let shown = 0;
        for (const state of states) {
            const match = `${state.meta.originalFileName} ${state.meta.documentName ?? ''}`.toLowerCase().includes(query);
            rows.get(state.id).item.hidden = !match;
            shown += match ? 1 : 0;
        }
        elements.noMatch.hidden = states.length === 0 || shown > 0;
    }

    function showLoadError(error) {
        elements.loading.hidden = true;
        elements.error.hidden = false;
        const retry = el('button', 'link-btn', 'Try again');
        retry.type = 'button';
        retry.addEventListener('click', () => {
            elements.error.hidden = true;
            elements.loading.hidden = false;
            actions.reload();
        });
        elements.error.replaceChildren(el('p', '', `Your files could not be loaded. ${describeError(error)}`), retry);
    }

    function createRow(id) {
        const item = el('li', 'layer');
        item.dataset.fileId = id;
        const head = el('div', 'layer-head');
        const toggle = el('div', 'form-check form-switch');
        const checkbox = el('input', 'form-check-input');
        checkbox.type = 'checkbox';
        checkbox.setAttribute('role', 'switch');
        checkbox.addEventListener('change', () => actions.setVisible(id, checkbox.checked));
        toggle.append(checkbox);
        const expand = el('button', 'layer-name');
        expand.type = 'button';
        expand.setAttribute('aria-expanded', 'false');
        expand.setAttribute('aria-controls', `layer-items-${id}`);
        const name = el('span', 'layer-title');
        const counts = el('span', 'layer-counts');
        expand.append(name, counts);
        const status = el('span', 'layer-status');
        const zoom = el('button', 'layer-photo'); // the picture of the file is the way to it
        zoom.type = 'button';
        zoom.addEventListener('click', () => actions.zoomTo(id));
        const menu = el('div', 'dropdown');
        const more = iconButton('bi-three-dots', 'More for this file');
        more.dataset.bsToggle = 'dropdown';
        more.dataset.bsConfig = '{"popperConfig":{"strategy":"fixed"}}';
        const menuList = el('ul', 'dropdown-menu dropdown-menu-end');
        const entry = (iconName, text, className, make) => {
            const li = el('li');
            const control = make();
            control.className = `dropdown-item ${className}`;
            control.append(icon(iconName), text);
            li.append(control);
            menuList.append(li);
            return control;
        };
        const download = entry('bi-download', 'Download original KML', '', () => el('a'));
        download.href = downloadUrl(id);
        download.setAttribute('download', '');
        const remove = entry('bi-trash', 'Delete file', 'is-danger', () => el('button'));
        remove.type = 'button';
        menu.append(more, menuList);
        head.append(zoom, expand, status, menu, toggle);
        const problem = el('div', 'layer-problem');
        problem.hidden = true;
        const items = el('ul', 'layer-items');
        items.id = `layer-items-${id}`;
        items.hidden = true;
        item.append(head, problem, items);
        const row = { item, state: null, open: false, listed: null, refs: { checkbox, name, counts, status, zoom, problem, items, expand, more } };
        expand.addEventListener('click', () => {
            row.open = !row.open;
            renderItems(row);
        });
        remove.addEventListener('click', () => actions.askDelete(row.state.meta, more));
        return row;
    }

    /** The placemarks of an opened file. */
    function renderItems(row) {
        const { items, expand } = row.refs;
        expand.setAttribute('aria-expanded', String(row.open));
        items.hidden = !row.open;
        if (!row.open || row.listed === row.state.parsed) {
            return;
        }
        row.listed = row.state.parsed;
        if (!row.state.parsed) {
            items.replaceChildren(el('li', 'layer-note', row.state.meta.visible ? 'Loading placemarks…' : 'Show the file to list its placemarks.'));
            return;
        }
        const features = row.state.parsed.features;
        items.replaceChildren(...features.slice(0, MAX_LISTED).map((feature) => {
            const li = el('li');
            const info = KIND_INFO[feature.kind] ?? KIND_INFO.NONE;
            const pick = el('button', 'layer-item');
            pick.type = 'button';
            pick.dataset.key = `${row.state.id}/${feature.index}`;
            pick.append(icon(info.icon), el('span', '', feature.name ?? 'Unnamed placemark'), el('span', 'visually-hidden', info.label));
            pick.addEventListener('click', () => actions.pick(row.state, feature));
            li.append(pick);
            return li;
        }));
        if (features.length > MAX_LISTED) {
            items.append(el('li', 'layer-note', `The first ${MAX_LISTED} of ${integer(features.length)}. Use the search for the others.`));
        }
    }

    function update(row, state) {
        const { checkbox, name, counts, status, zoom, problem } = row.refs;
        row.state = state;
        const m = state.meta;
        const title = displayFileName(m.originalFileName);
        name.textContent = title;
        counts.textContent = countsText(m);
        checkbox.checked = Boolean(m.visible);
        checkbox.setAttribute('aria-label', `Show ${title} on the map`);
        row.refs.more.setAttribute('aria-label', `More for ${title}`);
        zoom.setAttribute('aria-label', `Zoom to ${title}`);
        zoom.disabled = !m.bounds;
        const picture = actions.previewOf?.(m);
        if (picture && picture.key !== row.picture) {
            row.picture = picture.key;
            zoom.replaceChildren(picture.make());
        }
        row.item.classList.toggle('is-off', !m.visible);
        status.replaceChildren();
        if (state.status === 'loading' || state.status === 'queued') {
            const spinner = el('span', 'spinner-border spinner-border-sm late');
            spinner.setAttribute('role', 'status');
            spinner.setAttribute('aria-label', `Loading ${title}`);
            status.append(spinner);
        }
        problem.hidden = true;
        problem.replaceChildren();
        if (!m.contentAvailable) {
            problem.hidden = false;
            problem.append('The stored KML file is missing on the server. Delete this entry and upload the file again.');
        } else if (state.status === 'error') {
            problem.hidden = false;
            const retry = el('button', 'link-btn', 'Try again');
            retry.type = 'button';
            retry.addEventListener('click', () => actions.retry(state.id));
            problem.append(`Not drawn. ${describeError(state.error)} `, retry);
        } else if (m.visible && state.status === 'ready' && !state.layer?.bounds) {
            problem.hidden = false;
            problem.append('This file has no shapes or points with coordinates, so nothing is drawn.');
        }
        if (row.open) {
            renderItems(row);
        }
    }

    return Object.freeze({
        render, showLoadError,
        /** The pictures of the files may have changed. */
        refresh: () => states.length && render(states),
        filter(text) {
            query = text.trim().toLowerCase();
            applyFilter();
        },
        /** Marks the row of the selected placemark (null: none). */
        mark(fileId, index) {
            for (const node of elements.list.querySelectorAll('.is-current')) {
                node.classList.remove('is-current');
                node.removeAttribute('aria-current');
            }
            if (fileId) {
                rows.get(fileId)?.item.classList.add('is-current');
                const node = elements.list.querySelector(`[data-key="${CSS.escape(`${fileId}/${index}`)}"]`);
                node?.classList.add('is-current');
                node?.setAttribute('aria-current', 'true');
            }
        },
    });
}
