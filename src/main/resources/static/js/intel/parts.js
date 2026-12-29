/** Pieces shared by the tools of the land intelligence page. */
import { origin } from '../core/forms.js';
import { formatMetres } from '../core/format.js';
import { el } from '../core/ui.js';

export { rows } from '../land/parts.js';

export function title(text, lead = null) {
    const head = el('header', 'tool-head');
    head.append(el('h2', '', text));
    if (lead) {
        head.append(el('p', '', lead));
    }
    return head;
}

export function section(text, ...content) {
    const box = el('section', 'tool-section');
    const [name, kind, detail] = [text].flat();
    const head = el('h3', '', name);
    if (kind) {
        head.append(origin(kind, detail));
    }
    box.append(head, ...content.filter(Boolean));
    return box;
}

export function tiles(list) {
    const dl = el('dl', 'tiles');
    for (const [label, value, wide] of list) {
        const box = el('div', wide ? 'is-wide' : '');
        box.append(el('dt', '', label), el('dd', '', value));
        dl.append(box);
    }
    return dl;
}

export function notes(list) {
    const ul = el('ul', 'tool-notes');
    list.forEach((text) => ul.append(el('li', '', text)));
    return ul;
}

/** A row that can be opened on the map. */
export function item({ title: name, detail, value, mark = null, onClick = null, onHover = null }) {
    const row = el(onClick ? 'button' : 'div', 'item');
    if (onClick) {
        row.type = 'button';
        row.addEventListener('click', onClick);
    }
    const words = el('span', 'item-text');
    words.append(el('strong', '', name));
    if (detail) {
        words.append(el('small', '', detail));
    }
    if (mark) {
        const dot = el('i', 'item-mark');
        dot.style.background = mark;
        row.append(dot);
    }
    row.append(words);
    if (value) {
        row.append(el('span', 'item-value', value));
    }
    if (onHover) {
        row.addEventListener('mouseenter', () => onHover(true));
        row.addEventListener('mouseleave', () => onHover(false));
        row.addEventListener('focus', () => onHover(true));
        row.addEventListener('blur', () => onHover(false));
    }
    return row;
}

const DIRECTIONS = { N: 'north', NE: 'north-east', E: 'east', SE: 'south-east', S: 'south', SW: 'south-west', W: 'west', NW: 'north-west' };
export const direction = (code) => DIRECTIONS[code] ?? code ?? '';
export const away = (metres, code) => (metres < 0.05 ? 'at the boundary' : `${formatMetres(metres)} ${direction(code)}`.trim());
export const percent = (share) => `${(share * 100).toLocaleString('en-US', { maximumFractionDigits: share > 0 && share < 0.1 ? 1 : 0 })}%`;
