/** Building blocks of the land analysis sections. */
import { decimal } from '../core/format.js';
import { el } from '../core/ui.js';

export const SOURCES = { calc: 'Calculated', kml: 'From KML', osm: 'OpenStreetMap', user: 'Entered by you' };

export const source = (kind) => el('span', 'source', SOURCES[kind]);

export const absent = (text) => el('span', 'absent', text);

/** A section heading with the source of its values. */
export function heading(text, kind = null) {
    const h = el('h2', '', text);
    if (kind) {
        h.append(' ', source(kind));
    }
    return h;
}

/** Aligned label and value rows. A row is [label, value] with text or a node as value; `null` rows are left out. */
export function rows(list, className = 'measures') {
    const dl = el('dl', className);
    for (const entry of list.filter(Boolean)) {
        const [label, value, hint] = entry;
        const row = el('div', className === 'measures' ? 'measure' : '');
        const dt = el('dt', '', label);
        if (hint) {
            dt.append(el('small', '', hint));
        }
        const dd = el('dd');
        dd.append(value ?? '');
        row.append(dt, dd);
        dl.append(row);
    }
    return dl;
}

export function panel(...content) {
    const box = el('div', 'panel');
    box.append(...content);
    return box;
}

/** @param head [[text, numeric]] */
export function table(head, className = '') {
    const t = el('table', `table ${className}`);
    const tr = el('tr');
    for (const [text, numeric, hidden] of head) {
        const th = el('th', numeric ? 'n' : '', hidden ? null : text);
        if (hidden) {
            th.append(el('span', 'visually-hidden', text));
        }
        th.scope = 'col';
        tr.append(th);
    }
    const thead = el('thead');
    thead.append(tr);
    const tbody = el('tbody');
    t.append(thead, tbody);
    return { table: t, body: tbody };
}

export const degrees = (value) => Number(value).toFixed(7);
const rounded = (value, digits) => Number(Number(value).toFixed(digits));
export const signed = (value, digits) => `${rounded(value, digits) > 0 ? '+' : rounded(value, digits) < 0 ? '−' : ''}${decimal(Math.abs(value), digits)}`;
