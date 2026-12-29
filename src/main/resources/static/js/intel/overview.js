/** The measured facts of a land and its files. */
import { downloadUrl, landFileUrl } from '../core/api.js';
import { saveFile } from '../core/download.js';
import { decimal, formatDate, formatLatLng, formatMetres, integer } from '../core/format.js';
import { button, copyText, displayFileName, el, icon } from '../core/ui.js';
import { DETAIL_LABELS } from '../land/facts-sections.js';
import { rows, section, tiles, title } from './parts.js';

export function open(box, ctx) {
    const { id, detail, rights } = ctx;
    const { kml, measurements: m, edit } = detail;
    const name = edit?.details?.name ?? kml.name ?? `Unnamed polygon ${kml.featureIndex + 1}`;
    box.append(title(name, kml.description && !/<[a-z]/i.test(kml.description) ? kml.description.slice(0, 240) : null));
    box.append(section(['Area', 'calculated'], tiles([
        ['Acres', decimal(m.netArea.acres, 4)], ['Hectares', decimal(m.netArea.hectares, 4)], ['Perches', decimal(m.netArea.perches)],
        ['Square metres', decimal(m.netArea.squareMetres)], ['Square feet', decimal(m.netArea.squareFeet, 0)], ['Perimeter', formatMetres(m.outerPerimeter)]])));
    const centre = formatLatLng(m.centroidLatitude, m.centroidLongitude, 7);
    const copy = el('button', 'link-btn', 'Copy');
    copy.type = 'button';
    copy.addEventListener('click', () => copyText(centre, copy));
    const at = el('span', '', `${centre} `);
    at.append(copy);
    const altitude = kml.altitudeMin === null || kml.altitudeMin === undefined ? 'Not in the file'
        : kml.altitudeMin === kml.altitudeMax ? `${decimal(kml.altitudeMin, 1)} m at every point` : `${decimal(kml.altitudeMin, 1)} to ${decimal(kml.altitudeMax, 1)} m`;
    box.append(section(['Position and shape', 'calculated'], rows([
        ['Centre', at, 'latitude, longitude'],
        ['North', m.bounds.north.toFixed(7)], ['South', m.bounds.south.toFixed(7)], ['East', m.bounds.east.toFixed(7)], ['West', m.bounds.west.toFixed(7)],
        ['Bounding box', `${formatMetres(m.width)} by ${formatMetres(m.height)}`, 'east to west, north to south'],
        ['Boundary points', integer(kml.pointCount)], ['Separate parts', integer(kml.sectionCount)],
        ['Holes', kml.holeCount ? `${integer(kml.holeCount)}, ${decimal(m.holeArea.squareMetres)} m² left out` : 'None'],
        ['Altitude in the file', altitude],
        ['Boundary', edit?.geometryEdited ? `Edited, version ${edit.version}` : 'As in the uploaded file']])));
    const recorded = DETAIL_LABELS.filter(([key]) => key !== 'name' && edit?.details?.[key]).map(([key, label]) => [label, edit.details[key]]);
    box.append(section(['Recorded details', 'user'], recorded.length ? rows(recorded, 'facts') : el('p', '', 'No details have been recorded.')));
    for (const warning of detail.warnings) {
        box.append(el('div', 'notice is-warning mt-3', warning));
    }

    const links = el('div', 'tool-links');
    const link = (href, iconName, text) => {
        const a = el('a', '');
        a.href = href;
        a.append(icon(iconName), text);
        links.append(a);
    };
    link(`land.html#land=${id}&section=boundary`, 'bi-list-ol', 'Every boundary point');
    if (rights.canEdit) {
        link(`land-edit.html#land=${id}&mode=boundary`, 'bi-pencil', 'Edit the boundary');
    }
    link(`report.html#land=${id}`, 'bi-file-earmark-pdf', 'Design a report');
    link(`compare.html#land=${id}`, 'bi-layout-split', 'Compare satellite pictures');
    if (rights.owner) {
        link(downloadUrl(kml.fileId), 'bi-download', 'Original KML');
        links.lastElementChild.setAttribute('download', '');
    }
    box.append(section('Continue with', links));
    const files = el('div', 'button-row');
    const reference = detail.reference;
    for (const [text, file, saved] of [['CSV', 'boundary.csv', `${reference}-boundary.csv`], ['GeoJSON', 'download/geojson', `${reference}.geojson`], ['Updated KML', 'download/updated-kml', `${reference}-updated.kml`]]) {
        files.append(button(text, 'btn-secondary btn-sm', null, (e) => saveFile(landFileUrl(id, file), saved, e.currentTarget)));
    }
    box.append(section('Download', files));
    box.append(section('What these numbers are', el('p', '', `Every measurement is calculated from the coordinates in ${displayFileName(kml.fileName)}, on the WGS 84 ellipsoid, on ${formatDate(m.calculatedAt, { time: false })}. `
        + 'It is not an official survey measurement, and a KML polygon is not a registered legal boundary.')));
}
