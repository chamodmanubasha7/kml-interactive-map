/** Charts drawn as plain SVG and HTML: small, sharp, readable by keyboard, each with its numbers as text. */
import { el } from './ui.js';

const SVG = 'http://www.w3.org/2000/svg';
export const SERIES = ['#2f7d4f', '#3f6fa8', '#b8741a']; // checked for colour vision deficiencies in this order

function svg(tag, attributes = {}, text = null) {
    const node = document.createElementNS(SVG, tag);
    Object.entries(attributes).forEach(([k, v]) => node.setAttribute(k, v));
    if (text !== null) {
        node.textContent = text;
    }
    return node;
}

/** Bars side by side with their names: [{name, value, text, href, note}]. */
export function barList(items, { label, onPick = null } = {}) {
    const max = Math.max(...items.map((i) => i.value), 0) || 1;
    const list = el('ul', 'bar-list');
    list.setAttribute('aria-label', label);
    for (const item of items) {
        const li = el('li');
        const row = el(onPick ? 'button' : 'div', 'bar-row');
        if (onPick) {
            row.type = 'button';
            row.addEventListener('click', () => onPick(item));
        }
        const track = el('span', 'bar-track');
        const fill = el('i');
        fill.style.width = `${(item.value / max) * 100}%`;
        if (item.colour) {
            fill.style.background = item.colour;
        }
        track.append(fill);
        row.append(el('span', 'bar-name', item.name), el('span', 'bar-value', item.text ?? String(item.value)), track);
        if (item.note) {
            row.dataset.tip = item.note;
        }
        li.append(row);
        list.append(li);
    }
    return list;
}

/** Round axis steps that cover the range. */
function ticks(min, max, count) {
    const raw = (max - min) / count || 1;
    const power = 10 ** Math.floor(Math.log10(raw));
    const step = [1, 2, 5, 10].map((f) => f * power).find((s) => s >= raw);
    const out = [];
    for (let v = Math.floor(min / step) * step; v <= max + step * 0.999; v += step) {
        out.push(Number(v.toFixed(6)));
    }
    return out;
}

/** Counts per month, one small row of columns for each series: [{name, colour, values: [n]}], all on one scale. */
export function monthColumns(months, series) {
    const max = Math.max(1, ...series.flatMap((s) => s.values));
    const box = el('div', 'months');
    const names = months.map((m) => new Date(`${m}-15T00:00:00`));
    const long = new Intl.DateTimeFormat('en-GB', { month: 'long', year: 'numeric' });
    const short = new Intl.DateTimeFormat('en-GB', { month: 'short' });
    for (const s of series) {
        const total = s.values.reduce((a, b) => a + b, 0);
        const head = el('div', 'months-head');
        const key = el('i');
        key.style.background = s.colour;
        head.append(key, el('span', '', s.name), el('strong', '', String(total)));
        const row = el('div', 'months-row');
        row.setAttribute('role', 'img');
        row.setAttribute('aria-label', `${s.name}: ${names.map((d, i) => `${long.format(d)} ${s.values[i]}`).join(', ')}`);
        s.values.forEach((value, i) => {
            const slot = el('span', 'months-slot');
            slot.dataset.tip = `${long.format(names[i])}: ${value}`;
            const bar = el('i');
            bar.style.height = `${(value / max) * 100}%`;
            bar.style.background = s.colour;
            slot.append(bar);
            row.append(slot);
        });
        box.append(head, row);
    }
    const axis = el('div', 'months-axis');
    axis.setAttribute('aria-hidden', 'true');
    names.forEach((d, i) => axis.append(el('span', '', i % 2 === names.length % 2 ? '' : short.format(d))));
    box.append(axis);
    return box;
}

/**
 * A height profile. points: [{distance, elevation, inside}]. {@code onHover(point|null)} moves a mark on the map;
 * the arrow keys move it too.
 */
export function profileChart(points, { format, onHover = () => {} }) {
    const W = 340;
    const H = 170;
    const [left, right, top, bottom] = [40, 10, 12, 24];
    const low = Math.min(...points.map((p) => p.elevation));
    const high = Math.max(...points.map((p) => p.elevation));
    const pad = Math.max((high - low) * 0.12, 0.5);
    const levels = ticks(low - pad, high + pad, 4);
    const [min, max] = [levels[0], levels[levels.length - 1]];
    const length = points[points.length - 1].distance || 1;
    const x = (d) => left + (d / length) * (W - left - right);
    const y = (e) => H - bottom - ((e - min) / (max - min)) * (H - top - bottom);
    const root = svg('svg', { viewBox: `0 0 ${W} ${H}`, class: 'profile', role: 'img', tabindex: '0',
        'aria-label': `Height profile over ${format(length)}: from ${low.toFixed(1)} to ${high.toFixed(1)} metres above sea level` });
    for (const level of levels) {
        root.append(svg('line', { x1: left, x2: W - right, y1: y(level), y2: y(level), class: 'grid' }),
            svg('text', { x: left - 6, y: y(level) + 3.5, 'text-anchor': 'end' }, String(level)));
    }
    for (const d of [0, length / 2, length]) {
        root.append(svg('text', { x: x(d), y: H - 7, 'text-anchor': d === 0 ? 'start' : d === length ? 'end' : 'middle' }, format(d)));
    }
    const path = points.map((p, i) => `${i ? 'L' : 'M'}${x(p.distance).toFixed(1)} ${y(p.elevation).toFixed(1)}`).join('');
    root.append(svg('path', { d: `${path}L${x(length)} ${H - bottom}L${left} ${H - bottom}Z`, class: 'area' }));
    root.append(svg('path', { d: path, class: 'line' }));
    // The part of the line inside the land is marked along the axis.
    let from = null;
    points.forEach((p, i) => {
        if (p.inside && from === null) {
            from = p.distance;
        }
        if (from !== null && (!p.inside || i === points.length - 1)) {
            root.append(svg('line', { x1: x(from), x2: x(p.distance), y1: H - bottom, y2: H - bottom, class: 'inside' }));
            from = null;
        }
    });
    const hair = svg('line', { y1: top, y2: H - bottom, class: 'hair' });
    const dot = svg('circle', { r: 4.5, class: 'dot' });
    root.append(hair, dot);
    const readout = el('p', 'chart-readout');
    readout.setAttribute('aria-live', 'polite');
    const rest = `Lowest ${low.toFixed(1)} m, highest ${high.toFixed(1)} m`;
    let at = -1;
    const show = (i) => {
        at = i;
        const p = points[i];
        root.classList.toggle('is-active', Boolean(p));
        readout.textContent = p ? `${p.elevation.toFixed(1)} m at ${format(p.distance)}${p.inside ? '' : ', outside the land'}` : rest;
        if (p) {
            hair.setAttribute('x1', x(p.distance));
            hair.setAttribute('x2', x(p.distance));
            dot.setAttribute('cx', x(p.distance));
            dot.setAttribute('cy', y(p.elevation));
        }
        onHover(p ?? null);
    };
    show(-1);
    root.addEventListener('pointermove', (event) => {
        const rect = root.getBoundingClientRect();
        const d = (((event.clientX - rect.left) / rect.width) * W - left) / (W - left - right) * length;
        show(points.reduce((best, p, i) => (Math.abs(p.distance - d) < Math.abs(points[best].distance - d) ? i : best), 0));
    });
    root.addEventListener('pointerleave', () => show(-1));
    root.addEventListener('blur', () => show(-1));
    root.addEventListener('keydown', (event) => {
        const by = { ArrowRight: 1, ArrowLeft: -1 }[event.key];
        if (by) {
            event.preventDefault();
            show(Math.max(0, Math.min(points.length - 1, at + by)));
        }
    });
    const box = el('div', 'chart');
    box.append(root, readout);
    return box;
}
