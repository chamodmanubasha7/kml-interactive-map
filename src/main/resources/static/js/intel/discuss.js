/** Who may see the land, comments, proposed boundary changes and private links. */
import { busy, confirmAction, failure, field, loading, notice, openForm } from '../core/forms.js';
import { formatAcres, formatDate, plural } from '../core/format.js';
import { addComment, createLink, decideProposal, deleteComment, fetchComments, fetchLandProposals, fetchLinks, withdrawLink } from '../core/platform.js';
import { copyText, el, iconButton } from '../core/ui.js';
import { draw } from '../map/draw.js';
import { notes, rows, section, title } from './parts.js';

const ACCESS = { OWNER: 'Owner of the record', MANAGE: 'Project administrator', EDIT: 'May edit', VIEW: 'May look' };
const STATE = { PENDING: 'Waiting for a decision', APPROVED: 'Approved', REJECTED: 'Declined', OUTDATED: 'Outdated: the boundary changed first' };

export function open(box, ctx) {
    const result = el('div');
    box.append(title('Working together', null), result);
    load();

    async function load() {
        result.replaceChildren(loading('Loading comments and proposals'));
        ctx.layer.clearLayers();
        try {
            const [comments, proposals, links] = await Promise.all([fetchComments(ctx.id), fetchLandProposals(ctx.id), ctx.rights.canManage ? fetchLinks(ctx.id) : []]);
            if (ctx.isOpen()) {
                result.replaceChildren(rights(), ...proposalPart(proposals), commentPart(comments), ...(ctx.rights.canManage ? [linkPart(links)] : []),
                    notes(['“Owner of the record” is the account that uploaded the file. It says nothing about who legally owns the land.']));
            }
        } catch (error) {
            if (ctx.isOpen()) {
                result.replaceChildren(failure('This could not be loaded.', error, load));
            }
        }
    }

    function rights() {
        const r = ctx.rights;
        const link = el('a', '', r.projects.length ? r.projects.join(', ') : r.owner ? 'Not in a project. Share it in one' : 'None');
        link.href = 'projects.html';
        return section('Your access', rows([['Role', ACCESS[r.access] ?? r.access], ['Owner of the record', r.ownerName], ['Boundary changes', !r.canEdit ? 'Not allowed' : r.needsApproval ? 'Need approval' : 'Saved directly'], ['Projects', link]]));
    }

    function proposalPart(proposals) {
        if (!proposals.length) {
            return [];
        }
        return [section(`Proposed boundary changes (${proposals.length})`, ...proposals.map((p) => {
            const card = el('article', 'proposal');
            const look = ctx.button('Show on the map', 'btn-secondary btn-sm', null, () => {
                ctx.layer.clearLayers();
                ctx.show(p.geometry, { colour: '#b8741a', weight: 3, dash: '8 6', tip: `Proposed: ${formatAcres(p.netArea)}` });
                ctx.lowerSheet();
                ctx.fit(ctx.layer.getBounds());
            });
            const actions = el('div', 'button-row');
            actions.append(look);
            if (p.canDecide && p.status === 'PENDING') {
                const decide = (approve) => openForm({ title: approve ? 'Approve this boundary?' : 'Decline this change?', submit: approve ? 'Approve and save' : 'Decline', danger: !approve,
                    text: approve ? `It becomes the newest version, with ${formatAcres(p.netArea)} instead of ${formatAcres(p.currentArea)}. Earlier versions are kept.` : 'The person who proposed it is told.',
                    fields: [{ name: 'note', label: 'Note (optional)', maxlength: 500 }],
                    onSubmit: ({ note }) => decideProposal(p.id, approve, note || null) }).then((done) => done && ctx.reload('discuss'));
                actions.append(ctx.button('Approve', 'btn-primary btn-sm', null, () => decide(true)), ctx.button('Decline', 'btn-secondary btn-sm', null, () => decide(false)));
            }
            card.append(el('strong', '', `${p.proposedByName}: ${formatAcres(p.currentArea)} to ${formatAcres(p.netArea)}`), el('small', '', `${formatDate(p.createdAt)}. ${STATE[p.status] ?? p.status}${p.decidedByName ? ` by ${p.decidedByName}` : ''}`),
                p.message ? el('p', '', p.message) : '', p.decisionNote ? el('p', '', `Reason: ${p.decisionNote}`) : '', actions);
            return card;
        }))];
    }

    function commentPart(comments) {
        const form = el('form', 'form-stack');
        const text = field({ name: 'body', label: 'New comment', type: 'textarea', rows: 3, maxlength: 2000, required: true });
        let place = null;
        const pin = ctx.button('Mark a place', 'btn-secondary btn-sm', 'bi-geo-alt', async () => {
            ctx.lowerSheet();
            const points = await draw(ctx.map, 'point', { text: 'Click the place the comment is about' });
            ctx.raiseSheet();
            place = points?.[0] ?? null;
            pin.lastChild.textContent = place ? 'Place marked' : 'Mark a place';
        });
        const send = el('button', 'btn btn-primary btn-sm', 'Add comment');
        send.type = 'submit';
        const foot = el('div', 'button-row');
        foot.append(send, pin);
        form.append(text, foot);
        form.addEventListener('submit', (event) => {
            event.preventDefault();
            busy(send, async () => {
                await addComment(ctx.id, { body: text.input.value.trim(), latitude: place?.[1] ?? null, longitude: place?.[0] ?? null });
                load();
            }, { title: 'The comment was not saved' });
        });
        const list = el('ul', 'comments');
        list.append(...comments.map((c) => {
            const li = el('li');
            const head = el('div', 'comment-head');
            head.append(el('strong', '', c.userName), el('small', '', formatDate(c.createdAt)));
            if (c.mine || ctx.rights.canManage) {
                head.append(iconButton('bi-trash', `Delete the comment of ${c.userName}`, () => confirmAction({ title: 'Delete this comment?', text: c.body.slice(0, 200), action: 'Delete comment', onConfirm: async () => { await deleteComment(ctx.id, c.id); load(); } }), { danger: true }));
            }
            li.append(head, el('p', '', c.body));
            if (c.latitude !== null) {
                ctx.show({ type: 'Point', coordinates: [c.longitude, c.latitude] }, { colour: '#3f6fa8', casing: false, tip: `${c.userName}: ${c.body.slice(0, 80)}` });
                const show = el('button', 'link-btn', 'Show the place');
                show.type = 'button';
                show.addEventListener('click', () => { ctx.lowerSheet(); ctx.map.setView([c.latitude, c.longitude], 18); });
                li.append(show);
            }
            return li;
        }));
        return section(comments.length ? `Comments (${comments.length})` : 'Comments', form, list);
    }

    function linkPart(links) {
        const make = ctx.button('Create a private link', 'btn-secondary btn-sm', 'bi-link-45deg', async () => {
            const link = await openForm({ title: 'Create a private link', submit: 'Create link', text: 'Whoever opens the link with their own account may look at this land, but not change it. You can end the link at any time.',
                fields: [{ name: 'label', label: 'Who is it for?', required: true, maxlength: 100 }, { name: 'days', label: 'Works for', type: 'select', value: 14, options: [[1, '1 day'], [7, '7 days'], [14, '14 days'], [30, '30 days'], [90, '90 days']] }],
                onSubmit: ({ label, days }) => createLink(ctx.id, label, Number(days)) });
            if (link && ctx.isOpen()) {
                const address = field({ name: 'url', label: 'Copy the link now. It is not shown again.', value: link.url, readonly: '' });
                const copy = ctx.button('Copy link', 'btn-primary btn-sm mt-2', null, () => copyText(link.url, copy));
                fresh.replaceChildren(notice(address));
                fresh.firstChild.append(copy);
                list.prepend(row(link));
            }
        });
        const fresh = el('div');
        const list = el('ul', 'link-list');
        const row = (l) => {
            const li = el('li');
            const words = el('div');
            words.append(el('strong', '', l.label), el('small', '', `${l.active ? `Works until ${formatDate(l.expiresAt, { time: false })}` : 'Ended'}, opened by ${plural(l.people ?? 0, 'person', 'people')}`));
            li.append(words);
            if (l.active) {
                li.append(ctx.button('End', 'btn-secondary btn-sm', null, () => confirmAction({ title: 'End this link?', text: 'People who opened it can no longer see the land through it.', action: 'End link', onConfirm: async () => { await withdrawLink(ctx.id, l.id); load(); } })));
            }
            return li;
        };
        list.append(...links.map(row));
        return section('Private links', make, fresh, list);
    }
}
