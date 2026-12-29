/**
 * Edit a land record (land-edit.html#land=12[&mode=boundary]).
 *
 * The map fills the page. The panel has the boundary (live measurements, the chosen point, all points) and
 * the land details. "Save changes" shows the old and the new shape with the server's own measurements, and
 * saves boundary and details together as one new version. Nothing is kept in the browser: after a save, and
 * after a refresh, everything is read again from the server.
 */
import { ApiError, fetchBoundary, fetchLand, fetchLandGeometry, fetchLands, keepPageWhenSessionEnds, loginUrl, saveLandDetails, saveLandGeometry,
    validateLandGeometry } from '../core/api.js';
import { decimal, formatAcres, formatDate, formatHectares, formatLatLng, formatMetres, integer, M2_PER_ACRE, M2_PER_PERCH, plural } from '../core/format.js';
import { fetchRights, proposeBoundary } from '../core/platform.js';
import { createTabs } from '../core/tabs.js';
import { closeToast, describeError, el, icon, installGlobalErrorReporting, showToast } from '../core/ui.js';
import { createBoundaryEditor } from '../editing/boundary-editor.js';
import { check, clone, fromGeoJson, measure, pointCount, ringName, sameModel, segments, toGeoJson } from '../editing/land-geometry.js';
import { createMapTools } from '../map/map-tools.js';
import { createMapView } from '../map/map-view.js';
import { createSheet } from '../map/sheet.js';

installGlobalErrorReporting();

const byId = (id) => document.getElementById(id);
const SHEET = window.matchMedia('(max-width: 575.98px), (max-width: 899.98px) and (orientation: portrait)');
const MAX_EDITABLE_POINTS = 5000;
const ROWS_PER_STEP = 200;

const FIELDS = [
    ['name', 'f-name'], ['referenceNumber', 'f-reference'], ['description', 'f-description'], ['category', 'f-category'],
    ['location', 'f-location'], ['address', 'f-address'], ['status', 'f-status'], ['notes', 'f-notes'],
    ['surveyPlanReference', 'f-survey-ref'], ['surveyDate', 'f-survey-date'], ['identification', 'f-identification'],
    ['recordedOwnership', 'f-ownership'],
];
const LABELS = {
    name: 'Name', referenceNumber: 'Your reference', description: 'Description', category: 'Category',
    location: 'Location', address: 'Address', status: 'Status', notes: 'Notes',
    surveyPlanReference: 'Survey plan reference', surveyDate: 'Survey date', identification: 'Identification details',
    recordedOwnership: 'Recorded ownership', ownershipAuthorised: 'Ownership confirmation', attributes: 'Other information',
};

const state = {
    id: null,
    land: null,
    savedModel: null,
    savedDetails: null,
    model: null,
    editing: false,
    openedForBoundary: false,
    editStart: null,   // the shape when this editing session started: "Reset" returns to it
    problems: [],
    server: null,      // { revision, answer, error } of the last server check
    revision: 0,
    selected: null,
    ring: { p: 0, r: 0 },
    shownRows: ROWS_PER_STEP,
    saving: false,
};
const pointBox = el('div', 'edit-point');   // the fields of the chosen point, inside its row
const stage = byId('edit-stage');
const panel = byId('edit-panel');
let view = null;
let editor = null;
let sheet = null;
const tabs = createTabs(panel.querySelector('[role="tablist"]'), () => {
    if (SHEET.matches && sheet?.step() === 'peek') {
        sheet.go('half');
    }
});

start();

// ---- Start ---------------------------------------------------------------------------------------

async function start() {
    const params = new URLSearchParams(window.location.hash.slice(1));
    state.id = Number(params.get('land')) || null;
    if (!state.id) {
        fail('Choose a land record first', 'Open a land record in Land Analysis, then choose "Edit boundary".');
        return;
    }
    byId('edit-back').href = `land.html#land=${state.id}`;
    try {
        view = createMapView(byId('map'), {
            fullscreenElement: byId('main'),
            styleSlot: byId('style-slot'),
            fullscreenSlot: byId('fullscreen-slot'),
            onTileError: (layerName, { allFailed }) => showToast({
                type: 'warning', key: 'tile-error', delayMs: 10_000,
                title: allFailed ? `${layerName} map is not available` : 'Some map tiles did not load',
                message: 'Choose another map with the Satellite and Street switch. The boundary is not affected.',
            }),
        });
        editor = createBoundaryEditor(view.map, { onChange, onSelect, getPadding: padding });
    } catch (error) {
        console.error('The map could not be started.', error);
        fail('The map could not be started', describeError(error));
        return;
    }
    createMapTools(view, { getAllBounds: () => editor.bounds(), getSelectionBounds: () => editor.bounds(), getPadding: padding, onMessage: showToast });
    sheet = createSheet(panel, byId('edit-handle'), { active: () => SHEET.matches, peek: () => 176, onHeight: applyLayout });
    sheet.layout();
    applyLayout();
    SHEET.addEventListener('change', () => { sheet.layout(); applyLayout(); });
    new ResizeObserver(() => { sheet.layout(); applyLayout(); }).observe(stage);
    wireToolbar();
    wireForm();
    wireSave();
    window.addEventListener('beforeunload', (event) => {
        if (isDirty() && !state.saving) {
            event.preventDefault();
            event.returnValue = '';
        }
    });
    // A link to another land changes only the hash: start again for it, so one page never shows one land's
    // form with another land's boundary. Unsaved changes are asked about first.
    let shownHash = window.location.hash;
    window.addEventListener('hashchange', async () => {
        const wanted = window.location.hash;
        if (wanted === shownHash) {
            return;
        }
        if (isDirty()) {
            history.replaceState(null, '', shownHash);
            if (!(await confirmAction('Leave without saving?', 'Your changes to this land record are lost.', 'Leave'))) {
                return;
            }
            history.replaceState(null, '', wanted);
        }
        shownHash = wanted;
        state.saving = true; // confirmed: no second question while reloading
        window.location.reload();
    });
    state.openedForBoundary = params.get('mode') === 'boundary';
    if (!state.openedForBoundary) {
        tabs.select('tab-details', { silent: true });
    }
    await load({ fit: true });
    if (state.land && state.openedForBoundary) {
        setEditing(true);
    }
}

function fail(title, text, retry = null) {
    const box = byId('edit-error');
    const card = el('div', 'empty');
    const link = el('a', 'btn btn-secondary', 'Open Land Analysis');
    link.href = 'land.html';
    card.append(el('h2', '', title), el('p', '', text));
    if (retry) {
        const again = el('button', 'btn btn-primary', 'Try again');
        again.type = 'button';
        again.addEventListener('click', retry);
        card.append(again);
    }
    card.append(link);
    box.replaceChildren(card);
    box.hidden = false;
    panel.hidden = true;
}

/** Reads the land, its boundary and the list of lands (for the other boundaries of the same file). */
async function load({ fit = false } = {}) {
    let land;
    let geometry;
    let lands;
    let boundary;
    let rights;
    try {
        [land, geometry, lands, boundary, rights] = await Promise.all([fetchLand(state.id), fetchLandGeometry(state.id), fetchLands(), fetchBoundary(state.id), fetchRights(state.id)]);
    } catch (error) {
        const missing = error instanceof ApiError && error.status === 404;
        fail(missing ? 'This land record is not available' : 'The land record could not be loaded', describeError(error),
            missing ? null : () => window.location.reload());
        return;
    }
    if (!rights.canEdit) {
        fail('You may look at this land, not change it', 'Your role in the shared project is Viewer. An administrator of the project can make you an editor.');
        return;
    }
    state.land = land;
    state.savedModel = numberedLike(fromGeoJson(geometry.geometry), boundary);
    state.savedDetails = normalise(land.edit.details);
    state.model = clone(state.savedModel);
    state.server = null;
    state.selected = null;
    keepPageWhenSessionEnds(); // from here on there can be unsaved work on the page
    renderHead();
    fillForm(state.savedDetails);
    editor.load(state.savedModel, { fit });
    const tooLarge = geometry.pointCount > MAX_EDITABLE_POINTS;
    byId('tb-edit').hidden = tooLarge;
    byId('edit-too-large').hidden = !tooLarge;
    byId('edit-too-large').textContent = `This boundary has ${integer(geometry.pointCount)} points. Boundaries can be edited on the `
        + `map up to ${integer(MAX_EDITABLE_POINTS)} points. The land details can still be edited.`;
    showContext(lands.filter((l) => l.fileId === land.kml.fileId && l.id !== land.id).slice(0, 25));
}

/**
 * The geometry to edit can run the other way round than the KML file (GeoJSON has its own rule for the
 * direction). The points get the numbers they have in Land Analysis, the report and the CSV file.
 */
function numberedLike(model, boundary) {
    let next = 0;
    return model.map((rings) => rings.map((ring) => {
        const second = boundary[next]?.points[1];
        next += 1;
        const far = (pt) => Math.abs(pt.lat - second.latitude) + Math.abs(pt.lng - second.longitude);
        return second && far(ring[ring.length - 1]) < far(ring[1]) ? [ring[0], ...ring.slice(1).reverse()] : ring;
    }));
}

/** Other lands of the same KML file, as faint outlines (never editable). */
async function showContext(others) {
    const answers = await Promise.allSettled(others.map((l) => fetchLandGeometry(l.id)));
    editor.setContext(answers.filter((a) => a.status === 'fulfilled').map((a) => a.value.geometry));
}

const nameOfLand = () => state.land.edit.details.name ?? state.land.kml.name ?? 'Unnamed land';

function renderHead() {
    const { land } = state;
    byId('edit-mode-label').textContent = state.editing ? 'Editing boundary' : 'Edit';
    byId('edit-title').textContent = nameOfLand();
    document.title = `Edit ${nameOfLand()}: KML MAP`;
    byId('kml-origin').textContent = `${land.reference}, version ${land.edit.version}. From ${land.kml.fileName}`
        + `${land.edit.lastModifiedAt ? `, last changed ${formatDate(land.edit.lastModifiedAt)}` : ''}.`;
}

/** Keeps the map's own controls clear of the panel. */
function applyLayout() {
    if (!sheet) {
        return;
    }
    stage.style.setProperty('--right', `${SHEET.matches ? 0 : stage.clientWidth - panel.offsetLeft}px`);
    stage.style.setProperty('--bottom', `${SHEET.matches ? sheet.height() : 0}px`);
    byId('main').classList.toggle('is-covered', SHEET.matches && sheet.height() > 260);
}

function padding() {
    const phone = SHEET.matches;
    const bottom = phone ? Math.min(sheet?.height() ?? 176, stage.clientHeight * 0.55) + 60 : 40;
    return { paddingTopLeft: [40, phone ? 70 : 60], paddingBottomRight: [phone ? 76 : stage.clientWidth - panel.offsetLeft + 72, bottom] };
}

// ---- Boundary changes -----------------------------------------------------------------------------

function onChange(model, { final }) {
    if (final) {
        state.model = model;
    }
    renderMeasures(browserValues(measure(model)));
    if (!final) {
        return; // while a point is dragged: only the measurements
    }
    state.problems = check(model);
    editor.setInvalid(state.problems.some((p) => p.severity === 'error'));
    renderPoints();
    updateDirty();
    scheduleServerCheck();
}

function onSelect(selected) {
    state.selected = selected;
    if (selected && (selected.p !== state.ring.p || selected.r !== state.ring.r || selected.i >= state.shownRows)) {
        state.ring = { p: selected.p, r: selected.r };
        state.shownRows = Math.max(ROWS_PER_STEP, selected.i + 1);
        renderPoints();
    } else {
        markSelectedRow();
        renderPointDetail();
    }
    updateToolbar();
}

let checkTimer = 0;
let checkController = null;

/** The server checks the shape and measures it again shortly after the last change. */
function scheduleServerCheck() {
    clearTimeout(checkTimer);
    checkController?.abort();
    state.revision += 1;
    const revision = state.revision;
    state.server = null;
    if (sameModel(state.model, state.savedModel)) {
        renderMeasures(serverValues(state.land.measurements, state.land.kml));
    } else {
        checkTimer = setTimeout(() => serverCheck(revision), 450);
    }
    renderCheck();
}

async function serverCheck(revision) {
    const controller = new AbortController();
    checkController = controller;
    try {
        const answer = await validateLandGeometry(state.id, toGeoJson(state.model), { signal: controller.signal });
        if (revision !== state.revision) {
            return;
        }
        state.server = { answer };
        if (answer.calculated) {
            renderMeasures(serverValues(answer.calculated, answer.calculated));
        }
    } catch (error) {
        if (controller.signal.aborted || revision !== state.revision) {
            return;
        }
        state.server = { answer: null, error };
    }
    renderCheck();
    updateDirty();
}

const browserValues = (v) => ({ area: v.netArea, perimeter: v.outerPerimeter, points: v.points, lat: v.centroidLatitude, lng: v.centroidLongitude });
const serverValues = (v, counts) => ({ area: v.netArea.squareMetres, perimeter: v.outerPerimeter, points: counts.pointCount, lat: v.centroidLatitude, lng: v.centroidLongitude });

function renderMeasures(m) {
    const saved = serverValues(state.land.measurements, state.land.kml);
    byId('live-area').textContent = formatAcres(m.area);
    byId('live-area-diff').textContent = difference(m.area - saved.area, (v) => formatAcres(v), M2_PER_ACRE * 0.005);
    const list = byId('live-measures');
    const more = byId('more-measures');
    list.replaceChildren();
    more.replaceChildren();
    const row = (label, value, note = '', parent = list) => {
        const line = el('div', 'measure');
        const dd = el('dd', '', value);
        if (note) {
            dd.append(el('small', '', note));
        }
        line.append(el('dt', '', label), dd);
        parent.append(line);
    };
    const changed = !sameModel(state.model, state.savedModel);
    row('Perimeter', formatMetres(m.perimeter), changed ? difference(m.perimeter - saved.perimeter, formatMetres, 0.05) : '');
    row('Boundary points', integer(m.points), changed && m.points !== saved.points ? `${integer(saved.points)} saved` : '');
    row('Hectares', formatHectares(m.area), '', more);
    row('Perches', decimal(m.area / M2_PER_PERCH), '', more);
    row('Square metres', decimal(m.area), '', more);
    row('Centre (lat, lng)', formatLatLng(m.lat, m.lng), '', more);
}

/** "0.06 acres more than saved" */
function difference(by, format, smallest) {
    if (Math.abs(by) < 0.005) {
        return 'Same as saved';
    }
    return Math.abs(by) < smallest ? `Slightly ${by > 0 ? 'more' : 'less'} than saved` : `${format(Math.abs(by))} ${by > 0 ? 'more' : 'less'} than saved`;
}

const allProblems = () => state.server?.answer?.problems ?? state.problems;
const errorsNow = () => allProblems().filter((p) => p.severity === 'error');

function renderCheck() {
    const box = byId('edit-check');
    const unchanged = sameModel(state.model, state.savedModel);
    const errors = errorsNow();
    if (errors.length) {
        const part = el('div', 'is-error');
        const list = el('ul');
        for (const p of errors) {
            const li = el('li');
            if (Number.isInteger(p.ring) && Number.isInteger(p.polygon)) {
                const jump = el('button', 'link-btn', p.message);
                jump.type = 'button';
                jump.addEventListener('click', () => choosePoint({ p: p.polygon, r: p.ring, i: p.point ?? 0 }));
                li.append(jump);
            } else {
                li.textContent = p.message;
            }
            list.append(li);
        }
        part.append(line('bi-exclamation-triangle', 'This boundary cannot be saved yet.'), list);
        box.replaceChildren(part);
    } else if (unchanged) {
        box.replaceChildren();
    } else if (state.server?.error) {
        const part = el('div', 'is-error');
        const again = el('button', 'link-btn', 'Check again');
        again.type = 'button';
        again.addEventListener('click', () => serverCheck(state.revision));
        part.append(line('bi-wifi-off', 'The server could not check this boundary. Your changes are still here.'), again);
        box.replaceChildren(part);
    } else if (state.server?.answer) {
        const part = el('div');
        part.append(line('bi-check-circle', 'Checked. This boundary can be saved.', 'is-ok'));
        for (const p of allProblems()) {
            part.append(el('p', 'muted', p.message));
        }
        box.replaceChildren(part);
    } else {
        box.replaceChildren(line('bi-hourglass-split', 'Checking the boundary'));
    }
}

function line(iconName, text, className = '') {
    const p = el('p', className);
    p.append(icon(iconName), el('span', '', text));
    return p;
}

// ---- Boundary points --------------------------------------------------------------------------------

/** Selects a point and moves the map only when the point is not in view. */
function choosePoint(at) {
    editor.select(at);
    editor.showSelected(padding());
}

function renderPoints() {
    const model = state.model;
    if (!model[state.ring.p]?.[state.ring.r]) {
        state.ring = { p: 0, r: 0 };
    }
    const pick = byId('ring-select');
    pick.replaceChildren();
    model.forEach((rings, p) => rings.forEach((ring, r) => {
        const o = el('option', '', `${ringName(model, p, r)} (${plural(ring.length, 'point')})`);
        o.value = `${p}/${r}`;
        pick.append(o);
    }));
    pick.value = `${state.ring.p}/${state.ring.r}`;
    pick.hidden = pick.options.length < 2;

    const ring = model[state.ring.p][state.ring.r];
    const list = byId('points-list');
    const focused = list.contains(document.activeElement) ? document.activeElement : null;
    const shown = Math.min(ring.length, state.shownRows);
    const sides = segments(ring);
    list.replaceChildren(...ring.slice(0, shown).map((pt, i) => {
        const b = el('button');
        b.type = 'button';
        const number = el('b');
        number.append(el('span', 'visually-hidden', 'Point '), String(i + 1));
        const distance = el('span', '', formatMetres(sides[i].distance));
        distance.append(el('span', 'visually-hidden', ' to the next point'));
        b.append(number, ' ', el('span', '', formatLatLng(pt.lat, pt.lng)), ' ', distance);
        b.addEventListener('click', () => choosePoint({ ...state.ring, i }));
        const li = el('li');
        li.append(b);
        return li;
    }));
    const more = byId('points-more');
    more.hidden = shown >= ring.length;
    more.textContent = `Show more points (${integer(ring.length - shown)} left)`;
    markSelectedRow();
    renderPointDetail();
    if (focused) { // typing or using the list goes on where it was
        (pointBox.contains(focused) || focused.isConnected ? focused : selectedRow()?.firstElementChild)?.focus({ preventScroll: true });
    }
}

const isInShownRing = (s) => Boolean(s && s.p === state.ring.p && s.r === state.ring.r);

const selectedRow = () => (isInShownRing(state.selected) ? byId('points-list').children[state.selected.i] : null);

function markSelectedRow() {
    byId('points-list').querySelector('[aria-current]')?.removeAttribute('aria-current');
    selectedRow()?.firstElementChild.setAttribute('aria-current', 'true');
}

let detailKey = '';

/** The chosen point: its coordinates can be typed, so nothing needs dragging. */
function renderPointDetail() {
    const box = pointBox;
    const s = state.selected;
    const ring = s && state.model[s.p]?.[s.r];
    const pt = ring?.[s.i];
    const key = pt ? `${s.p}/${s.r}/${s.i}/${state.editing}/${ring.length}` : `none/${state.editing}`;
    const hint = byId('point-hint');
    hint.hidden = Boolean(pt);
    hint.textContent = state.editing
        ? 'Click a point on the map or in this list to change it. Drag a small white handle to add a point between two others.'
        : 'Choose "Edit boundary" to move, add or delete points.';
    const row = pt ? selectedRow() : null;
    if (row && box.parentElement !== row) {
        row.append(box);
    }
    if (pt && key === detailKey) { // the same point: only the values change, so the focus stays where it is
        fillPoint(pt, ring, s.i);
        return;
    }
    detailKey = key;
    box.replaceChildren();
    if (!pt) {
        box.remove();
        return;
    }
    const pair = el('div', 'edit-pair');
    pair.append(coordinateField('lat', 'Latitude'), coordinateField('lng', 'Longitude'));
    const error = el('div', 'invalid-feedback');
    error.id = 'point-error';
    error.setAttribute('role', 'alert');
    const sides = el('p');
    sides.id = 'point-sides';
    box.append(pair, error, sides);
    if (state.editing) {
        const actions = el('div', 'edit-point-actions');
        const add = el('button', 'btn btn-secondary btn-sm', 'Add point after');
        const del = el('button', 'btn btn-outline-danger btn-sm', 'Delete point');
        add.type = 'button';
        del.type = 'button';
        del.disabled = ring.length <= 3;
        add.addEventListener('click', addPoint);
        del.addEventListener('click', deletePoint);
        actions.append(add, del);
        box.append(actions);
        if (ring.length <= 3) {
            box.append(el('p', '', 'A boundary needs at least 3 points, so this one cannot be deleted.'));
        }
    }
    fillPoint(pt, ring, s.i);
    if (!row?.contains(document.activeElement)) {
        row?.scrollIntoView({ block: 'nearest' });
    }
}

function fillPoint(pt, ring, i) {
    for (const key of ['lat', 'lng']) {
        const input = byId(`point-${key}`);
        input.value = pt[key].toFixed(7);
        input.classList.remove('is-invalid');
    }
    byId('point-error').textContent = '';
    byId('point-error').style.display = '';
    const sides = segments(ring);
    const last = ring.length - 1;
    byId('point-sides').textContent = `${formatMetres(sides[i].distance)} to point ${i === last ? 1 : i + 2}, `
        + `${formatMetres(sides[i === 0 ? last : i - 1].distance)} from point ${i === 0 ? last + 1 : i}`
        + `${!pt.alt ? '' : `. Altitude ${decimal(pt.alt, 1)} m`}`;
}

function coordinateField(key, label) {
    const box = el('div');
    const input = el('input', 'form-control');
    input.id = `point-${key}`;
    input.type = 'text';
    input.inputMode = 'decimal';
    input.autocomplete = 'off';
    input.readOnly = !state.editing;
    input.setAttribute('aria-describedby', 'point-error');
    const name = el('label', 'form-label', label);
    name.htmlFor = input.id;
    input.addEventListener('keydown', (event) => {
        if (event.key === 'Enter') {
            event.preventDefault();
            apply();
        }
    });
    input.addEventListener('change', apply);
    function apply() {
        const s = state.selected;
        const pt = s && state.model[s.p]?.[s.r]?.[s.i];
        if (!pt || !state.editing || input.value.trim() === pt[key].toFixed(7)) {
            return;
        }
        const limit = key === 'lat' ? 90 : 180;
        const typed = Number(input.value.replace(',', '.').trim());
        const bad = input.value.trim() === '' || !Number.isFinite(typed) || Math.abs(typed) > limit;
        input.classList.toggle('is-invalid', bad);
        byId('point-error').textContent = bad ? `${label} must be a number from -${limit} to ${limit}.` : '';
        byId('point-error').style.display = bad ? 'block' : '';
        if (!bad) {
            editor.movePoint(s, key === 'lat' ? typed : pt.lat, key === 'lng' ? typed : pt.lng);
            editor.showSelected(padding());
        }
    }
    box.append(name, input);
    return box;
}

// ---- Tools and edit mode ----------------------------------------------------------------------------

function wireToolbar() {
    byId('tb-edit').addEventListener('click', () => {
        tabs.select('tab-boundary', { silent: true });
        setEditing(true);
        byId('tb-cancel').focus();
    });
    byId('tb-cancel').addEventListener('click', cancelEditing);
    byId('tb-add').addEventListener('click', addPoint);
    byId('tb-delete').addEventListener('click', deletePoint);
    byId('tb-undo').addEventListener('click', () => editor.undo());
    byId('tb-redo').addEventListener('click', () => editor.redo());
    byId('tb-reset').addEventListener('click', () => {
        editor.replace(state.editStart, 'reset');
        showToast({ key: 'reset', replace: true, title: 'Boundary reset', message: 'It is back to the shape from when you started editing. Undo brings your changes back.' });
    });
    byId('ring-select').addEventListener('change', (event) => {
        const [p, r] = event.target.value.split('/').map(Number);
        state.ring = { p, r };
        state.shownRows = ROWS_PER_STEP;
        renderPoints();
    });
    byId('points-more').addEventListener('click', () => {
        state.shownRows += ROWS_PER_STEP * 2;
        renderPoints();
    });
    byId('edit-back').addEventListener('click', async (event) => {
        if (isDirty()) {
            event.preventDefault();
            if (await confirmAction('Leave without saving?', 'Your changes to this land record are lost.', 'Leave')) {
                leave();
            }
        }
    });
    document.addEventListener('keydown', (event) => {
        const typing = event.target instanceof HTMLElement && ['INPUT', 'TEXTAREA', 'SELECT'].includes(event.target.tagName);
        if (!state.editing || event.defaultPrevented || typing || document.querySelector('.modal.show')) {
            return;
        }
        const key = event.key.toLowerCase();
        const mod = event.ctrlKey || event.metaKey;
        if (mod && key === 'z') {
            event.preventDefault();
            if (event.shiftKey) {
                editor.redo();
            } else {
                editor.undo();
            }
        } else if (mod && key === 'y') {
            event.preventDefault();
            editor.redo();
        } else if (key === 'delete' && state.selected) {
            event.preventDefault();
            deletePoint();
        } else if (key === 'escape') {
            editor.select(null);
        }
    });
}

function setEditing(on) {
    state.editing = on;
    if (on) {
        state.editStart = clone(state.model);
    }
    editor.setEditing(on);
    byId('main').classList.toggle('is-editing', on);
    byId('edit-tools').hidden = !on;
    byId('tb-cancel').hidden = !on;
    byId('tb-save').hidden = !on;
    byId('tb-edit').hidden = on || pointCount(state.model) > MAX_EDITABLE_POINTS;
    renderHead();
    renderPointDetail();
    updateDirty();
    if (on) {
        requestAnimationFrame(() => editor.fit());
    }
}

function addPoint() {
    if (!editor.addPointAfterSelected()) {
        showToast({ key: 'select-first', replace: true, title: 'Select a point first', message: 'The new point goes halfway along the side after it.' });
    }
}

function deletePoint() {
    if (editor.deleteSelected() === 'minimum') {
        showToast({ type: 'warning', key: 'minimum', replace: true, title: 'This point was not deleted', message: 'A boundary needs at least 3 points.' });
    }
}

function leave() {
    state.saving = true; // already confirmed: the browser does not ask again
    window.location.assign(`land.html#land=${state.id}`);
}

async function cancelEditing() {
    if (geometryDirty() && !(await confirmAction('Discard your boundary changes?', 'The boundary goes back to the last saved version.', 'Discard changes'))) {
        return;
    }
    if (state.openedForBoundary && !detailsDirty()) {
        leave();
        return;
    }
    editor.load(state.savedModel, { fit: false });
    setEditing(false);
    byId('tb-edit').focus();
}

function updateToolbar() {
    const s = state.selected;
    const ring = s && state.model?.[s.p]?.[s.r];
    byId('tb-undo').disabled = !editor.canUndo();
    byId('tb-redo').disabled = !editor.canRedo();
    byId('tb-add').disabled = !ring;
    byId('tb-delete').disabled = !ring || ring.length <= 3;
    byId('tb-reset').disabled = !state.editStart || sameModel(state.model, state.editStart);
}

// ---- Land details -----------------------------------------------------------------------------------

function wireForm() {
    byId('details-form').addEventListener('input', updateDirty);
    byId('details-form').addEventListener('submit', (event) => {
        event.preventDefault();
        openSave();
    });
    byId('attr-add').addEventListener('click', () => {
        addAttributeRow('', '');
        updateDirty();
        byId('attr-list').lastElementChild.querySelector('input').focus();
    });
}

function addAttributeRow(name, value) {
    const row = el('div', 'attr-row');
    const field = (label, maxLength, text) => {
        const input = el('input', 'form-control');
        input.placeholder = label;
        input.maxLength = maxLength;
        input.value = text ?? '';
        input.autocomplete = 'off';
        input.setAttribute('aria-label', label);
        return input;
    };
    const remove = el('button', 'icon-btn');
    remove.type = 'button';
    remove.setAttribute('aria-label', 'Remove this field');
    remove.append(icon('bi-x-lg'));
    remove.addEventListener('click', () => {
        row.remove();
        updateDirty();
        byId('attr-add').focus();
    });
    row.append(field('Name', 100, name), field('Value', 1000, value), remove);
    byId('attr-list').append(row);
}

function fillForm(details) {
    for (const [key, id] of FIELDS) {
        byId(id).value = details[key] ?? '';
    }
    byId('f-ownership-ok').checked = Boolean(details.ownershipAuthorised);
    byId('attr-list').replaceChildren();
    for (const a of details.attributes ?? []) {
        addAttributeRow(a.name, a.value);
    }
    byId('details-form').querySelectorAll('.is-invalid').forEach((input) => input.classList.remove('is-invalid'));
}

function readForm() {
    const details = {};
    for (const [key, id] of FIELDS) {
        details[key] = byId(id).value;
    }
    details.ownershipAuthorised = byId('f-ownership-ok').checked;
    details.attributes = [...byId('attr-list').children].map((row) => {
        const [n, v] = row.querySelectorAll('input');
        return { name: n.value, value: v.value };
    });
    return normalise(details);
}

/** The same cleaning as the server, so that "changed" means the same on both sides. */
function normalise(d) {
    const one = (v) => {
        const s = typeof v === 'string' ? v.replace(/[\u0000-\u0008\u000a-\u001f\u007f]/g, ' ').replace(/\t/g, ' ').trim() : '';
        return s === '' ? null : s;
    };
    const many = (v) => {
        const s = typeof v === 'string' ? v.replace(/\r\n?/g, '\n').replace(/[\u0000-\u0008\u000b-\u001f\u007f]/g, '').trim() : '';
        return s === '' ? null : s;
    };
    const ownership = one(d.recordedOwnership);
    return {
        name: one(d.name), referenceNumber: one(d.referenceNumber), description: many(d.description),
        category: one(d.category), location: one(d.location), address: many(d.address), status: one(d.status),
        notes: many(d.notes), surveyPlanReference: one(d.surveyPlanReference), surveyDate: one(d.surveyDate),
        identification: one(d.identification), recordedOwnership: ownership,
        ownershipAuthorised: ownership !== null && Boolean(d.ownershipAuthorised),
        attributes: (d.attributes ?? []).map((a) => ({ name: one(a.name), value: one(a.value) })).filter((a) => a.name !== null),
    };
}

/** Problems of the form that the server would refuse; marks the fields. */
function formProblems(details) {
    const problems = [];
    const mark = (id, on) => byId(id).classList.toggle('is-invalid', on);
    const ownershipMissing = details.recordedOwnership !== null && !byId('f-ownership-ok').checked;
    mark('f-ownership-ok', ownershipMissing);
    if (ownershipMissing) {
        problems.push('Confirm that you are authorised to record the ownership information, or leave it empty.');
    }
    const date = details.surveyDate;
    const future = date && new Date(`${date}T00:00:00Z`) > new Date(Date.now() + 86_400_000);
    mark('f-survey-date', Boolean(future));
    if (future) {
        problems.push('The survey date cannot be in the future.');
    }
    const unnamed = [...byId('attr-list').children].some((row) => {
        const [n, v] = row.querySelectorAll('input');
        const bad = !n.value.trim() && v.value.trim();
        n.classList.toggle('is-invalid', Boolean(bad));
        return bad;
    });
    if (unnamed) {
        problems.push('Every added field with a value needs a name.');
    }
    return problems;
}

function changedFields(before, after) {
    return Object.keys(LABELS).filter((key) => JSON.stringify(before[key]) !== JSON.stringify(after[key]));
}

// ---- Unsaved changes and saving ----------------------------------------------------------------------

const geometryDirty = () => Boolean(state.model && state.savedModel) && !sameModel(state.model, state.savedModel);
const detailsDirty = () => Boolean(state.savedDetails) && changedFields(state.savedDetails, readForm()).length > 0;
const isDirty = () => geometryDirty() || detailsDirty();

function updateDirty() {
    const g = geometryDirty();
    const d = detailsDirty();
    const text = d ? 'Unsaved changes' : g ? 'Boundary not saved' : 'No unsaved changes';
    if (byId('save-status').textContent !== text) {
        byId('save-status').textContent = text;
    }
    const blocked = g && errorsNow().length > 0;
    byId('tb-save').disabled = !(g || d) || blocked;
    byId('btn-save').disabled = !(g || d) || blocked;
    byId('btn-save').textContent = g ? 'Save changes' : 'Save details';
    byId('btn-discard').disabled = !d;
    updateToolbar();
}

function wireSave() {
    byId('btn-save').addEventListener('click', openSave);
    byId('tb-save').addEventListener('click', openSave);
    byId('btn-discard').addEventListener('click', async () => {
        if (await confirmAction('Discard your changes to the details?', 'The form goes back to the last saved version. The boundary is not affected.', 'Discard changes')) {
            fillForm(state.savedDetails);
            updateDirty();
        }
    });
    byId('save-confirm').addEventListener('click', confirmSave);
    byId('save-modal').addEventListener('hide.bs.modal', (event) => state.saving && event.preventDefault());
    byId('save-modal').addEventListener('hidden.bs.modal', () => {
        if (document.activeElement === document.body && saveOpener?.checkVisibility()) {
            saveOpener.focus();
        }
    });
}

let saveModal = null;
let saveOpener = null;
let pending = null;

async function openSave() {
    if (!isDirty() || state.saving) {
        return;
    }
    const details = readForm();
    const wrong = formProblems(details);
    if (wrong.length) {
        tabs.select('tab-details');
        byId('details-form').querySelector('.is-invalid')?.focus();
        showToast({ type: 'warning', key: 'form', replace: true, title: 'Check the land details', message: wrong.join(' ') });
        return;
    }
    closeToast('form');
    const g = geometryDirty();
    const d = detailsDirty();
    pending = { details, geometry: g ? toGeoJson(state.model) : null, saveDetails: d, baseVersion: state.land.edit.version };
    byId('save-modal-title').textContent = g ? 'Save this boundary?' : 'Save these details?';
    byId('change-description').value = '';
    saveModal ??= new window.bootstrap.Modal(byId('save-modal'));
    saveOpener = document.activeElement;
    saveModal.show();
    await reviewSave();
}

/** The server measures the new shape once more; both shapes and both areas are shown before saving. */
async function reviewSave() {
    const summary = byId('save-summary');
    byId('save-error').hidden = true;
    byId('save-confirm').disabled = true;
    byId('save-confirm').textContent = pending.geometry ? 'Save boundary' : 'Save details';
    let answer = null;
    if (pending.geometry) {
        const wait = el('p', 'loading-line', 'Checking the boundary');
        wait.prepend(spinner());
        summary.replaceChildren(wait);
        try {
            answer = await validateLandGeometry(state.id, pending.geometry);
        } catch (error) {
            summary.replaceChildren();
            showSaveError(error, { retry: reviewSave });
            return;
        }
        if (!answer.valid) {
            summary.replaceChildren();
            showProblems('This boundary cannot be saved:', answer.problems);
            return;
        }
    }
    summary.replaceChildren(...reviewParts(answer));
    byId('save-confirm').disabled = false;
    byId('save-confirm').focus();
}

function spinner() {
    const s = el('span', 'spinner-border spinner-border-sm');
    s.setAttribute('aria-hidden', 'true');
    return s;
}

function reviewParts(answer) {
    const parts = [];
    if (answer) {
        const before = state.land.measurements;
        const after = answer.calculated;
        const box = el('div', 'compare');
        const figure = el('figure');
        const caption = el('figcaption');
        for (const [name, text] of [['', 'Saved now'], ['new', 'New']]) {
            const key = el('span');
            key.append(el('i', name), text);
            caption.append(key);
        }
        figure.append(shapes(), caption);
        const table = el('table', 'table');
        const head = el('tr');
        head.append(el('th', '', ''), el('th', 'n', 'Saved now'), el('th', 'n', 'New'));
        head.children[0].append(el('span', 'visually-hidden', 'Measurement'));
        const thead = el('thead');
        thead.append(head);
        const body = el('tbody');
        const perches = (v) => decimal(v.netArea.squareMetres / M2_PER_PERCH);
        for (const [label, a, b] of [
            ['Area', formatAcres(before.netArea.squareMetres), formatAcres(after.netArea.squareMetres)],
            ['Hectares', decimal(before.netArea.hectares, 4), decimal(after.netArea.hectares, 4)],
            ['Perches', perches(before), perches(after)],
            ['Perimeter', formatMetres(before.outerPerimeter), formatMetres(after.outerPerimeter)],
            ['Boundary points', integer(state.land.kml.pointCount), integer(after.pointCount)],
        ]) {
            const tr = el('tr');
            const th = el('th', '', label);
            th.scope = 'row';
            tr.append(th, el('td', 'n', a), el('td', `n${a === b ? '' : ' is-changed'}`, b));
            body.append(tr);
        }
        table.append(thead, body);
        box.append(figure, table);
        parts.push(box);
        for (const p of answer.problems.filter((x) => x.severity !== 'error')) {
            parts.push(el('p', 'notice is-warning mt-3', p.message));
        }
        parts.push(el('p', 'muted mt-3', 'Stored surroundings were measured from the old boundary, so they are removed. You can look them up again.'));
    }
    if (pending.saveDetails) {
        const list = el('dl', 'facts save-fields');
        for (const key of changedFields(state.savedDetails, pending.details)) {
            const value = key === 'attributes' ? plural(pending.details.attributes.length, 'field')
                : key === 'ownershipAuthorised' ? (pending.details.ownershipAuthorised ? 'Confirmed' : 'Not confirmed')
                    : pending.details[key] ?? 'Empty';
            const row = el('div');
            row.append(el('dt', '', LABELS[key]), el('dd', '', String(value).slice(0, 160)));
            list.append(row);
        }
        parts.push(list);
    }
    return parts;
}

/** The saved and the new boundary in one picture, on the map's own projection. */
function shapes() {
    const NS = 'http://www.w3.org/2000/svg';
    const at = (pt) => view.map.project([pt.lat, pt.lng], 20);
    const sets = [state.savedModel, state.model].map((model) => model.flat().map((ring) => ring.map(at)));
    const all = sets.flat(2);
    const min = [Math.min(...all.map((p) => p.x)), Math.min(...all.map((p) => p.y))];
    const max = [Math.max(...all.map((p) => p.x)), Math.max(...all.map((p) => p.y))];
    const [w, h] = [360, 270];
    const k = Math.min((w - 40) / Math.max(max[0] - min[0], 1e-6), (h - 40) / Math.max(max[1] - min[1], 1e-6));
    const x = (p) => (w - (max[0] - min[0]) * k) / 2 + (p.x - min[0]) * k;
    const y = (p) => (h - (max[1] - min[1]) * k) / 2 + (p.y - min[1]) * k;
    const svg = document.createElementNS(NS, 'svg');
    svg.setAttribute('viewBox', `0 0 ${w} ${h}`);
    svg.setAttribute('role', 'img');
    svg.setAttribute('aria-label', 'The saved boundary and the new boundary over each other');
    sets.forEach((rings, i) => {
        const path = document.createElementNS(NS, 'path');
        path.setAttribute('class', i === 0 ? 'old' : 'new');
        path.setAttribute('fill-rule', 'evenodd');
        path.setAttribute('d', rings.map((ring) => `M${ring.map((p) => `${x(p).toFixed(1)} ${y(p).toFixed(1)}`).join('L')}Z`).join(''));
        svg.append(path);
    });
    svg.append(svg.firstChild); // the saved shape (dashed) on top, so both can be seen where they agree
    return svg;
}

function showProblems(message, problems) {
    const box = byId('save-error');
    const ul = el('ul', 'mb-0 mt-1');
    problems.filter((p) => p.severity === 'error').forEach((p) => ul.append(el('li', '', p.message)));
    box.replaceChildren(el('div', '', message), ul);
    box.hidden = false;
    byId('save-confirm').disabled = true;
}

/** A failed save: says what happened, keeps every change and offers the next step. */
function showSaveError(error, { retry }) {
    const box = byId('save-error');
    const button = byId('save-confirm');
    const ended = error instanceof ApiError && (error.status === 401 || error.code === 'CSRF_TOKEN_INVALID');
    const conflict = error instanceof ApiError && error.code === 'VERSION_CONFLICT';
    if (error instanceof ApiError && error.code === 'APPROVAL_REQUIRED') {
        offerProposal(box, button);
        return;
    }
    if (error instanceof ApiError && error.details?.problems) {
        showProblems(error.message, error.details.problems);
        return;
    }
    const text = ended ? 'Nothing was saved because you have been logged out. Log in again in a new tab, then come back here and try again.'
        : conflict ? 'Nothing was saved. This land record was changed somewhere else after you opened it. Reload the page to see the newer version; your changes here are then lost.'
            : `Nothing was saved. ${describeError(error)}`;
    box.replaceChildren(el('div', '', `${text}${conflict ? '' : ' Your changes are still here.'}`));
    if (ended) {
        const link = el('a', '', 'Log in in a new tab');
        link.href = loginUrl();
        link.target = '_blank';
        link.rel = 'noopener';
        box.append(link);
    }
    box.hidden = false;
    button.disabled = conflict;
    button.textContent = 'Try again';
    button.dataset.retry = retry === reviewSave ? 'review' : '';
}

/** An editor of a project that asks for approval sends the boundary to the owner instead of saving it. */
function offerProposal(box, button) {
    const send = el('button', 'btn btn-primary btn-sm mt-2', 'Send for approval');
    send.type = 'button';
    send.addEventListener('click', async () => {
        send.disabled = true;
        try {
            await proposeBoundary(state.id, { baseVersion: pending.baseVersion, geometry: pending.geometry, message: byId('change-description').value.trim() || null });
            saveModal.hide();
            await load();
            setEditing(false);
            showToast({ type: 'success', title: 'Sent for approval', message: 'The land changes when its owner or an administrator of the project approves your boundary. You get a notification.' });
        } catch (error) {
            send.disabled = false;
            box.append(el('p', 'mt-2 mb-0', `It was not sent. ${describeError(error)}`));
        }
    });
    box.replaceChildren(el('div', '', 'In this project, boundary changes need approval. Nothing was saved yet; your changes are still here.'), send);
    box.hidden = false;
    button.disabled = true;
}

async function confirmSave() {
    if (!pending || state.saving) {
        return;
    }
    const button = byId('save-confirm');
    if (button.dataset.retry === 'review') {
        button.dataset.retry = '';
        await reviewSave();
        return;
    }
    state.saving = true;
    byId('save-error').hidden = true;
    button.disabled = true;
    button.setAttribute('aria-busy', 'true');
    button.replaceChildren(spinner(), 'Saving');
    const changeDescription = byId('change-description').value.trim() || null;
    try {
        const saved = pending.geometry
            ? await saveLandGeometry(state.id, { baseVersion: pending.baseVersion, geometry: pending.geometry,
                details: pending.saveDetails ? pending.details : null, changeDescription })
            : await saveLandDetails(state.id, { baseVersion: pending.baseVersion, details: pending.details, changeDescription });
        state.saving = false;
        saveModal.hide();
        const boundary = Boolean(pending.geometry);
        // Everything shown now comes from the server again: the saved state is the source of truth.
        await load();
        setEditing(false);
        const now = saved.measurements?.netArea?.squareMetres;
        showToast({ type: 'success', title: boundary ? 'Boundary saved' : 'Details saved',
            message: boundary && now ? `The area is now ${formatAcres(now)}. The original KML file is unchanged.` : `This is version ${saved.edit.version}. The original KML file is unchanged.`,
            action: { label: 'Open the land record', onClick: leave } });
    } catch (error) {
        state.saving = false;
        showSaveError(error, { retry: confirmSave });
    } finally {
        button.removeAttribute('aria-busy');
    }
}

/** A dialog that answers true (confirmed) or false; the safe answer has the focus. */
function confirmAction(title, text, okLabel) {
    const dialog = byId('confirm-modal');
    byId('confirm-title').textContent = title;
    byId('confirm-text').textContent = text;
    const ok = byId('confirm-ok');
    ok.textContent = okLabel;
    const modal = window.bootstrap.Modal.getOrCreateInstance(dialog);
    return new Promise((resolve) => {
        let answered = false;
        const onOk = () => {
            answered = true;
            modal.hide();
        };
        ok.addEventListener('click', onOk, { once: true });
        dialog.addEventListener('shown.bs.modal', () => byId('confirm-keep').focus(), { once: true });
        dialog.addEventListener('hidden.bs.modal', () => {
            ok.removeEventListener('click', onOk);
            resolve(answered);
        }, { once: true });
        modal.show();
    });
}
