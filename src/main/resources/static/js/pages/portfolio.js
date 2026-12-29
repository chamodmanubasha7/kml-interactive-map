/** The portfolio: real totals from the database, search and filters, a map of the results, and exports of chosen lands. */
import { downloadBlob, fetchOutlines, fetchSettings } from '../core/api.js';
import { barList, monthColumns, SERIES } from '../core/charts.js';
import { busy, confirmAction, failure, field, loading, notice, openForm } from '../core/forms.js';
import { formatAcres, formatDate, integer, M2_PER_ACRE, plural } from '../core/format.js';
import { arrive, countUp } from '../core/motion.js';
import { parcelPreview } from '../core/parcel-preview.js';
import { addLands, deleteSearch, fetchIssues, fetchPortfolio, fetchPortfolioLands, fetchProjects, fetchSearches, query, saveSearch, setBookmark } from '../core/platform.js';
import { describeError, displayFileName, el, formatSize, iconButton, installGlobalErrorReporting, showToast } from '../core/ui.js';
import { createMiniMap, drawOutlines } from '../map/mini-map.js';

installGlobalErrorReporting();

const byId = (id) => document.getElementById(id);
const FLAGS = ['bookmarked', 'edited', 'warnings', 'pending'];
const SIZE = 25;
/** The size classes of the server. */
const SIZES = { 1: 'Under 1,000 m²', 2: '1,000 m² to 1 acre', 3: '1 acre to 1 hectare', 4: '1 to 10 hectares', 5: '10 to 100 hectares', 6: 'Over 100 hectares' };
const form = byId('filters');
const chosen = new Map();   // land id -> land, kept over pages and filters
let filters = readAddress();
let outlines = new Map();
let mini = null;
let moving = false;
let drawn = null;
let shownIds = '';
let searches = [];
let projects = [];
let request = null;
let timer = 0;

start();

async function start() {
    bind();
    load();
    loadLands();
    const [settings, projectList, saved] = await Promise.all([fetchSettings().catch(() => null), fetchProjects().catch(() => []), fetchSearches().catch(() => [])]);
    projects = projectList;
    searches = saved;
    form.elements.project.append(...projects.map((p) => new Option(p.name, p.id)));
    form.elements.project.value = filters.project ?? '';
    fillSearches();
    mini = createMiniMap(byId('lands-map'), { provider: settings?.imagery });
    mini.map.on('moveend', () => filters.bbox && !moving && setBox());
    fetchOutlines().then((list) => { outlines = new Map(list.map((o) => [o.id, o])); loadLands(); }).catch((error) => console.warn('The outlines could not be loaded.', error));
}

// ---- Totals and charts --------------------------------------------------------------------------------

async function load() {
    try {
        const p = await fetchPortfolio();
        const { totals: t, files: f } = p;
        byId('lead').textContent = t.lands ? `${plural(t.lands, 'land')}, ${formatAcres(t.area)} in all.` : 'Upload a file with a polygon to start.';
        const tiles = [['Lands', t.lands, t.shared ? `${integer(t.shared)} shared with you` : 'all your own'], ['Files', f.files, formatSize(f.bytes)], ['Placemarks', f.features, f.imported ? `${integer(f.imported)} files converted` : null],
            ['Boundaries edited', t.edited, null], ['Inspections', t.inspections, t.inspected ? `on ${plural(t.inspected, 'land')}` : null], ['Documents', t.documents, null], ['Projects', p.projects, null]];
        byId('totals').replaceChildren(...tiles.map(([label, value, note]) => {
            const box = el('div');
            const dd = el('dd');
            countUp(dd, value, integer);
            const dt = el('dt', '', label);
            if (note) {
                dt.append(el('small', '', note));
            }
            box.append(dt, dd);
            return box;
        }));
        byId('approvals').replaceChildren(...(p.pendingApprovals ? [approvalNotice(p.pendingApprovals)] : []));
        const months = p.months.map((m) => m.month);
        byId('months').replaceChildren(monthColumns(months, [{ name: 'Files uploaded', colour: SERIES[0], values: p.months.map((m) => m.uploads) },
            { name: 'Changes saved', colour: SERIES[1], values: p.months.map((m) => m.edits) }, { name: 'Inspections', colour: SERIES[2], values: p.months.map((m) => m.inspections) }]));
        const none = () => el('p', 'muted', 'No lands yet.');
        byId('sizes').replaceChildren(t.lands ? barList(p.sizes.map((s) => ({ name: SIZES[s.name] ?? s.name, value: s.lands, text: integer(s.lands), note: `${formatAcres(s.area)} together` })), { label: 'Lands by size' }) : none());
        byId('categories').replaceChildren(t.lands ? barList(p.categories.map((c) => ({ name: c.name || 'No category', value: c.area, text: formatAcres(c.area), note: plural(c.lands, 'land'), key: c.name })),
            { label: 'Area by category', onPick: (c) => { if (c.key) { filters.category = c.key; apply(); byId('lands-title').scrollIntoView({ block: 'start' }); } } }) : none());
        byId('activity').replaceChildren(...p.activity.slice(0, 10).map((a) => {
            const li = el('li');
            const words = a.landId ? el('a', '', a.summary) : el('span', '', a.summary);
            if (a.landId) {
                words.href = `intel.html#land=${a.landId}&tool=timeline`;
            }
            li.append(words, el('small', '', `${a.userName ? `${a.userName}, ` : ''}${formatDate(a.createdAt)}`));
            return li;
        }), ...(p.activity.length ? [] : [el('li', 'muted', 'Nothing has happened yet.')]));
        arrive(document.querySelectorAll('.figure-strip, .portfolio-lands'));
    } catch (error) {
        byId('page-error').hidden = false;
        byId('page-error').replaceChildren(failure('The totals could not be loaded.', error, () => { byId('page-error').hidden = true; load(); }));
    }
}

function approvalNotice(count) {
    const link = el('a', '', 'Decide about them');
    link.href = 'projects.html';
    const text = el('span', '', `${plural(count, 'boundary change')} ${count === 1 ? 'waits' : 'wait'} for your approval. `);
    text.append(link);
    return notice(text, 'mb-4');
}

// ---- Filters ----------------------------------------------------------------------------------------------

function readAddress() {
    const params = new URLSearchParams(window.location.search);
    return Object.fromEntries([...params].filter(([k]) => ['q', 'category', 'status', 'sort', 'minArea', 'maxArea', 'owner', 'inspected', 'modifiedDays', 'project', 'bbox', 'page', ...FLAGS].includes(k)));
}

function bind() {
    form.addEventListener('submit', (event) => event.preventDefault());
    form.addEventListener('input', (event) => {
        clearTimeout(timer);
        timer = setTimeout(() => {
            const v = (name) => form.elements[name].value.trim();
            Object.assign(filters, { q: v('q'), category: v('category'), status: v('status'), sort: v('sort'), owner: v('owner'), inspected: v('inspected'), modifiedDays: v('modifiedDays'), project: v('project'),
                minArea: v('minAcres') ? Number(v('minAcres')) * M2_PER_ACRE : '', maxArea: v('maxAcres') ? Number(v('maxAcres')) * M2_PER_ACRE : '' });
            apply();
        }, event.target.type === 'search' || event.target.type === 'number' ? 250 : 0);
    });
    for (const chip of document.querySelectorAll('[data-flag]')) {
        chip.addEventListener('click', () => {
            filters[chip.dataset.flag] = filters[chip.dataset.flag] ? '' : 'true';
            apply();
        });
    }
    byId('in-view').addEventListener('click', () => {
        if (filters.bbox) {
            filters.bbox = '';
            apply();
        } else {
            setBox();
        }
    });
    byId('reset').addEventListener('click', () => { filters = {}; apply(); });
    byId('previous').addEventListener('click', () => turn(-1));
    byId('next').addEventListener('click', () => turn(1));
    byId('save-search').addEventListener('click', keepSearch);
    byId('searches').addEventListener('change', (event) => {
        const s = searches.find((x) => String(x.id) === event.target.value);
        filters = s ? Object.fromEntries(Object.entries(s.filters).filter(([, v]) => v)) : {};
        apply(false);
        byId('delete-search').hidden = !s;
    });
    byId('delete-search').addEventListener('click', () => {
        const s = searches.find((x) => String(x.id) === byId('searches').value);
        confirmAction({ title: 'Delete this saved search?', text: `“${s.name}” is removed. The lands are not affected.`, action: 'Delete search', onConfirm: async () => {
            await deleteSearch(s.id);
            searches = searches.filter((x) => x !== s);
            fillSearches();
        } });
    });
    byId('bulk-clear').addEventListener('click', () => { chosen.clear(); showBulk(); byId('lands').querySelectorAll('input').forEach((i) => { i.checked = false; }); });
    byId('bulk-export').addEventListener('click', exportLands);
    byId('bulk-project').addEventListener('click', addToProject);
    byId('issues-button').addEventListener('click', (event) => busy(event.currentTarget, checkIssues, { title: 'The boundaries could not be checked' }));
    byId('issues-close').addEventListener('click', () => { byId('issues').hidden = true; byId('issues-button').focus(); });
    window.addEventListener('popstate', () => { filters = readAddress(); loadLands(); });
    showFilters();
}

function setBox() {
    const b = mini.map.getBounds();
    filters.bbox = [Math.max(-180, b.getWest()), b.getSouth(), Math.min(180, b.getEast()), b.getNorth()].map((n) => n.toFixed(6)).join(',');
    apply();
}

function turn(by) {
    filters.page = Number(filters.page ?? 0) + by;
    apply(true, false);
    byId('lands-title').scrollIntoView({ block: 'start' });
}

function apply(freeSearch = true, firstPage = true) {
    if (firstPage) {
        delete filters.page;
    }
    if (freeSearch) {
        byId('searches').value = '';
        byId('delete-search').hidden = true;
    }
    const text = query(filters);
    history.replaceState(null, '', text ? `?${text}` : window.location.pathname);
    showFilters();
    loadLands();
}

function showFilters() {
    const set = (name, value) => { if (document.activeElement !== form.elements[name]) { form.elements[name].value = value ?? ''; } };
    ['q', 'category', 'status', 'owner', 'inspected', 'modifiedDays', 'project'].forEach((name) => set(name, filters[name]));
    form.elements.sort.value = filters.sort || 'modified';
    set('minAcres', filters.minArea ? Number((filters.minArea / M2_PER_ACRE).toFixed(4)) : '');
    set('maxAcres', filters.maxArea ? Number((filters.maxArea / M2_PER_ACRE).toFixed(4)) : '');
    document.querySelectorAll('[data-flag]').forEach((c) => c.setAttribute('aria-pressed', String(Boolean(filters[c.dataset.flag]))));
    byId('in-view').setAttribute('aria-pressed', String(Boolean(filters.bbox)));
    byId('reset').hidden = !Object.entries(filters).some(([k, v]) => v && k !== 'sort' && k !== 'page');
}

// ---- The list and its map -----------------------------------------------------------------------------------

async function loadLands() {
    request?.abort();
    const mine = new AbortController();
    request = mine;
    const list = byId('lands');
    if (!list.childElementCount) {
        list.replaceChildren(loading('Loading the lands'));
    }
    list.classList.add('is-loading');
    try {
        const answer = await fetchPortfolioLands({ ...filters, sort: filters.sort || 'modified', page: filters.page ?? 0, size: SIZE }, { signal: mine.signal });
        show(answer);
    } catch (error) {
        if (request === mine && !mine.signal.aborted) {
            list.replaceChildren(failure('The lands could not be loaded.', error, loadLands));
        }
    } finally {
        if (request === mine) {
            list.classList.remove('is-loading');
        }
    }
}

function options(name, groups, all) {
    const select = form.elements[name];
    const names = groups.map((g) => g.name).filter(Boolean);
    if (filters[name] && !names.includes(filters[name])) {
        names.push(filters[name]);
    }
    select.replaceChildren(new Option(all, ''), ...names.map((n) => new Option(n, n)));
    select.value = filters[name] ?? '';
}

function show(answer) {
    options('category', answer.categories, 'Every category');
    options('status', answer.statuses, 'Every status');
    byId('lands-count').textContent = `${plural(answer.total, 'land')}, ${formatAcres(answer.area)}`;
    const table = el('ul', 'land-table');
    table.append(...answer.lands.map(row));
    byId('lands').replaceChildren(answer.lands.length ? table : empty());
    const pages = Math.ceil(answer.total / SIZE);
    byId('pager').hidden = pages < 2;
    byId('page-of').textContent = `Page ${answer.page + 1} of ${pages}`;
    byId('previous').disabled = answer.page === 0;
    byId('next').disabled = answer.page + 1 >= pages;
    drawMap(answer.lands);
    showBulk();
}

function empty() {
    const box = el('div', 'empty');
    const filtered = !byId('reset').hidden;
    box.append(el('h3', '', filtered ? 'No land matches' : 'No lands yet'), el('p', '', filtered ? 'Change or clear the filters.' : 'Upload a file with a polygon. Each polygon becomes a land.'));
    if (!filtered) {
        const link = el('a', 'btn btn-primary', 'Upload a file');
        link.href = 'files.html';
        box.append(link);
    }
    return box;
}

const reference = (l) => l.reference ?? `LAND-${String(l.id).padStart(6, '0')}`;

function row(l) {
    const li = el('li');
    li.dataset.id = l.id;
    const check = el('input', 'form-check-input');
    check.type = 'checkbox';
    check.checked = chosen.has(l.id);
    check.setAttribute('aria-label', `Choose ${l.name ?? reference(l)}`);
    check.addEventListener('change', () => { if (check.checked) { chosen.set(l.id, l); } else { chosen.delete(l.id); } showBulk(); });
    const outline = outlines.get(l.id);
    const link = el('a', 'land-link');
    link.href = `intel.html#land=${l.id}`;
    const words = el('span');
    const tags = [l.own ? null : 'shared', l.category, l.status, l.geometryEdited ? `version ${l.version}` : null, l.lastInspected ? `inspected ${formatDate(l.lastInspected, { time: false })}` : null, l.documents ? plural(l.documents, 'document') : null].filter(Boolean);
    words.append(el('strong', '', l.name ?? 'Unnamed polygon'), el('small', '', `${reference(l)}, ${displayFileName(l.fileName)}${tags.length ? `, ${tags.join(', ')}` : ''}`));
    if (l.pending) {
        words.append(el('em', '', `${plural(l.pending, 'change')} waiting for approval`));
    }
    link.append(parcelPreview({ polygons: outline?.coordinates ? [outline.coordinates] : [], bounds: l }, { width: 64, height: 48 }), words, el('span', 'land-area', formatAcres(l.area)));
    const mark = iconButton(l.bookmarked ? 'bi-bookmark-fill' : 'bi-bookmark', `Bookmark ${l.name ?? reference(l)}`, async () => {
        try {
            await setBookmark(l.id, !l.bookmarked);
            l.bookmarked = !l.bookmarked;
            mark.setAttribute('aria-pressed', String(l.bookmarked));
            mark.firstElementChild.className = `bi ${l.bookmarked ? 'bi-bookmark-fill' : 'bi-bookmark'}`;
        } catch (error) {
            showToast({ type: 'error', title: 'The bookmark was not saved', message: describeError(error), key: 'bookmark', replace: true });
        }
    });
    mark.setAttribute('aria-pressed', String(l.bookmarked));
    li.append(check, link, mark);
    li.addEventListener('mouseenter', () => drawn?.highlight(l.id));
    li.addEventListener('mouseleave', () => drawn?.highlight(null));
    return li;
}

function drawMap(lands) {
    if (!mini) {
        return;
    }
    const ids = `${lands.map((l) => l.id).join()}:${outlines.size}`;
    if (ids === shownIds) {
        return;
    }
    shownIds = ids;
    drawn?.remove();
    const names = new Map(lands.map((l) => [l.id, l.name ?? reference(l)]));
    // A land shared through a project has no outline in the list of own lands: its extent is drawn instead.
    const shapes = lands.map((l) => outlines.get(l.id)?.coordinates ? outlines.get(l.id)
        : { id: l.id, coordinates: [[[[l.west, l.south], [l.east, l.south], [l.east, l.north], [l.west, l.north], [l.west, l.south]]]] });
    drawn = drawOutlines(mini.map, shapes, { nameOf: (o) => names.get(o.id), onPick: (o) => {
        const li = byId('lands').querySelector(`li[data-id="${o.id}"]`);
        const check = li.querySelector('input');
        check.click();
        li.scrollIntoView({ block: 'nearest' });
        byId('announcer').textContent = `${names.get(o.id)} ${check.checked ? 'chosen' : 'no longer chosen'}`;
    } });
    if (drawn.bounds && !filters.bbox) {
        moving = true;
        mini.map.fitBounds(drawn.bounds, { padding: [30, 30], maxZoom: 17, animate: false });
        moving = false;
    }
    drawn.refresh();
}

// ---- Chosen lands ---------------------------------------------------------------------------------------------

function showBulk() {
    byId('bulk').hidden = chosen.size === 0;
    const area = [...chosen.values()].reduce((sum, l) => sum + l.area, 0);
    byId('bulk-count').textContent = `${plural(chosen.size, 'land')} chosen, ${formatAcres(area)}`;
}

const FORMATS = [['KML', 'KML, for Google Earth'], ['KMZ', 'KMZ, KML zipped'], ['GEOJSON', 'GeoJSON'], ['SHAPEFILE', 'Shapefile (ZIP)'], ['GEOPACKAGE', 'GeoPackage'], ['GPX', 'GPX, boundaries as tracks'], ['CSV', 'CSV, one row per land'], ['CSV_POINTS', 'CSV, one row per boundary point']];
const ENDING = { KML: 'kml', KMZ: 'kmz', GEOJSON: 'geojson', SHAPEFILE: 'zip', GEOPACKAGE: 'gpkg', GPX: 'gpx', CSV: 'csv', CSV_POINTS: 'csv' };

function exportLands() {
    openForm({ title: `Export ${plural(chosen.size, 'land')}`, submit: 'Export', text: 'The current boundaries are written, with their names and measurements. Coordinates are WGS 84 latitude and longitude.',
        fields: [{ name: 'format', label: 'Format', type: 'select', options: FORMATS }, { name: 'name', label: 'File name', value: 'lands', required: true, maxlength: 100 }],
        onSubmit: ({ format, name }) => downloadBlob('api/exports', `${name}.${ENDING[format]}`, { method: 'POST', headers: { 'Content-Type': 'application/json', Accept: '*/*' }, body: JSON.stringify({ landIds: [...chosen.keys()], format, name }) }) });
}

async function addToProject() {
    const manageable = projects.filter((p) => p.role !== 'VIEWER');
    const own = [...chosen.values()].filter((l) => l.own);
    if (!own.length) {
        showToast({ type: 'info', title: 'These lands belong to others', message: 'Only the owner of a land record can add it to a project.', key: 'bulk' });
        return;
    }
    if (!manageable.length) {
        showToast({ type: 'info', title: 'You have no project yet', key: 'bulk', message: 'Create one first.', action: { label: 'Open projects', onClick: () => { window.location.href = 'projects.html'; } } });
        return;
    }
    const done = await openForm({ title: 'Add to a project', submit: `Add ${plural(own.length, 'land')}`, text: 'Everyone in the project may then see these lands.',
        fields: [field({ name: 'project', label: 'Project', type: 'select', options: manageable.map((p) => [p.id, p.name]) })], onSubmit: ({ project }) => addLands(project, own.map((l) => l.id)).then(() => project) });
    if (done) {
        showToast({ type: 'success', title: 'Added to the project', action: { label: 'Open the project', onClick: () => { window.location.href = `projects.html#project=${done}`; } } });
    }
}

async function keepSearch() {
    const values = Object.fromEntries(Object.entries(filters).filter(([k, v]) => v && k !== 'page'));
    const saved = await openForm({ title: 'Save this search', fields: [{ name: 'name', label: 'Name', required: true, maxlength: 100 }], onSubmit: ({ name }) => saveSearch(name, values) });
    if (saved) {
        searches = await fetchSearches().catch(() => searches);
        fillSearches(saved.id);
    }
}

function fillSearches(id = '') {
    const select = byId('searches');
    select.replaceChildren(new Option(searches.length ? 'Saved searches' : 'No saved searches', ''), ...searches.map((s) => new Option(s.name, s.id)));
    select.value = String(id);
    byId('delete-search').hidden = !id;
}

// ---- Boundary check ----------------------------------------------------------------------------------------------

async function checkIssues() {
    const r = await fetchIssues();
    const box = byId('issues-body');
    byId('issues').hidden = false;
    const NAMES = { OVERLAP: 'Overlap', DUPLICATE: 'Possible duplicate', INVALID: 'Invalid boundary' };
    const list = el('ul', 'issue-list');
    list.append(...r.issues.map((i) => {
        const li = el('li');
        const link = el('a', '', i.other ? `${i.land} and ${i.other}` : i.land);
        link.href = i.type === 'INVALID' ? `intel.html#land=${i.landId}&tool=shapes` : `intel.html#land=${i.landId}&tool=neighbours`;
        li.append(el('strong', '', NAMES[i.type]), link, el('span', '', i.message));
        return li;
    }));
    box.replaceChildren(el('p', '', `${plural(r.lands, 'land')} checked, ${plural(r.issues.length, 'finding')}.${r.complete ? '' : ' There are more lands than one check can compare; the list is not complete.'} An overlap can also come from different accuracy of the files.`), list);
    byId('issues-title').focus();
}
