/**
 * Report designer: the parts of the PDF report of one land, with a preview made from the same stored data.
 * The PDF itself is made by the server. Parts that depend on an outside source and were not looked up yet say so.
 * Address: report.html#land=12
 */
import { downloadBlob, downloadUrl, fetchBoundary, fetchLand, fetchLandGeometry, fetchLandHistory, fetchSurroundings, landFileUrl } from '../core/api.js';
import { saveFile } from '../core/download.js';
import { busy, failure, field, loading, notice } from '../core/forms.js';
import { decimal, formatAcres, formatDate, formatLatLng, formatMetres, integer, plural } from '../core/format.js';
import { parcelPreview } from '../core/parcel-preview.js';
import { fetchAccess, fetchAllLands, fetchEnvironment, fetchInspections, fetchNeighbours, fetchOverlays, fetchRights, fetchTerrain } from '../core/platform.js';
import { currentUser } from '../core/session.js';
import { button, displayFileName, el, installGlobalErrorReporting } from '../core/ui.js';
import { DETAIL_LABELS } from '../land/facts-sections.js';

installGlobalErrorReporting();

const byId = (id) => document.getElementById(id);
const PARTS = [
    ['The land', [['OVERVIEW', 'Overview and details'], ['MAP', 'Boundary map'], ['SATELLITE', 'Satellite picture'], ['MEASUREMENTS', 'Measurements'], ['COORDINATES', 'Boundary coordinates']]],
    ['Around it', [['NEIGHBOURS', 'Neighbouring lands'], ['ACCESS', 'Roads and access'], ['SURROUNDINGS', 'Surroundings'], ['TERRAIN', 'Terrain'], ['ENVIRONMENT', 'Nature and water']]],
    ['Records', [['PLANS', 'Placed plans'], ['INSPECTIONS', 'Inspections'], ['HISTORY', 'Version history'], ['SOURCE', 'Source file'], ['METHOD', 'Method and limits']]],
];
const ORDER = ['OVERVIEW', 'MAP', 'SATELLITE', 'MEASUREMENTS', 'NEIGHBOURS', 'ACCESS', 'SURROUNDINGS', 'TERRAIN', 'ENVIRONMENT', 'PLANS', 'INSPECTIONS', 'HISTORY', 'COORDINATES', 'SOURCE', 'METHOD'];
const NAMES = Object.fromEntries(PARTS.flatMap(([, list]) => list));
const START = ['OVERVIEW', 'MAP', 'SATELLITE', 'MEASUREMENTS', 'COORDINATES', 'SOURCE', 'METHOD'];
const form = byId('form');
const paper = byId('paper');
let lands = [];
let land = null;
let data = new Map();     // what the parts show, asked once per land and distance
let run = 0;
let timer = 0;

start();

async function start() {
    paper.replaceChildren(loading('Loading your lands'));
    try {
        const [all, user] = await Promise.all([fetchAllLands(), currentUser()]);
        lands = all;
        if (!lands.length) {
            const box = el('div', 'panel empty');
            const a = el('a', 'btn btn-primary', 'Upload a file');
            a.href = 'files.html';
            box.append(el('h2', '', 'No land yet'), el('p', '', 'A report is made for one land. Upload a file with a polygon first.'), a);
            byId('designer').replaceWith(box);
            return;
        }
        buildForm(user);
    } catch (error) {
        paper.replaceChildren(failure('The report designer could not start.', error, start));
        return;
    }
    window.addEventListener('hashchange', route);
    route();
}

function buildForm(user) {
    const select = field({ name: 'land', label: 'Land', type: 'select', options: lands.map((l) => [l.id, `${l.name ?? 'Unnamed polygon'} (${displayFileName(l.fileName)})`]) });
    select.input.addEventListener('change', () => { window.location.hash = `land=${select.input.value}`; });
    form.append(select, field({ name: 'title', label: 'Title (optional)', maxlength: 150, placeholder: 'Land report and the name of the land' }), field({ name: 'preparedBy', label: 'Prepared by (optional)', value: user?.fullName ?? '', maxlength: 120 }));
    for (const [title, list] of PARTS) {
        const set = el('fieldset', 'report-parts');
        set.append(el('legend', '', title), ...list.map(([id, name]) => {
            const f = field({ name: id, label: name, type: 'switch', value: START.includes(id) });
            f.input.dataset.part = id;
            return f;
        }));
        form.append(set);
    }
    form.append(field({ name: 'radius', label: 'Distance around the land', type: 'select', value: 500, options: [[100, '100 m'], [250, '250 m'], [500, '500 m'], [1000, '1 km'], [2000, '2 km']], hint: 'For neighbours, roads and surroundings.' }),
        field({ name: 'notes', label: 'Notes (optional)', type: 'textarea', rows: 4, maxlength: 4000 }));
    const problem = notice('Choose at least one part.', 'is-error');
    problem.id = 'no-parts';
    problem.hidden = true;
    const make = el('button', 'btn btn-primary btn-lg', 'Save as PDF');
    make.type = 'submit';
    make.id = 'make';
    const more = el('div', 'button-row');
    more.id = 'downloads';
    form.append(problem, make, more);
    form.addEventListener('submit', (event) => { event.preventDefault(); savePdf(make); });
    form.addEventListener('input', () => { clearTimeout(timer); timer = setTimeout(draw, 200); });
}

const chosen = () => ORDER.filter((id) => form.elements[id].checked);
const radius = () => Number(form.elements.radius.value);

async function route() {
    const id = Number(new URLSearchParams(window.location.hash.slice(1)).get('land')) || lands[0].id;
    const mine = ++run;
    form.elements.land.value = id;
    paper.replaceChildren(loading('Loading the land'));
    byId('make').disabled = true;
    try {
        const [detail, geometry, rights] = await Promise.all([fetchLand(id), fetchLandGeometry(id), fetchRights(id)]);
        if (mine !== run) {
            return;
        }
        land = { id, detail, geometry: geometry.geometry, rights };
        data = new Map();
        byId('make').disabled = false;
        downloads();
        draw();
    } catch (error) {
        if (mine === run) {
            paper.replaceChildren(failure('The land could not be loaded.', error, route));
        }
    }
}

function downloads() {
    const ref = land.detail.reference;
    const box = byId('downloads');
    box.replaceChildren(el('strong', '', 'Other files'));
    for (const [text, file, name] of [['Points as CSV', 'boundary.csv', `${ref}-boundary.csv`], ['Current KML', 'download/updated-kml', `${ref}-updated.kml`], ['GeoJSON', 'download/geojson', `${ref}.geojson`]]) {
        box.append(button(text, 'btn btn-secondary btn-sm', null, (event) => saveFile(landFileUrl(land.id, file), name, event.currentTarget)));
    }
    if (land.rights.owner) {
        const a = el('a', 'btn btn-secondary btn-sm', 'Original KML');
        a.href = downloadUrl(land.detail.kml.fileId);
        a.setAttribute('download', '');
        box.append(a);
    }
    box.append(button('Print this page', 'btn btn-secondary btn-sm', null, () => window.print()));
}

function savePdf(trigger) {
    const sections = chosen();
    byId('no-parts').hidden = sections.length > 0;
    if (!sections.length) {
        return;
    }
    const text = (name) => form.elements[name].value.trim() || null;
    busy(trigger, async () => {
        await downloadBlob(landFileUrl(land.id, 'report'), `${land.detail.reference}-report.pdf`, { method: 'POST', headers: { 'Content-Type': 'application/json', Accept: '*/*' },
            body: JSON.stringify({ title: text('title'), preparedBy: text('preparedBy'), notes: text('notes'), sections, radius: radius() }) });
        byId('announcer').textContent = 'The PDF was made and is in your downloads.';
    }, { title: 'The report could not be created' });
}

// ---- Preview -------------------------------------------------------------------------------------------------------

function draw() {
    if (!land) {
        return;
    }
    const { detail } = land;
    const name = detail.edit.details.name ?? detail.kml.name;
    const title = form.elements.title.value.trim();
    const by = form.elements.preparedBy.value.trim();
    const notes = form.elements.notes.value.trim();
    const parts = chosen();
    byId('no-parts').hidden = parts.length > 0;
    const head = el('header');
    head.append(el('h2', '', title || `Land report: ${name ?? detail.reference}`), el('p', '', [detail.reference, title && name ? name : null, by ? `prepared by ${by}` : null, formatDate(new Date().toISOString(), { time: false })].filter(Boolean).join(', ')));
    paper.replaceChildren(head, el('p', 'paper-label', 'For information only. The measurements are calculated from map data. This is not an official survey document and does not prove a boundary or ownership.'));
    if (notes) {
        paper.append(part('Notes', el('p', 'paper-notes', notes)));
    }
    for (const id of parts) {
        const body = el('div');
        paper.append(part(id === 'NEIGHBOURS' ? `Neighbouring lands within ${formatMetres(radius())}` : NAMES[id], body));
        fill(id, body);
    }
}

function part(title, body) {
    const s = el('section');
    s.append(el('h3', '', title), body);
    return s;
}

const facts = (rows) => {
    const dl = el('dl');
    for (const [k, v] of rows) {
        const div = el('div');
        div.append(el('dt', '', k), el('dd', '', v));
        dl.append(div);
    }
    return dl;
};
const list = (items) => {
    const ul = el('ul');
    ul.append(...items.map((t) => el('li', '', t)));
    return ul;
};
const text = (t) => el('p', '', t);

function missing(what, tool) {
    const p = el('p', 'paper-missing', `${what} `);
    const a = el('a', '', 'Look it up now');
    a.href = `intel.html#land=${land.id}&tool=${tool}`;
    p.append(a);
    return p;
}

/** Data of a part is asked once; a part that fails says so without stopping the others. */
function once(key, load) {
    if (!data.has(key)) {
        data.set(key, load());
    }
    return data.get(key);
}

async function fill(id, box) {
    const { detail, geometry } = land;
    const { kml, measurements: m, edit } = detail;
    const r = radius();
    const picture = () => parcelPreview({ polygons: [geometry.type === 'Polygon' ? [geometry.coordinates] : geometry.coordinates] }, { width: 620, height: 300, fill: 0.62 });
    try {
        switch (id) {
            case 'OVERVIEW':
                box.append(facts([['Reference', `${detail.reference} (number of this application)`], ['Area, calculated', `${decimal(m.netArea.acres, 4)} acres, ${decimal(m.netArea.hectares, 4)} ha`], ['Perimeter, calculated', formatMetres(m.outerPerimeter)], ['Boundary points', integer(kml.pointCount)],
                    ['Centre, calculated', formatLatLng(m.centroidLatitude, m.centroidLongitude)], ...DETAIL_LABELS.filter(([k]) => edit.details[k]).map(([k, label]) => [label, String(edit.details[k])])]));
                break;
            case 'MAP':
                box.append(text('The boundary with numbered points on the OpenStreetMap map, with legend, north arrow, scale bar and coordinates. It is drawn when the PDF is made.'));
                break;
            case 'SATELLITE':
                box.append(picture(), text('The PDF adds a scale bar, a north arrow and the credit of the provider. The picture was taken some time ago.'));
                break;
            case 'MEASUREMENTS':
                box.append(facts([['Square metres', decimal(m.netArea.squareMetres)], ['Hectares', decimal(m.netArea.hectares, 4)], ['Acres', decimal(m.netArea.acres, 4)], ['Perches', decimal(m.netArea.perches)], ['Square feet', decimal(m.netArea.squareFeet, 1)],
                    ['Bounding box', `${formatMetres(m.width)} east to west, ${formatMetres(m.height)} north to south`]]));
                break;
            case 'COORDINATES': {
                const rings = await once('boundary', () => fetchBoundary(land.id));
                const points = rings.flatMap((ring) => ring.points);
                box.append(list(points.slice(0, 6).map((p) => `${p.number}: ${formatLatLng(p.latitude, p.longitude, 7)}, ${formatMetres(p.distanceToNext)} to the next point`)), ...(points.length > 6 ? [text(`and ${plural(points.length - 6, 'more point')} in the PDF.`)] : []));
                break;
            }
            case 'NEIGHBOURS': {
                const n = await once(`n${r}`, () => fetchNeighbours(land.id, r, 0.5));
                const say = { OVERLAPS: (x) => `overlaps by ${formatAcres(x.overlapArea)}`, ADJACENT: (x) => `shares ${formatMetres(x.sharedLength)} of boundary` };
                box.append(n.neighbours.length ? list(n.neighbours.slice(0, 8).map((x) => `${x.label}: ${(say[x.relation] ?? (() => `${formatMetres(x.distance)} away`))(x)}`)) : text('No other uploaded land lies within this distance.'), text('Only lands in this application that you may open are compared.'));
                break;
            }
            case 'ACCESS': {
                const a = await once(`a${r}`, () => fetchAccess(land.id, r));
                box.append(...(a.loaded ? [facts([['Nearest road', a.nearestRoad ? `${a.nearestRoad.name ?? 'Unnamed road'}, ${formatMetres(a.nearestRoad.distance)}` : 'None found'], ['Nearest major road', a.nearestMajorRoad ? `${a.nearestMajorRoad.name ?? 'Unnamed road'}, ${formatMetres(a.nearestMajorRoad.distance)}` : 'None found'], ['Road frontage', formatMetres(a.vehicleFrontage)]]), text('Closeness to a road does not mean a legal right of access.')]
                    : [missing('Roads at this distance were not looked up yet.', 'access')]));
                break;
            }
            case 'SURROUNDINGS': {
                const s = await once(`s${r}`, () => fetchSurroundings(land.id, r));
                box.append(s.loaded ? text(`${plural(s.features.length, 'mapped feature')} from OpenStreetMap, listed by kind in the PDF.`) : missing('The surroundings at this distance were not looked up yet.', 'access'));
                break;
            }
            case 'TERRAIN': {
                const { loaded, result } = await once('t', () => fetchTerrain(land.id));
                const s = result?.statistics ?? result;
                box.append(loaded && s?.min !== undefined ? facts([['Lowest', `${decimal(s.min, 1)} m`], ['Highest', `${decimal(s.max, 1)} m`], ['Average', `${decimal(s.mean, 1)} m`]]) : loaded ? text('Heights, slope and contour lines from the stored terrain model.') : missing('The terrain was not calculated yet.', 'terrain'));
                break;
            }
            case 'ENVIRONMENT': {
                const e = await once('e', () => fetchEnvironment(land.id));
                box.append(e.loaded ? text(`Protected areas, water, flood and land cover data, looked up on ${formatDate(e.retrievedAt, { time: false })}, each with its source and limits.`) : missing('The nature data sets were not looked up yet.', 'environment'));
                break;
            }
            case 'PLANS': {
                const plans = await once('p', () => fetchOverlays(land.id));
                box.append(plans.length ? list(plans.map((p) => `${p.title}, estimated position${p.rmsErrorM === null ? '' : `, average difference ${decimal(p.rmsErrorM, 2)} m`}`)) : text('No plan was placed on this land.'));
                break;
            }
            case 'INSPECTIONS': {
                const seen = await once('i', () => fetchInspections(land.id));
                box.append(seen.length ? list(seen.slice(0, 8).map((i) => `${formatDate(i.inspectedAt, { time: false })}: ${i.title}, ${i.createdByName}`)) : text('No inspections were recorded.'));
                break;
            }
            case 'HISTORY': {
                const h = await once('h', () => fetchLandHistory(land.id));
                box.append(h.versions.length ? list(h.versions.slice(0, 8).map((v) => `Version ${v.version}, ${formatDate(v.modifiedAt, { time: false })}: ${formatAcres(v.netArea.squareMetres)}`)) : text('The boundary is unchanged since the upload.'));
                break;
            }
            case 'SOURCE':
                box.append(facts([['File', displayFileName(kml.fileName)], ['Uploaded', formatDate(kml.uploadedAt)], ['SHA-256', kml.sha256]]));
                break;
            default:
                box.append(text('How areas and lengths are calculated on the WGS 84 ellipsoid, which outside data was used, and what the report cannot tell.'));
        }
    } catch (error) {
        console.warn(`The preview of ${id} failed.`, error);
        box.replaceChildren(text('This part could not be previewed. It may still be in the PDF.'));
    }
}
