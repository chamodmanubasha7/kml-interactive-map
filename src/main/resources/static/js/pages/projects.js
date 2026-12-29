/**
 * Projects: lands shared with other people, their roles, and boundary changes that wait for a decision.
 * Address: projects.html, projects.html#project=3 or projects.html#invitation=TOKEN (from the invitation email).
 * What a role may do is decided by the server; the page only leaves out what would be refused.
 */
import { fetchLandGeometry } from '../core/api.js';
import { busy, confirmAction, failure, field, loading, notice, openForm } from '../core/forms.js';
import { formatAcres, formatDate, plural } from '../core/format.js';
import { parcelPreview } from '../core/parcel-preview.js';
import { acceptInvitation, addLands, assignLand, createProject, decideProposal, deleteProject, fetchAllLands, fetchNotifications, fetchProject, fetchProjects, fetchProposals, invite, readNotifications, removeLand, removeMember, setRole, updateProject, withdrawInvitation } from '../core/platform.js';
import { currentUser } from '../core/session.js';
import { button, describeError, displayFileName, el, iconButton, installGlobalErrorReporting, showToast } from '../core/ui.js';
import { signed } from '../land/parts.js';

installGlobalErrorReporting();

const byId = (id) => document.getElementById(id);
const view = byId('view');
const ROLES = [['VIEWER', 'Viewer: sees the lands and comments'], ['EDITOR', 'Editor: also changes boundaries and adds inspections'], ['ADMIN', 'Administrator: also manages people and approvals']];
const ROLE = { VIEWER: 'Viewer', EDITOR: 'Editor', ADMIN: 'Administrator' };
let run = 0;

window.addEventListener('hashchange', route);
route();

async function route() {
    const params = new URLSearchParams(window.location.hash.slice(1));
    const mine = ++run;
    view.replaceChildren(loading('Loading the projects'));
    if (params.get('invitation')) {
        try {
            const { project } = await acceptInvitation(params.get('invitation'));
            history.replaceState(null, '', `#project=${project.id}`); // the secret does not stay in the address
            showToast({ type: 'success', title: `You joined ${project.name}`, message: `Your role: ${ROLE[project.role]}.` });
            await openProject(project.id, mine);
        } catch (error) {
            history.replaceState(null, '', window.location.pathname);
            await openList(mine);
            view.prepend(failure('The invitation could not be used.', error));
        }
        return;
    }
    const id = Number(params.get('project'));
    await (id ? openProject(id, mine) : openList(mine));
}

function head(title, lead, ...actions) {
    const header = el('header', 'page-head is-large');
    const words = el('div');
    const h = el('h1', 'page-title', title);
    words.append(h, el('p', 'page-lead', lead));
    const box = el('div', 'page-actions');
    box.append(...actions);
    header.append(words, box);
    return header;
}

function panel(title, action, ...content) {
    const box = el('section', 'panel');
    const top = el('div', 'panel-head');
    top.append(el('h2', 'panel-title', title));
    if (action) {
        top.append(action);
    }
    const body = el('div', 'panel-body');
    body.append(...content.flat());
    box.append(top, body);
    return box;
}

const link = (href, text, className = '') => {
    const a = el('a', className, text);
    a.href = href;
    return a;
};

// ---- All projects ------------------------------------------------------------------------------------------

async function openList(mine) {
    try {
        const [projects, proposals, messages] = await Promise.all([fetchProjects(), fetchProposals(), fetchNotifications()]);
        if (mine !== run) {
            return;
        }
        document.title = 'Projects: KML MAP';
        const list = el('ul', 'project-list');
        list.append(...projects.map((p) => {
            const li = el('li', 'panel');
            const a = link(`#project=${p.id}`, p.name);
            const facts = el('p', '', `${plural(p.lands, 'land')}${p.lands ? `, ${formatAcres(p.netArea)}` : ''}, ${p.members === 1 ? 'one person' : `${p.members} people`}`);
            li.append(a, facts, el('small', '', `${ROLE[p.role]}${p.owned ? ', your project' : ''}`));
            if (p.pending) {
                li.append(el('em', '', `${plural(p.pending, 'change')} to decide`));
            }
            return li;
        }));
        const decide = proposals.filter((p) => p.canDecide);
        const own = proposals.filter((p) => !p.canDecide);
        view.replaceChildren(head('Projects', 'Work on lands together: decide who may look, who may edit and what needs approval.', button('New project', 'btn btn-primary', 'bi-plus-lg', () => editProject(null))));
        if (decide.length) {
            view.append(panel('Waiting for your decision', null, ...decide.map(proposal)));
        }
        view.append(projects.length ? list : emptyList());
        if (own.length) {
            view.append(panel('Sent by you, not decided yet', null, ...own.map(proposal)));
        }
        view.append(notifications(messages));
        if (window.location.hash === '#notifications') {
            byId('notifications').scrollIntoView();
        }
    } catch (error) {
        if (mine === run) {
            view.replaceChildren(failure('The projects could not be loaded.', error, route));
        }
    }
}

function emptyList() {
    const box = el('div', 'panel empty');
    box.append(el('h2', '', 'No projects yet'), el('p', '', 'Create a project, add some of your lands and invite people by email. Your lands stay in your account.'));
    return box;
}

function notifications({ unread, items }) {
    const list = el('ol', 'feed');
    list.append(...items.map((n) => {
        const li = el('li', n.readAt ? '' : 'is-new');
        // Links are made by the server; anything that is not one of our pages is shown as text.
        const ours = /^[a-z-]+\.html(#[\w=&-]*)?$/.test(n.link ?? '');
        li.append(ours ? link(n.link, n.message) : el('span', '', n.message), el('small', '', `${formatDate(n.createdAt)}${n.readAt ? '' : ', new'}`));
        return li;
    }));
    const read = unread ? button('Mark all as read', 'btn btn-secondary btn-sm', null, (event) => busy(event.currentTarget, async () => {
        await readNotifications();
        document.dispatchEvent(new CustomEvent('notifications:read'));
        box.replaceWith(notifications({ unread: 0, items: items.map((n) => ({ ...n, readAt: n.readAt ?? new Date().toISOString() })) }));
    })) : null;
    const box = panel('Notifications', read, items.length ? list : el('p', 'muted', 'Invitations, comments, assignments and decisions appear here.'));
    box.id = 'notifications';
    return box;
}

function proposal(p) {
    const card = el('article', 'proposal-row');
    const picture = el('span', 'proposal-pair');
    const polygons = (g) => [g.type === 'Polygon' ? [g.coordinates] : g.coordinates];
    const figure = (g, text) => {
        const f = el('figure');
        f.append(g ? parcelPreview({ polygons: polygons(g) }, { width: 150, height: 104 }) : el('span', 'parcel-thumb'), el('figcaption', '', text));
        return f;
    };
    const before = figure(null, `Now: ${formatAcres(p.currentArea)}`);
    picture.append(before, figure(p.geometry, `Proposed: ${formatAcres(p.netArea)}`));
    fetchLandGeometry(p.landId).then(({ geometry }) => before.firstChild.replaceWith(parcelPreview({ polygons: polygons(geometry) }, { width: 150, height: 104 })))
        .catch((error) => console.warn('The current boundary could not be drawn.', error));
    const words = el('div');
    words.append(link(`intel.html#land=${p.landId}&tool=discuss`, p.landName ?? 'Unnamed polygon'), el('p', '', `${signed(p.netArea - p.currentArea, 2)} m² against now`),
        ...(p.message ? [el('blockquote', '', p.message)] : []), el('small', '', `${p.proposedByName}, ${formatDate(p.createdAt)}`));
    if (p.canDecide) {
        const row = el('div', 'button-row');
        const ask = (approve) => openForm({ title: approve ? 'Approve this boundary?' : 'Decline this boundary?', submit: approve ? 'Approve' : 'Decline',
            text: approve ? 'It becomes the newest version of the land. Earlier versions and the original file are kept.' : 'The land stays as it is. The person who proposed the change is told.',
            fields: [{ name: 'note', label: 'Note (optional)', type: 'textarea', maxlength: 500, rows: 2 }], onSubmit: ({ note }) => decideProposal(p.id, approve, note || null) })
            .then((done) => { if (done) { showToast({ type: 'success', title: approve ? 'Boundary approved' : 'Boundary declined' }); route(); } });
        row.append(button('Approve', 'btn btn-primary btn-sm', null, () => ask(true)), button('Decline', 'btn btn-secondary btn-sm', null, () => ask(false)));
        words.append(row);
    }
    card.append(picture, words);
    return card;
}

function editProject(project) {
    return openForm({
        title: project ? 'Project settings' : 'New project', submit: project ? 'Save settings' : 'Create project',
        fields: [{ name: 'name', label: 'Name', value: project?.name, required: true, maxlength: 120 }, { name: 'description', label: 'Description (optional)', type: 'textarea', value: project?.description, rows: 3, maxlength: 1000 },
            { name: 'approvalRequired', label: 'Boundary changes by editors need approval', type: 'switch', value: project?.approvalRequired ?? true, hint: 'The owner of the land or an administrator decides.' }],
        onSubmit: (values) => (project ? updateProject(project.id, values) : createProject(values)),
    }).then((saved) => {
        if (saved) {
            if (project) {
                route();
            } else {
                window.location.hash = `project=${saved.project.id}`;
            }
        }
    });
}

// ---- One project ----------------------------------------------------------------------------------------------

async function openProject(id, mine) {
    try {
        const [detail, user] = await Promise.all([fetchProject(id), currentUser()]);
        if (mine === run) {
            showProject(detail, user);
        }
    } catch (error) {
        if (mine === run) {
            view.replaceChildren(failure('This project could not be opened.', error, route), link('projects.html', 'All projects', 'btn btn-secondary mt-3'));
        }
    }
}

function showProject(detail, user) {
    const { project: p, members, invitations, lands, activity } = detail;
    const admin = p.role === 'ADMIN';
    const again = (d) => (d?.project ? showProject(d, user) : route());
    document.title = `${p.name}: KML MAP`;
    const actions = [];
    if (admin) {
        actions.push(button('Settings', 'btn btn-secondary', 'bi-gear', () => editProject(p)));
    }
    if (p.role !== 'VIEWER') {
        actions.push(button('Add lands', 'btn btn-primary', 'bi-plus-lg', () => chooseLands(p, lands).then((d) => d && again(d))));
    }
    const back = link('projects.html', 'All projects', 'back-link');
    back.addEventListener('click', (event) => { event.preventDefault(); window.location.hash = ''; });
    view.replaceChildren(back, head(p.name, p.description || `${plural(lands.length, 'land')}, ${formatAcres(p.netArea)}`, ...actions));
    if (p.pending && admin) {
        const n = notice(`${plural(p.pending, 'boundary change')} ${p.pending === 1 ? 'waits' : 'wait'} for a decision. `);
        n.append(link('projects.html', 'Open the list'));
        n.lastChild.addEventListener('click', (event) => { event.preventDefault(); window.location.hash = ''; });
        view.append(n);
    }
    const grid = el('div', 'project-grid');
    const main = el('div', 'stack');
    const aside = el('div', 'stack');
    main.append(panel(`Lands (${lands.length})`, null, lands.length ? landList(p, lands, members, admin, again) : el('p', 'muted', 'No lands yet. Every member adds their own lands.')),
        panel('Activity', null, activityList(activity)));
    aside.append(panel(`People (${members.length})`, admin ? button('Invite', 'btn btn-secondary btn-sm', 'bi-person-plus', () => invitePerson(p)) : null, people(p, members, invitations, admin, user, again)),
        panel('Rules', null, el('p', '', p.approvalRequired ? 'Boundary changes by editors are saved after the owner of the land or an administrator approves them.' : 'Editors save boundary changes directly. Every version is kept.'),
            el('p', 'muted small mb-0', 'Being in a project gives access to the records on this site. It says nothing about who legally owns a land.')));
    if (p.owned) {
        aside.append(button('Delete project', 'btn btn-outline-danger', null, () => confirmAction({ title: `Delete ${p.name}?`, text: 'The other members lose access to your lands in it. The lands, their files and their history stay in their owners’ accounts.', action: 'Delete project',
            onConfirm: async () => { await deleteProject(p.id); window.location.hash = ''; } })));
    } else {
        aside.append(button('Leave project', 'btn btn-outline-danger', null, () => confirmAction({ title: `Leave ${p.name}?`, text: 'Your own lands leave the project too. You lose access to the lands of the others.', action: 'Leave project',
            onConfirm: async () => { await removeMember(p.id, user.id); window.location.hash = ''; } })));
    }
    grid.append(main, aside);
    view.append(grid);
}

function landList(p, lands, members, admin, again) {
    const list = el('ul', 'member-list');
    list.append(...lands.map((l) => {
        const li = el('li');
        const words = el('div');
        words.append(link(`intel.html#land=${l.id}`, l.name ?? 'Unnamed polygon'), el('small', '', `${formatAcres(l.netArea)}, ${displayFileName(l.fileName)}, record of ${l.mine ? 'you' : l.ownerName}`));
        li.append(words);
        if (admin) {
            const select = el('select', 'form-select form-select-sm');
            select.setAttribute('aria-label', `Responsible for ${l.name ?? 'this land'}`);
            select.append(new Option('Nobody assigned', ''), ...members.map((m) => new Option(m.name, m.userId)));
            select.value = l.assigneeId ?? '';
            select.addEventListener('change', async () => {
                select.disabled = true;
                try {
                    again(await assignLand(p.id, l.id, select.value ? Number(select.value) : null));
                } catch (error) {
                    select.value = l.assigneeId ?? '';
                    select.disabled = false;
                    showToast({ type: 'error', title: 'Not assigned', message: describeError(error) });
                }
            });
            li.append(select);
        } else if (l.assignee) {
            li.append(el('small', '', `Assigned to ${l.assignee}`));
        }
        if (admin || l.mine) {
            li.append(iconButton('bi-x-lg', `Take ${l.name ?? 'this land'} out of the project`, () => confirmAction({ title: 'Take this land out of the project?', text: 'The land record itself is not deleted.', action: 'Take out',
                onConfirm: async () => again(await removeLand(p.id, l.id)) }), { danger: true }));
        }
        return li;
    }));
    return list;
}

function people(p, members, invitations, admin, user, again) {
    const list = el('ul', 'member-list');
    for (const m of members) {
        const li = el('li');
        const words = el('div');
        words.append(el('strong', '', `${m.name}${m.userId === user.id ? ' (you)' : ''}`), el('small', '', m.email));
        li.append(words);
        if (admin && !m.owner && m.userId !== user.id) {
            const select = el('select', 'form-select form-select-sm');
            select.setAttribute('aria-label', `Role of ${m.name}`);
            select.append(...ROLES.map(([v]) => new Option(ROLE[v], v)));
            select.value = m.role;
            select.addEventListener('change', async () => {
                select.disabled = true;
                try {
                    again(await setRole(p.id, m.userId, select.value));
                } catch (error) {
                    select.value = m.role;
                    select.disabled = false;
                    showToast({ type: 'error', title: 'The role was not changed', message: describeError(error) });
                }
            });
            li.append(select, iconButton('bi-x-lg', `Remove ${m.name}`, () => confirmAction({ title: `Remove ${m.name}?`, text: 'Lands of this person leave the project with them.', action: 'Remove person',
                onConfirm: async () => { await removeMember(p.id, m.userId); route(); } }), { danger: true }));
        } else {
            li.append(el('small', '', m.owner ? 'Made the project' : ROLE[m.role]));
        }
        list.append(li);
    }
    for (const i of invitations) {
        const li = el('li', 'is-open');
        const words = el('div');
        const late = new Date(i.expiresAt) < new Date();
        words.append(el('strong', '', i.email), el('small', '', `Invited as ${ROLE[i.role].toLowerCase()}, ${late ? 'expired' : 'valid until'} ${formatDate(i.expiresAt, { time: false })}`));
        li.append(words, iconButton('bi-x-lg', `Withdraw the invitation of ${i.email}`, () => confirmAction({ title: 'Withdraw this invitation?', text: `The link sent to ${i.email} stops working.`, action: 'Withdraw',
            onConfirm: async () => { await withdrawInvitation(p.id, i.id); route(); } }), { danger: true }));
        list.append(li);
    }
    return list;
}

async function invitePerson(p) {
    const answer = await openForm({ title: 'Invite a person', submit: 'Send invitation', text: 'They get an email with a link that is valid for 7 days. It works only for the account with this address.',
        fields: [{ name: 'email', label: 'Email address', type: 'email', required: true, maxlength: 254 }, { name: 'role', label: 'Role', type: 'select', options: ROLES }],
        onSubmit: ({ email, role }) => invite(p.id, email, role) });
    if (answer) {
        showToast({ type: answer.emailSent ? 'success' : 'warning', title: answer.emailSent ? 'Invitation sent' : 'The email was not sent', message: answer.message });
        route();
    }
}

async function chooseLands(p, already) {
    let own;
    try {
        own = (await fetchAllLands({ owner: 'own' })).filter((l) => !already.some((x) => x.id === l.id));
    } catch (error) {
        showToast({ type: 'error', title: 'Your lands could not be loaded', message: describeError(error) });
        return null;
    }
    if (!own.length) {
        showToast({ type: 'info', title: 'All your lands are in this project' });
        return null;
    }
    const list = el('div', 'choose-lands');
    list.append(...own.map((l) => field({ name: `land-${l.id}`, label: `${l.name ?? 'Unnamed polygon'}, ${formatAcres(l.area)}`, type: 'switch' })));
    return openForm({ title: `Add lands to ${p.name}`, submit: 'Add lands', text: 'Everyone in the project may see the lands you add.', fields: [list], onSubmit: (values) => {
        const ids = Object.entries(values).filter(([, on]) => on).map(([name]) => Number(name.slice(5)));
        if (!ids.length) {
            throw new Error('Choose at least one land.');
        }
        return addLands(p.id, ids);
    } });
}

function activityList(items) {
    const list = el('ol', 'feed');
    list.append(...items.map((a) => {
        const li = el('li');
        li.append(el('span', '', a.summary), el('small', '', `${a.userName ? `${a.userName}, ` : ''}${formatDate(a.createdAt)}`));
        return li;
    }));
    return list;
}
