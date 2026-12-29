/** What was seen on the ground: inspections with their observations and photographs, and a comparison of two of them. */
import { confirmAction, failure, loading } from '../core/forms.js';
import { formatDate, formatLatLng, plural } from '../core/format.js';
import { deleteInspection, documentUrl, fetchDocuments, fetchInspections, pageUrl } from '../core/platform.js';
import { el, iconButton } from '../core/ui.js';
import { notes, section, title } from './parts.js';

export const CONDITIONS = { GOOD: 'Good', FAIR: 'Fair', POOR: 'Poor' };

export function open(box, ctx) {
    const result = el('div');
    box.append(title('Field inspections', 'Notes, photographs and positions recorded on the land.'), result);
    load();

    async function load() {
        result.replaceChildren(loading('Loading the inspections'));
        ctx.layer.clearLayers();
        try {
            const [inspections, documents] = await Promise.all([fetchInspections(ctx.id), fetchDocuments(ctx.id)]);
            if (ctx.isOpen()) {
                show(inspections, documents);
            }
        } catch (error) {
            if (ctx.isOpen()) {
                result.replaceChildren(failure('The inspections could not be loaded.', error, load));
            }
        }
    }

    function show(inspections, documents) {
        result.replaceChildren();
        if (ctx.rights.canEdit) {
            const link = el('a', 'btn btn-primary', 'Record an inspection');
            link.href = `field.html#land=${ctx.id}`;
            result.append(link);
        }
        if (inspections.length > 1) {
            result.append(comparison(inspections, documents));
        }
        if (!inspections.length) {
            result.append(section('No inspections yet', el('p', '', 'Record one at the desk or on a phone in the field. Without a connection it is kept on the phone and sent later.')));
        }
        inspections.forEach((i) => {
            const card = el('article', 'inspection');
            const head = el('header');
            const words = el('div');
            words.append(el('h3', '', i.title), el('small', '', `${formatDate(i.inspectedAt)}, ${i.createdByName}${i.recordedOffline ? ', recorded offline' : ''}`));
            head.append(words);
            if (i.landCondition) {
                head.append(condition(i.landCondition));
            }
            if (ctx.rights.canEdit) {
                head.append(iconButton('bi-trash', `Delete the inspection ${i.title}`, () => confirmAction({ title: 'Delete this inspection?', text: `“${i.title}” of ${formatDate(i.inspectedAt)} with its observations and photographs is removed for everyone.`, action: 'Delete inspection',
                    onConfirm: async () => { await deleteInspection(ctx.id, i.id); load(); } }), { danger: true }));
            }
            card.append(head, ...body(i, documents, true));
            result.append(card);
        });
        result.append(notes(['Field observations are what a person noted on the ground. They are not survey measurements; phone positions are often off by 3 to 10 m.']));
    }

    function body(i, documents, draw) {
        const parts = [];
        if (i.notes) {
            parts.push(el('p', 'inspection-notes', i.notes));
        }
        if (i.observations?.length) {
            const list = el('ol', 'observations');
            i.observations.forEach((o, n) => {
                const li = el('li');
                li.append(el('span', '', o.text));
                if (o.latitude !== null && o.latitude !== undefined) {
                    const at = el('button', 'link-btn', `${formatLatLng(o.latitude, o.longitude, 5)}${o.accuracy ? `, within ${Math.round(o.accuracy)} m` : ''}`);
                    at.type = 'button';
                    at.addEventListener('click', () => { ctx.lowerSheet(); ctx.map.setView([o.latitude, o.longitude], 19); });
                    li.append(at);
                    if (draw) {
                        ctx.show({ type: 'Point', coordinates: [o.longitude, o.latitude] }, { colour: '#b8741a', casing: false, tip: `${i.title}, ${n + 1}: ${o.text}` });
                    }
                }
                list.append(li);
            });
            parts.push(list);
        }
        const photos = documents.filter((d) => d.inspectionId === i.id);
        if (photos.length) {
            const grid = el('div', 'photo-grid');
            grid.append(...photos.map((d) => {
                const a = el('a');
                a.href = documentUrl(d.id);
                a.setAttribute('download', d.originalName);
                const img = el('img');
                img.src = pageUrl(d.id, 1, true);
                img.alt = `${d.originalName}, download`;
                img.loading = 'lazy';
                a.append(img);
                return a;
            }));
            parts.push(grid);
        }
        return parts;
    }

    const condition = (value) => el('span', `condition is-${value.toLowerCase()}`, CONDITIONS[value]);

    function comparison(inspections, documents) {
        const pick = (label, chosen) => {
            const select = el('select', 'form-select form-select-sm');
            select.setAttribute('aria-label', label);
            select.append(...inspections.map((i, n) => new Option(`${formatDate(i.inspectedAt, { time: false })}: ${i.title}`, n, false, n === chosen)));
            return select;
        };
        const before = pick('Earlier inspection', 1);
        const after = pick('Later inspection', 0);
        const grid = el('div', 'compare-two');
        const draw = () => {
            grid.replaceChildren(before, after, ...[before, after].map((s) => {
                const i = inspections[Number(s.value)];
                const side = el('div');
                side.append(el('p', '', i.landCondition ? `Condition: ${CONDITIONS[i.landCondition]}` : 'Condition not noted'), el('p', '', plural(i.observations?.length ?? 0, 'observation')), ...body(i, documents, false));
                return side;
            }));
        };
        before.addEventListener('change', draw);
        after.addEventListener('change', draw);
        draw();
        const fold = el('details', 'fold');
        fold.append(el('summary', '', 'Compare two inspections'), grid);
        return fold;
    }
}
