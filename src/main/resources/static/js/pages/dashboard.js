/** The dashboard: totals, all parcels on one map beside the largest ones, recent changes. All from the server. */
import { fetchActivity, fetchFiles, fetchLand, fetchLands, fetchOutlines, fetchSettings, fetchStats } from '../core/api.js';
import { decimal, formatAcres, formatDate, formatLatLng, formatMetres, integer, landName, plural } from '../core/format.js';
import { arrive, countUp } from '../core/motion.js';
import { parcelPreview } from '../core/parcel-preview.js';
import { currentUser } from '../core/session.js';
import { button, describeError, displayFileName, el, icon, installGlobalErrorReporting } from '../core/ui.js';
import { countsText } from '../files/file-list.js';
import { createUploader } from '../files/uploader.js';
import { drawToScale } from '../land/to-scale.js';
import { createMiniMap, drawOutlines } from '../map/mini-map.js';

installGlobalErrorReporting();

const byId = (id) => document.getElementById(id);
const COMPARED = 8;
const RECENT = 4;
let miniMap = null;
let drawn = null;
let photoSize = null;

const greet = (user) => {
    const hour = new Date().getHours();
    const time = hour < 12 ? 'morning' : hour < 18 ? 'afternoon' : 'evening';
    byId('greeting').textContent = `Good ${time}, ${user.fullName.trim().split(/\s+/)[0]}`;
};
currentUser().then((user) => user && greet(user));

createUploader({
    buttons: [byId('upload-button'), byId('welcome-upload')], input: byId('file-input'), list: byId('uploads'), hints: [],
    announcer: byId('announcer'), overlay: byId('drop-overlay'),
}, { reveal: () => { byId('upload-panel').hidden = false; }, onFinished: (saved) => saved.length && load() });

load();

async function load() {
    byId('page-error').hidden = true;
    try {
        const [stats, files, lands, outlines, activity, settings] = await Promise.all([fetchStats(), fetchFiles(), fetchLands(), fetchOutlines(), fetchActivity(12), fetchSettings()]);
        byId('welcome').hidden = files.length > 0;
        byId('content').hidden = files.length === 0;
        if (files.length === 0) {
            return;
        }
        showTotals(stats, lands);
        showUploads(files, outlines);
        showOverview(lands, outlines, settings);
        showScale(lands, outlines);
        showActivity(activity);
        showResume(activity, lands, outlines);
        showSpotlight(activity, lands, outlines);
        arrive(document.querySelectorAll('.totals, .actions a, .spotlight, .to-scale, .dash-columns .panel'));
    } catch (error) {
        console.error('The dashboard could not be loaded.', error);
        const box = byId('page-error');
        box.replaceChildren(el('p', '', `The dashboard could not be loaded. ${describeError(error)}`), button('Try again', 'btn-secondary btn-sm mt-2', null, load));
        box.hidden = false;
    }
}

function showTotals(stats, lands) {
    const set = (id, count, href = null) => {
        const value = el(href ? 'a' : 'span');
        if (href) {
            value.href = href;
        }
        countUp(value, count, integer);
        byId(id).replaceChildren(value);
    };
    const filtered = (count, kind) => (count > 0 ? `files.html?with=${kind}` : null);
    set('sum-files', stats.fileCount, 'files.html');
    set('sum-lands', lands.length, lands.length ? 'land.html' : null);
    const area = formatAcres(lands.reduce((sum, land) => sum + land.netArea, 0)); // a measurement: shown at once
    byId('sum-area').textContent = area;
    byId('greeting-lead').textContent = lands.length
        ? `You have ${plural(lands.length, 'land record')} from ${plural(stats.fileCount, 'KML file')}, ${area} in all.`
        : `You have ${plural(stats.fileCount, 'KML file')}. None of them contains a polygon yet.`;
    set('sum-polygons', stats.polygonCount, filtered(stats.polygonCount, 'polygons'));
    set('sum-points', stats.pointCount, filtered(stats.pointCount, 'locations'));
    set('sum-lines', stats.lineCount, filtered(stats.lineCount, 'routes'));
}

/** The files uploaded last, newest first. */
function showUploads(files, outlines) {
    const recent = [...files].sort((a, b) => b.uploadedAt.localeCompare(a.uploadedAt)).slice(0, RECENT);
    byId('recent-uploads').replaceChildren(...recent.map((file) => {
        const own = outlines.filter((o) => o.fileId === file.id && o.coordinates).map((o) => o.coordinates);
        return previewLink(`map.html?file=${encodeURIComponent(file.id)}`, displayFileName(file.originalFileName), `${countsText(file)}, ${formatDate(file.uploadedAt, { time: false })}`,
            { polygons: own, bounds: file.bounds, iconName: own.length ? null : file.lineCount ? 'bi-bezier2' : 'bi-geo-alt-fill' });
    }));
}

function previewLink(href, title, note, preview) {
    const a = el('a');
    a.href = href;
    const words = el('span');
    words.append(el('strong', '', title), el('small', '', note));
    a.append(parcelPreview(preview), words);
    const li = el('li');
    li.append(a);
    return li;
}

function showOverview(lands, outlines, settings) {
    const names = new Map(lands.map((land) => [land.id, landName(land)]));
    miniMap?.map.remove();
    miniMap = createMiniMap(byId('overview-map'), { provider: settings.imagery });
    drawn = drawOutlines(miniMap.map, outlines, { nameOf: (o) => names.get(o.id) ?? o.reference, onPick: (o) => { window.location.href = `map.html#land=${o.id}`; } });
    if (drawn.bounds) {
        miniMap.map.fitBounds(drawn.bounds, { paddingTopLeft: [40, 40], paddingBottomRight: [40, window.innerWidth < 900 ? 40 : 150], maxZoom: 17, animate: false });
    }
    drawn.refresh();
}

/** The largest records next to each other, at one scale. */
function showScale(lands, outlines) {
    const shapes = new Map(outlines.filter((o) => o.coordinates).map((o) => [o.id, o.coordinates]));
    const largest = [...lands].sort((a, b) => b.netArea - a.netArea).filter((land) => shapes.has(land.id)).slice(0, COMPARED);
    byId('ranked-empty').hidden = largest.length > 0;
    drawToScale(byId('scale-row'), byId('scale-bar'), largest.map((land) => ({ href: `land.html#land=${land.id}`, name: landName(land), area: formatAcres(land.netArea), coordinates: shapes.get(land.id) })));
}

/** One land record up close: the one edited last, or else the largest. */
async function showSpotlight(activity, lands, outlines) {
    const edited = activity.find((a) => a.landId && lands.some((l) => l.id === a.landId));
    const summary = lands.find((l) => l.id === edited?.landId) ?? [...lands].sort((a, b) => b.netArea - a.netArea)[0];
    byId('spotlight').hidden = !summary;
    if (!summary) {
        return;
    }
    const outline = outlines.find((o) => o.id === summary.id);
    byId('spotlight-why').textContent = edited ? `Edited last, ${formatDate(edited.at, { time: false })}` : 'Your largest land record';
    byId('spotlight-name').textContent = landName(summary);
    byId('spotlight-area').textContent = formatAcres(summary.netArea);
    byId('spotlight-photo').href = byId('spotlight-map').href = `map.html#land=${summary.id}`;
    byId('spotlight-open').href = `land.html#land=${summary.id}`;
    const photo = byId('spotlight-photo');
    let width = 0;
    photoSize?.disconnect();
    photoSize = new ResizeObserver(() => requestAnimationFrame(() => {
        if (photo.clientWidth && photo.clientWidth !== width) {
            width = photo.clientWidth;
            photo.replaceChildren(parcelPreview({ polygons: outline?.coordinates ? [outline.coordinates] : [], bounds: summary.bounds }, { width, height: photo.clientHeight, fill: 0.74 }));
        }
    }));
    photoSize.observe(photo);
    const facts = (rows) => byId('spotlight-facts').replaceChildren(...rows.map(([label, value]) => {
        const row = el('div', 'measure');
        row.append(el('dt', '', label), el('dd', '', value));
        return row;
    }));
    facts([['Boundary points', integer(summary.pointCount)], ['KML file', displayFileName(summary.fileName)]]);
    try {
        const { measurements } = await fetchLand(summary.id);
        facts([['Hectares', decimal(measurements.netArea.hectares, 4)], ['Perimeter', formatMetres(measurements.outerPerimeter)],
            ['Boundary points', integer(summary.pointCount)], ['Centre', formatLatLng(measurements.centroidLatitude, measurements.centroidLongitude, 5)]]);
    } catch (error) {
        console.warn('The measurements of this land record could not be loaded.', error); // what is known already stays
    }
}

const CHANGES = {
    UPLOAD: ['bi-upload', 'Uploaded'], DETAILS: ['bi-pencil', 'Edited the details of'], GEOMETRY: ['bi-bounding-box-circles', 'Edited the boundary of'],
    DETAILS_AND_GEOMETRY: ['bi-bounding-box-circles', 'Edited the boundary and details of'], RESTORE: ['bi-arrow-counterclockwise', 'Restored'],
};

function showActivity(activity) {
    byId('activity-message').hidden = activity.length > 0;
    byId('activity-message').textContent = 'Nothing has happened yet.';
    byId('activity').replaceChildren(...activity.map((entry) => {
        const [iconName, verb] = CHANGES[entry.type] ?? ['bi-circle', 'Changed'];
        const li = el('li');
        const what = el('div', 'what');
        const link = el('a', '', entry.landId ? entry.landName ?? 'a land record' : displayFileName(entry.fileName));
        link.href = entry.landId ? `land.html#land=${entry.landId}&section=history` : `map.html?file=${encodeURIComponent(entry.fileId)}`;
        what.append(`${verb} `, link, entry.type === 'RESTORE' && entry.restoredFrom ? ` to version ${entry.restoredFrom}` : '');
        const time = el('time', '', formatDate(entry.at));
        time.dateTime = entry.at;
        li.append(icon(iconName), what, time);
        if (entry.landId && entry.description) {
            li.append(el('div', 'detail', entry.description));
        }
        return li;
    }));
}

/** The land records edited last, each once. */
function showResume(activity, lands, outlines) {
    const seen = new Set();
    const recent = activity.filter((a) => a.landId && !seen.has(a.landId) && seen.add(a.landId)).slice(0, RECENT);
    byId('resume-empty').hidden = recent.length > 0;
    byId('resume').replaceChildren(...recent.map((entry) => {
        const land = lands.find((l) => l.id === entry.landId);
        const outline = outlines.find((o) => o.id === entry.landId);
        return previewLink(`map.html#land=${entry.landId}`, land ? landName(land) : entry.landName, `Edited ${formatDate(entry.at, { time: false })}, version ${entry.version}`,
            { polygons: outline?.coordinates ? [outline.coordinates] : [], bounds: land?.bounds });
    }));
    const latest = recent.find((entry) => lands.some((l) => l.id === entry.landId)) ?? (lands.length ? { landId: [...lands].sort((a, b) => b.netArea - a.netArea)[0].id } : null);
    if (latest) {
        const name = landName(lands.find((l) => l.id === latest.landId));
        byId('edit-latest').href = `land-edit.html#land=${latest.landId}&mode=boundary`;
        byId('edit-latest').querySelector('strong').textContent = `Edit ${name}`;
    }
}
