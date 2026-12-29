/** Boundary details: every point, the distance to the next one, and the distance between any two points. */
import { decimal, formatMetres, integer } from '../core/format.js';
import { button, copyText, el, iconButton } from '../core/ui.js';
import { compass, inverse } from '../map/geodesy.js';
import { heading, panel, table } from './parts.js';

const ROWS = 250;

export function createBoundarySection(box, { rings, overlay, edited }) {
    let ringIndex = 0;
    let shown = ROWS;
    let picked = [];
    let body = null;
    let from = null;
    let to = null;
    let result = null;

    function render() {
        const ring = rings[ringIndex];
        box.replaceChildren();
        const bar = el('div', 'toolbar');
        bar.append(heading(`${integer(ring.points.length)} points`, edited ? 'user' : 'kml'));
        if (rings.length > 1) {
            const choose = el('select', 'form-select form-select-sm w-auto');
            choose.setAttribute('aria-label', 'Part of the boundary');
            rings.forEach((r, i) => choose.append(new Option(`Part ${r.section}, ${r.ring === 0 ? 'outer boundary' : `hole ${r.ring}`}`, String(i), false, i === ringIndex)));
            choose.addEventListener('change', () => {
                ringIndex = Number(choose.value);
                shown = ROWS;
                picked = [];
                overlay.clearSelection();
                render();
                box.querySelector('select').focus();
            });
            bar.append(choose);
        }
        // Drawing tools write 0 for every point when they have no altitude; such a column says nothing.
        const altitude = ring.points.some((p) => p.altitude);
        const t = table([['Point'], ['Latitude', true], ['Longitude', true], ...(altitude ? [['Altitude, m', true]] : []), ['To next point', true], ['Copy', false, true]], 'points-table');
        body = t.body;
        ring.points.slice(0, shown).forEach((p, i) => {
            const tr = el('tr', 'point-row');
            tr.dataset.index = String(i);
            tr.tabIndex = 0;
            tr.append(el('td', '', String(p.number)), el('td', 'n', Number(p.latitude).toFixed(6)), el('td', 'n', Number(p.longitude).toFixed(6)));
            if (altitude) {
                tr.append(el('td', 'n', p.altitude === null ? '' : decimal(p.altitude, 1)));
            }
            const copy = iconButton('bi-copy', `Copy point ${p.number}`, (event) => {
                event.stopPropagation();
                copyText(`${p.latitude}, ${p.longitude}`, copy);
            });
            const cell = el('td', 'n');
            cell.append(copy);
            tr.append(el('td', 'n', formatMetres(p.distanceToNext)), cell);
            tr.addEventListener('mouseenter', () => mark(i));
            tr.addEventListener('focus', () => mark(i));
            tr.addEventListener('click', () => pick(i));
            tr.addEventListener('keydown', (event) => event.key === 'Enter' && event.target === tr && pick(i));
            body.append(tr);
        });
        const scroll = el('div', 'table-scroll points-scroll');
        scroll.append(t.table);
        box.append(bar, panel(scroll));
        if (ring.points.length > shown) {
            box.append(button(`Show ${integer(Math.min(ROWS * 4, ring.points.length - shown))} more points`, 'btn-secondary mt-3', null, () => {
                shown += ROWS * 4;
                render();
            }));
        }
        box.append(el('p', 'mt-2', 'Coordinates are WGS 84 as stored, rounded here to 6 decimals; copying gives every decimal. The last point leads back to point 1.'));
        box.append(heading('Distance between two points', 'calc'), pairForm(ring));
    }

    function pairForm(ring) {
        const form = el('form', 'pair');
        form.noValidate = true;
        const field = (id, text, value) => {
            const wrap = el('div');
            const label = el('label', 'form-label', text);
            label.htmlFor = id;
            const input = el('input', 'form-control');
            Object.assign(input, { type: 'number', id, min: '1', max: String(ring.points.length), value: String(value), inputMode: 'numeric' });
            wrap.append(label, input);
            form.append(wrap);
            return input;
        };
        from = field('pair-from', 'From point', 1);
        to = field('pair-to', 'To point', Math.floor(ring.points.length / 2) + 1);
        const go = button('Measure', 'btn-secondary', null, () => {});
        go.type = 'submit';
        form.append(go);
        result = el('p', 'pair-result');
        result.setAttribute('role', 'status');
        form.addEventListener('submit', (event) => {
            event.preventDefault();
            const a = ring.points[Number(from.value) - 1];
            const b = ring.points[Number(to.value) - 1];
            if (!a || !b) {
                result.textContent = `Use point numbers from 1 to ${ring.points.length}.`;
                return;
            }
            const line = inverse(a.latitude, a.longitude, b.latitude, b.longitude);
            result.textContent = `${formatMetres(line.distance)} in a straight line${line.bearing === null ? '' : `, bearing ${decimal(line.bearing, 1)}° (${compass(line.bearing)})`}`;
            overlay.showPair(a, b, formatMetres(line.distance));
        });
        const wrap = el('div');
        wrap.append(form, result, el('p', '', 'Click two rows of the table, or two points on the map, to fill in the numbers.'));
        return wrap;
    }

    function mark(i) {
        overlay.highlightPoint(ringIndex, i);
        for (const tr of body.children) {
            tr.classList.toggle('is-current', Number(tr.dataset.index) === i);
        }
    }

    function pick(i) {
        mark(i);
        picked = [...picked.slice(-1), i];
        if (picked.length === 2) {
            [from.value, to.value] = picked.map((n) => String(n + 1));
        }
    }

    render();
    return {
        /** A point was clicked on the map. */
        show(r, i) {
            if (r !== ringIndex || i >= shown) {
                ringIndex = r;
                shown = Math.max(shown, i + ROWS);
                render();
            }
            pick(i);
            body.children[i]?.scrollIntoView({ block: 'nearest' });
        },
        leave: () => overlay.clearSelection(),
    };
}
