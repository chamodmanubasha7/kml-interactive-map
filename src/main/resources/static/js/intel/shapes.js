/** Works out new shapes from this land on the server: split, combine, widen, simplify, repair. Nothing is saved until asked. */
import { ApiError, saveLandGeometry } from '../core/api.js';
import { busy, field, loading, notice, openForm } from '../core/forms.js';
import { formatAcres, formatMetres, integer, landName, plural } from '../core/format.js';
import { proposeBoundary, runOperation, saveAsFile } from '../core/platform.js';
import { describeError, el, icon } from '../core/ui.js';
import { signed } from '../land/parts.js';
import { draw, lineString } from '../map/draw.js';
import { item, notes, rows, section, title } from './parts.js';

const PART_COLOURS = ['#2f7d4f', '#3f6fa8', '#b8741a'];
const OPERATIONS = [
    ['SPLIT', 'Split', 'bi-scissors', 'Cut the land in two or more along a line you draw.'],
    ['UNION', 'Merge', 'bi-union', 'Join this land with others into one shape.'],
    ['INTERSECTION', 'Shared area', 'bi-intersect', 'Keep only what lies in all the chosen lands.'],
    ['DIFFERENCE', 'Subtract', 'bi-subtract', 'Take the other lands away from this one.'],
    ['SYMMETRIC_DIFFERENCE', 'Not shared', 'bi-exclude', 'Keep what belongs to only one of the lands.'],
    ['BUFFER', 'Widen or shrink', 'bi-arrows-angle-expand', 'Move the whole boundary outwards, or inwards with a minus sign.'],
    ['SIMPLIFY', 'Simplify', 'bi-bezier2', 'Leave out points that hardly change the shape.'],
    ['SNAP', 'Snap', 'bi-magnet', 'Pull points onto the boundary of other lands close by.'],
    ['REPAIR', 'Repair', 'bi-wrench-adjustable', 'Correct a boundary that crosses itself.'],
];
const WITH_OTHERS = new Set(['UNION', 'INTERSECTION', 'DIFFERENCE', 'SYMMETRIC_DIFFERENCE', 'SNAP']);
const DISTANCE = { BUFFER: ['Distance in metres', 5, 0.1], SIMPLIFY: ['Largest change in metres', 0.5, 0.05], SNAP: ['Closer than, in metres', 1, 0.05] };

export function open(box, ctx) {
    const result = el('div');
    box.append(title('Shape tools', 'The server works out the new shape. You see it on the map before anything is saved.'), result);
    menu();

    function menu() {
        ctx.layer.clearLayers();
        const grid = el('div', 'op-grid');
        grid.append(...OPERATIONS.map(([id, name, iconName, text]) => {
            const b = el('button', 'op');
            b.type = 'button';
            b.append(icon(iconName), el('strong', '', name), el('span', '', text));
            b.addEventListener('click', () => prepare(id, name, text));
            return b;
        }));
        result.replaceChildren(grid);
        if (ctx.rights.canEdit) {
            const link = el('a', '', 'Move single points, draw holes or undo steps in the boundary editor');
            link.href = `land-edit.html#land=${ctx.id}&mode=boundary`;
            result.append(section('Editing by hand', link));
        }
        result.append(notes(['The uploaded file is never changed. A result becomes a new version of this land or a new file.']));
    }

    /** Lands whose extent lies within about 200 m of this one: only these can be combined. */
    function close() {
        const b = ctx.detail.measurements.bounds;
        const pad = 0.002;
        return ctx.lands.filter((l) => l.id !== ctx.id && l.west <= b.east + pad && l.east >= b.west - pad && l.south <= b.north + pad && l.north >= b.south - pad);
    }

    function prepare(id, name, text) {
        const back = ctx.button('All shape tools', 'btn-quiet btn-sm', 'bi-chevron-left', menu);
        const answer = el('div');
        const form = el('form', 'form-stack');
        const checks = [];
        let distance = null;
        if (WITH_OTHERS.has(id)) {
            const near = close();
            const group = el('fieldset');
            group.append(el('legend', 'form-label', 'Together with'));
            if (!near.length) {
                group.append(el('p', 'muted', 'No other land lies here.'));
            }
            for (const l of near) {
                const f = field({ name: `land-${l.id}`, label: `${landName(l)}, ${formatAcres(l.area)}`, type: 'switch', value: near.length === 1 });
                f.input.value = l.id;
                checks.push(f.input);
                group.append(f);
            }
            form.append(group);
        }
        if (DISTANCE[id]) {
            const [label, value, least] = DISTANCE[id];
            const f = field({ name: 'distance', label, type: 'number', value, step: 'any', required: true, ...(id === 'BUFFER' ? {} : { min: least }) });
            distance = f.input;
            form.append(f);
        }
        const go = el('button', 'btn btn-primary', id === 'SPLIT' ? 'Draw the line' : 'Show the result');
        go.type = 'submit';
        form.append(go);
        form.addEventListener('submit', async (event) => {
            event.preventDefault();
            let line = null;
            if (id === 'SPLIT') {
                ctx.lowerSheet();
                const points = await draw(ctx.map, 'line', { text: 'Start outside, cross the land, end outside' });
                ctx.raiseSheet();
                if (!points || !ctx.isOpen()) {
                    return;
                }
                line = lineString(points);
            }
            busy(go, () => run({ operation: id, landId: ctx.id, withLandIds: checks.filter((c) => c.checked).map((c) => Number(c.value)), distance: distance ? Number(distance.value) : null, line }, name, answer), { title: `${name} did not work` });
        });
        result.replaceChildren(back, section(name, el('p', '', text), form), answer);
        (form.querySelector('input') ?? go).focus();
    }

    async function run(request, name, answer) {
        answer.replaceChildren(loading('Working out the shape'));
        ctx.layer.clearLayers();
        let r;
        try {
            r = await runOperation(request);
        } catch (error) {
            answer.replaceChildren(notice(describeError(error), 'is-error'));
            return;
        }
        if (!ctx.isOpen()) {
            return;
        }
        ctx.layer.clearLayers();
        r.parts.forEach((p, i) => ctx.show(p.geometry, { colour: PART_COLOURS[i % 3], weight: 3, fill: 0.35, tip: `Part ${i + 1}: ${formatAcres(p.area)}` }));
        ctx.fit(ctx.layer.getBounds());
        const parts = el('div', 'items');
        parts.append(...r.parts.map((p, i) => item({ title: r.parts.length > 1 ? `Part ${i + 1}` : 'New shape', mark: PART_COLOURS[i % 3], value: formatAcres(p.area),
            detail: `${formatMetres(p.perimeter)} around, ${plural(p.points, 'point')}${p.sections > 1 ? `, ${p.sections} separate areas` : ''}${p.holes ? `, ${plural(p.holes, 'hole')}` : ''}` })));
        const actions = el('div', 'button-row');
        const base = ctx.detail.edit?.details?.name ?? ctx.detail.kml.name ?? ctx.detail.reference;
        const asFile = ctx.button(r.parts.length > 1 ? 'Save the parts as new lands' : 'Save as a new land', r.parts.length > 1 ? 'btn-primary' : 'btn-secondary', null, () => keepAsFile(r, base, name));
        actions.append(asFile);
        if (ctx.rights.canEdit && r.parts.length === 1) {
            actions.prepend(ctx.button(ctx.rights.needsApproval ? 'Propose as the new boundary' : 'Use as the new boundary', 'btn-primary', null, () => keepAsBoundary(r, name)));
        }
        answer.replaceChildren(section(['Result', 'calculated'], parts, rows([
            ['Area before', formatAcres(r.areaBefore)], ['Area after', formatAcres(r.areaAfter)], ['Difference', `${signed(r.areaAfter - r.areaBefore, 2)} m²`],
            ['Points kept exactly', integer(r.keptPoints)], ['New points', integer(r.newPoints)]]), actions), notes(r.notes));
    }

    async function keepAsFile(r, base, name) {
        const saved = await openForm({
            title: 'Save as a new file', submit: 'Save file', text: 'The result becomes its own KML file with its own land records. This land stays as it is.',
            fields: [{ name: 'name', label: 'Name', value: `${base}, ${name.toLowerCase()}`, required: true, maxlength: 150 }],
            onSubmit: (v) => saveAsFile({ name: v.name, origin: `${name} of ${base} (${ctx.detail.reference})`,
                areas: r.parts.map((p, i) => ({ name: r.parts.length > 1 ? `${v.name}, part ${i + 1}` : v.name, description: `Made with the shape tools from ${ctx.detail.reference}. Not a survey.`, geometry: p.geometry })) }),
        });
        if (saved) {
            ctx.toast({ type: 'success', title: 'Saved as a new file', message: `${plural(r.parts.length, 'new land')} added. The original is unchanged.`, action: { label: 'Open it on the map', onClick: () => { window.location.href = `map.html?file=${encodeURIComponent(saved.id)}`; } } });
            await ctx.reload('shapes');
        }
    }

    async function keepAsBoundary(r, name) {
        const propose = ctx.rights.needsApproval;
        const saved = await openForm({
            title: propose ? 'Propose this boundary?' : 'Use this boundary?', submit: propose ? 'Send proposal' : 'Save new version',
            text: `The area changes from ${formatAcres(r.areaBefore)} to ${formatAcres(r.areaAfter)}. The uploaded file and all earlier versions are kept.`,
            fields: [{ name: 'note', label: 'What changed', value: `${name} with the shape tools`, maxlength: 500, required: true }],
            onSubmit: async ({ note }) => {
                const baseVersion = ctx.detail.edit.version;
                try {
                    return propose ? await proposeBoundary(ctx.id, { baseVersion, geometry: r.parts[0].geometry, message: note })
                        : await saveLandGeometry(ctx.id, { baseVersion, geometry: r.parts[0].geometry, changeDescription: note });
                } catch (error) {
                    if (error instanceof ApiError && error.details?.problems) {
                        throw new Error(error.details.problems.map((p) => p.message).join(' '));
                    }
                    throw error;
                }
            },
        });
        if (saved) {
            ctx.toast({ type: 'success', title: propose ? 'Proposal sent' : 'Boundary saved', message: propose ? 'A project administrator or the owner decides about it.' : 'It is the newest version. Earlier ones can be restored.' });
            await ctx.reload(propose ? 'discuss' : 'timeline');
        }
    }
}
