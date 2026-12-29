/** Everything that happened to the land, newest first, with its boundary at any point in time. */
import { fetchLandHistory, fetchLandVersion, restoreLandVersion } from '../core/api.js';
import { choices, failure, field, loading, openForm } from '../core/forms.js';
import { formatAcres, formatDate, formatMetres } from '../core/format.js';
import { fetchTimeline } from '../core/platform.js';
import { describeError, el, icon } from '../core/ui.js';
import { signed } from '../land/parts.js';
import { notes, section, title } from './parts.js';

const ICONS = { UPLOAD: 'bi-upload', VERSION: 'bi-bounding-box-circles', PROPOSAL: 'bi-pencil-square', DOCUMENT: 'bi-file-earmark', OVERLAY: 'bi-layers', INSPECTION: 'bi-clipboard-check', COMMENT: 'bi-chat' };
const GROUPS = { all: null, boundary: ['UPLOAD', 'VERSION', 'PROPOSAL'], field: ['INSPECTION'], papers: ['DOCUMENT', 'OVERLAY'], comments: ['COMMENT'] };

export function open(box, ctx) {
    const result = el('div');
    box.append(title('Timeline', 'Uploads, boundary versions, plans, inspections and comments in one place.'), result);
    load();

    async function load() {
        result.replaceChildren(loading('Loading the history'));
        try {
            const [events, history] = await Promise.all([fetchTimeline(ctx.id), fetchLandHistory(ctx.id)]);
            if (ctx.isOpen()) {
                show(events, history);
            }
        } catch (error) {
            if (ctx.isOpen()) {
                result.replaceChildren(failure('The history could not be loaded.', error, load));
            }
        }
    }

    function show(events, history) {
        result.replaceChildren();
        const versions = [...history.versions].sort((a, b) => a.version - b.version);
        if (versions.length > 1) {
            result.append(stepper(versions, history.currentVersion));
        }
        const list = el('ol', 'event-list');
        const draw = (group) => {
            const shown = events.filter((e) => !GROUPS[group] || GROUPS[group].includes(e.type));
            list.replaceChildren(...shown.map((e) => {
                const li = el('li');
                const words = el('div');
                words.append(el('strong', '', e.title));
                if (e.detail) {
                    words.append(el('p', '', e.detail.length > 200 ? `${e.detail.slice(0, 200)}…` : e.detail));
                }
                words.append(el('small', '', `${formatDate(e.at)}${e.userName ? `, ${e.userName}` : ''}${e.area ? `, ${formatAcres(e.area)}` : ''}`));
                li.append(icon(ICONS[e.type] ?? 'bi-circle'), words);
                return li;
            }));
            if (!shown.length) {
                list.append(el('li', 'muted', 'Nothing of this kind yet.'));
            }
        };
        const filter = choices('Kind of event', [['all', 'All'], ['boundary', 'Boundary'], ['field', 'Field'], ['papers', 'Papers'], ['comments', 'Comments']], 'all', draw);
        draw('all');
        result.append(section('Events', filter, list), notes(['Versions are never overwritten or removed. Restoring one saves it again as the newest version.']));
    }

    /** A slider through all boundary versions: the chosen one is drawn over the current one. */
    function stepper(versions, current) {
        const slider = field({ name: 'version', label: 'Boundary at', type: 'range', min: 0, max: versions.length - 1, step: 1 });
        slider.input.value = versions.length - 1;
        const text = el('div', 'version-now');
        text.setAttribute('role', 'status');
        const actions = el('div', 'button-row');
        let asked = 0;
        const pick = async () => {
            const mine = ++asked;
            const v = versions[Number(slider.input.value)];
            const now = versions.find((x) => x.version === current);
            slider.input.setAttribute('aria-valuetext', `Version ${v.version}, ${formatDate(v.modifiedAt)}`);
            const change = v.netArea.squareMetres - now.netArea.squareMetres;
            text.replaceChildren(el('strong', '', v.version === 1 ? 'Original boundary from the file' : `Version ${v.version}${v.version === current ? ', current' : ''}`),
                el('span', '', `${formatDate(v.modifiedAt)}${v.modifiedBy ? `, ${v.modifiedBy}` : ''}`),
                el('span', '', `${formatAcres(v.netArea.squareMetres)}${Math.abs(change) > 0.005 ? `, ${signed(change, 2)} m² against now` : ', the same area as now'}`),
                v.changeDescription ? el('span', '', v.changeDescription) : '');
            actions.replaceChildren();
            if (v.version !== current && ctx.rights.canEdit && !ctx.rights.needsApproval) {
                actions.append(ctx.button('Restore this version', 'btn-secondary btn-sm', null, () => restore(v, current)));
            }
            const more = el('a', 'btn btn-quiet btn-sm', 'Details of all versions');
            more.href = `land.html#land=${ctx.id}&section=history`;
            actions.append(more);
            try {
                const full = await fetchLandVersion(ctx.id, v.version);
                if (ctx.isOpen() && mine === asked) {
                    ctx.layer.clearLayers();
                    if (v.version !== current) {
                        ctx.show(full.geometry, { colour: '#b8741a', weight: 3, fill: 0.15, dash: '8 6', tip: `Version ${v.version}: ${formatAcres(v.netArea.squareMetres)}, ${formatMetres(full.summary.perimeter)} around` });
                        ctx.fit(ctx.layer.getBounds());
                    }
                }
            } catch (error) {
                ctx.toast({ type: 'error', title: 'The version could not be drawn', message: describeError(error), key: 'version', replace: true });
            }
        };
        slider.input.addEventListener('input', pick);
        pick();
        return section('Boundary over time', slider, text, actions);
    }

    async function restore(v, current) {
        const saved = await openForm({
            title: `Restore version ${v.version}?`, submit: 'Restore this version', text: `Its boundary and details become version ${current + 1}. The current version stays in the history.`,
            fields: [{ name: 'note', label: 'Note for the history (optional)', maxlength: 500 }],
            onSubmit: ({ note }) => restoreLandVersion(ctx.id, v.version, { baseVersion: current, changeDescription: note || null }),
        });
        if (saved) {
            ctx.toast({ type: 'success', title: `Version ${v.version} restored`, message: `Saved as version ${saved.edit.version}.` });
            ctx.reload('timeline');
        }
    }
}
