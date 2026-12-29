/** Lands next to this one: shared boundaries, overlaps and gaps, only from boundaries stored on this site. */
import { choices, failure, loading, notice } from '../core/forms.js';
import { formatAcres, formatMetres } from '../core/format.js';
import { fetchNeighbours } from '../core/platform.js';
import { el } from '../core/ui.js';
import { away, item, notes, percent, rows, section, title } from './parts.js';

const COLOUR = { OVERLAPS: '#a63d2f', ADJACENT: '#2f7d4f', NEAR: '#3f6fa8' };
const NAME = { OVERLAPS: 'Overlaps this land', ADJACENT: 'Shares a boundary', NEAR: 'Nearby' };
let radius = 100;
let tolerance = 0.5;

export function open(box, ctx) {
    const result = el('div');
    box.append(title('Neighbouring lands', 'Compares the boundary with the other lands your account may see.'),
        section('Search within', choices('Distance', [[0, 'Touching'], [100, '100 m'], [500, '500 m'], [2000, '2 km']], radius, (v) => { radius = v; load(); })),
        section('Count as shared when closer than', choices('Tolerance', [[0.1, '10 cm'], [0.5, '50 cm'], [2, '2 m'], [5, '5 m']], tolerance, (v) => { tolerance = v; load(); })),
        result);
    load();

    async function load() {
        result.replaceChildren(loading('Comparing boundaries'));
        ctx.layer.clearLayers();
        let answer;
        try {
            answer = await fetchNeighbours(ctx.id, radius, tolerance);
        } catch (error) {
            if (ctx.isOpen()) {
                result.replaceChildren(failure('The neighbours could not be compared.', error, load));
            }
            return;
        }
        if (ctx.isOpen()) {
            showList(answer);
        }
    }

    function showList(answer) {
        const found = answer.neighbours;
        ctx.layer.clearLayers();
        found.forEach((n) => {
            ctx.show(n.boundary, { colour: COLOUR[n.relation], weight: 2, fill: 0.12, tip: n.label, onClick: () => showOne(n, answer) });
            ctx.show(n.shared, { colour: '#f2b84b', weight: 5 });
            ctx.show(n.overlap, { colour: '#a63d2f', weight: 2, fill: 0.5 });
        });
        if (found.length) {
            ctx.fit(ctx.layer.getBounds().extend(window.L.latLngBounds([[ctx.detail.measurements.bounds.south, ctx.detail.measurements.bounds.west], [ctx.detail.measurements.bounds.north, ctx.detail.measurements.bounds.east]])));
        }
        result.replaceChildren();
        if (!found.length) {
            result.append(section('Result', el('p', '', answer.compared ? `None of the ${answer.compared} lands compared lies within this distance.`
                : 'No other land stored on this site lies here. Upload the neighbouring parcels, or ask their owners to share them in a project.')));
        }
        for (const relation of ['OVERLAPS', 'ADJACENT', 'NEAR']) {
            const group = found.filter((n) => n.relation === relation);
            if (group.length) {
                const list = el('div', 'items');
                list.append(...group.map((n) => item({
                    title: n.label, mark: COLOUR[relation], onClick: () => showOne(n, answer),
                    detail: relation === 'OVERLAPS' ? `${n.duplicate ? 'The same area twice, ' : ''}${percent(n.overlapShare)} of this land` : relation === 'ADJACENT' ? `${percent(n.sharedShare)} of this boundary` : away(n.distance, n.direction),
                    value: relation === 'OVERLAPS' ? formatAcres(n.overlapArea) : relation === 'ADJACENT' ? formatMetres(n.sharedLength) : formatAcres(n.land.area),
                })));
                result.append(section([NAME[relation], 'calculated'], list));
            }
        }
        const sum = found.reduce((t, n) => t + n.sharedLength, 0);
        if (sum > 0) {
            result.append(section('Shared boundary in all', rows([['Length', formatMetres(sum)], ['Perimeter of this land', formatMetres(ctx.detail.measurements.outerPerimeter)]])));
        }
        result.append(notes(answer.notes));
    }

    function showOne(n, answer) {
        ctx.layer.clearLayers();
        ctx.show(n.boundary, { colour: COLOUR[n.relation], weight: 3, fill: 0.15, tip: n.label });
        ctx.show(n.gap, { colour: '#3f6fa8', weight: 1.5, fill: 0.45, tip: 'Gap between the two boundaries' });
        ctx.show(n.overlap, { colour: '#a63d2f', weight: 2, fill: 0.5, tip: 'In both lands' });
        ctx.show(n.shared, { colour: '#f2b84b', weight: 6, tip: 'Shared boundary' });
        ctx.fit(ctx.layer.getBounds());
        const back = ctx.button('All neighbours', 'btn-quiet btn-sm', 'bi-chevron-left', () => showList(answer));
        const here = ctx.detail.measurements;
        const link = el('a', '', 'Open this land');
        link.href = `#land=${n.land.id}&tool=neighbours`;
        result.replaceChildren(back, section([n.label, 'calculated'], rows([
            ['Relation', NAME[n.relation]],
            ['Distance', n.distance < 0.01 ? 'None' : away(n.distance, n.direction)],
            ['Shared boundary', n.sharedLength ? `${formatMetres(n.sharedLength)}, ${percent(n.sharedShare)} of this land's` : 'None'],
            ['Overlap', n.overlapArea ? `${formatAcres(n.overlapArea)}, ${percent(n.overlapShare)} of this land` : 'None'],
            ['Gap between them', n.gapArea ? formatAcres(n.gapArea) : 'None'],
            ['Area of this land', formatAcres(here.netArea.squareMetres)], [`Area of ${n.label}`, formatAcres(n.land.area)],
            ['File', n.land.fileName]])), n.duplicate ? notice('These two boundaries cover almost the same area. One of them may have been uploaded twice.', 'is-warning') : '', link,
        notes(answer.notes));
        back.focus();
    }
}
