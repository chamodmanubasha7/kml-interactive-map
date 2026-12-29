/** Overview, land measurements and KML information. */
import { downloadUrl } from '../core/api.js';
import { decimal, formatDate, formatLatLng, formatMetres, integer, M2_PER_ACRE } from '../core/format.js';
import { safeHtmlFragment } from '../core/safe-html.js';
import { copyText, displayFileName, el, formatSize } from '../core/ui.js';
import { absent, degrees, heading, panel, rows, table } from './parts.js';

export const DETAIL_LABELS = [
    ['name', 'Land name'], ['referenceNumber', 'Your reference'], ['description', 'Description'], ['category', 'Category'],
    ['location', 'Location'], ['address', 'Address'], ['status', 'Status'], ['notes', 'Notes'],
    ['surveyPlanReference', 'Survey plan reference'], ['surveyDate', 'Survey date'], ['identification', 'Land identification'],
    ['recordedOwnership', 'Recorded ownership'],
];

export function renderOverview(box, { detail }) {
    const { kml, measurements: m, edit } = detail;
    const copy = el('button', 'link-btn', 'Copy');
    copy.type = 'button';
    const centre = formatLatLng(m.centroidLatitude, m.centroidLongitude, 7);
    copy.addEventListener('click', () => copyText(centre, copy));
    const at = el('span');
    at.append(`${centre} `, copy);
    box.append(heading('Location and shape', 'calc'), panel(rows([
        ['Centre', at, 'latitude, longitude'],
        ['Width', formatMetres(m.width), 'east to west'],
        ['Height', formatMetres(m.height), 'north to south'],
        ['Shape', `${integer(kml.pointCount)} points${kml.sectionCount > 1 ? `, ${kml.sectionCount} separate parts` : ''}${kml.holeCount ? `, ${kml.holeCount} ${kml.holeCount === 1 ? 'hole' : 'holes'}` : ''}`],
        ['Boundary', edit?.geometryEdited ? `Edited, version ${edit.version}` : 'As in the KML file'],
    ])));

    const entered = edit?.edited ? DETAIL_LABELS.filter(([key]) => edit.details[key]).map(([key, label]) => [label, edit.details[key]])
        .concat((edit.details.attributes ?? []).map((a) => [a.name, a.value ?? ''])) : [];
    box.append(heading('Land details', 'user'));
    if (entered.length) {
        box.append(panel(rows(entered, 'facts')));
        box.append(el('p', 'mt-2', 'You recorded these details. They are not checked against an official register.'));
    } else {
        const p = el('p', '', 'No details recorded yet. ');
        const link = el('a', '', 'Add a name, address or reference');
        link.href = `land-edit.html#land=${detail.id}`;
        p.append(link);
        box.append(p);
    }
    box.append(heading('Where the values come from'), panel(rows([
        ['Calculated', 'Worked out by this site from the boundary coordinates.'],
        ['From KML', 'Copied unchanged from the file you uploaded.'],
        ['OpenStreetMap', 'Drawn by volunteers. It can be incomplete or out of date.'],
        ['Entered by you', 'Typed in under Edit land details.'],
    ], 'facts')));
    box.append(el('p', 'mt-3', 'All results come from map data. They do not replace a licensed survey, and a KML polygon is not a registered legal boundary. '
        + 'Owners, plan numbers, zoning and prices are not shown because none of these sources has them.'));
}

export function renderMeasurements(box, { detail }) {
    const { kml, measurements: m } = detail;
    const holes = kml.holeCount > 0;
    const { table: t, body } = table([['Unit'], [holes ? 'Net area' : 'Area', true], ...(holes ? [['Outer boundary', true], ['Holes', true]] : [])]);
    for (const [label, key, digits] of [['Acres', 'acres', 4], ['Hectares', 'hectares', 4], ['Perches', 'perches', 2], ['Square metres', 'squareMetres', 2],
        ['Square kilometres', 'squareKilometres', 6], ['Square feet', 'squareFeet', 1]]) {
        const tr = el('tr');
        const th = el('th', '', label);
        th.scope = 'row';
        tr.append(th, el('td', 'n', decimal(m.netArea[key], digits)));
        if (holes) {
            tr.append(el('td', 'n', decimal(m.outerArea[key], digits)), el('td', 'n', decimal(m.holeArea[key], digits)));
        }
        body.append(tr);
    }
    box.append(heading('Area', 'calc'), panel(t));
    box.append(heading('Boundary length', 'calc'), panel(rows([
        ['Perimeter', formatMetres(m.outerPerimeter)],
        holes ? ['Around the holes', formatMetres(m.holePerimeter)] : null,
        holes ? ['Total', formatMetres(m.totalBoundaryLength)] : null,
    ])));
    if (detail.parts.length > 1) {
        const parts = table([['Part'], ['Boundary'], ['Points', true], ['Area, m²', true], ['Length, m', true]]);
        for (const p of detail.parts) {
            const tr = el('tr');
            tr.append(el('td', '', String(p.section)), el('td', '', p.ring === 0 ? 'Outer' : `Hole ${p.ring}`), el('td', 'n', integer(p.pointCount)),
                el('td', 'n', decimal(p.area)), el('td', 'n', decimal(p.perimeter)));
            parts.body.append(tr);
        }
        const scroll = el('div', 'table-scroll');
        scroll.append(parts.table);
        box.append(heading('Each part', 'calc'), panel(scroll));
    }
    box.append(heading('Extent', 'calc'), panel(rows([
        ['North', degrees(m.bounds.north), 'latitude'], ['South', degrees(m.bounds.south), 'latitude'],
        ['East', degrees(m.bounds.east), 'longitude'], ['West', degrees(m.bounds.west), 'longitude'],
    ])));
    box.append(heading('How it is measured'), el('p', '', `The area is horizontal, on the WGS 84 ellipsoid, inside the shortest lines between the boundary points. `
        + `Holes are subtracted and slopes are not included. 1 acre is ${M2_PER_ACRE.toLocaleString('en-US', { maximumFractionDigits: 4 })} m² or 160 perches, and 1 hectare is 10,000 m². `
        + `The result is only as accurate as the coordinates.`), el('p', '', `Calculated ${formatDate(m.calculatedAt)}.`));
}

export function renderKml(box, { detail }) {
    const { kml } = detail;
    const link = el('a', '', displayFileName(kml.fileName));
    link.href = downloadUrl(kml.fileId);
    link.setAttribute('download', '');
    const altitude = kml.altitudeMin === null || kml.altitudeMin === undefined ? absent('Not in the file')
        : kml.altitudeMin === kml.altitudeMax ? `${decimal(kml.altitudeMin, 1)} m at every point` : `${decimal(kml.altitudeMin, 1)} to ${decimal(kml.altitudeMax, 1)} m`;
    box.append(heading('File', 'kml'), panel(rows([
        ['File', link], ['Uploaded', formatDate(kml.uploadedAt)], ['Size', formatSize(kml.fileSizeBytes)],
        ['Document name', kml.documentName ?? absent('Not in the file')],
        ['Placemarks in the file', integer(kml.fileFeatureCount)], ['This land record', `Placemark ${integer(kml.featureIndex + 1)}`],
    ], 'facts')));
    box.append(heading('Placemark', 'kml'), panel(rows([
        ['Name', kml.name ?? absent('Not in the file')], kml.propertyName ? ['Property name', kml.propertyName] : null,
        ['Geometry', kml.geometryType], ['Altitude', altitude],
    ], 'facts')));
    if (kml.description) {
        const text = el('div', 'kml-description panel p-3');
        if (/<[a-z][\s\S]*>/i.test(kml.description)) {
            text.append(safeHtmlFragment(kml.description));
        } else {
            text.textContent = kml.description;
        }
        box.append(heading('Description', 'kml'), text);
    }
    const attributes = Object.entries(kml.attributes ?? {});
    box.append(heading('Attributes', 'kml'));
    box.append(attributes.length ? panel(rows(attributes, 'facts')) : el('p', '', 'This placemark has no extra attributes (ExtendedData).'));
    if (detail.edit?.edited) {
        box.append(el('p', 'mt-3', 'Your edits are stored separately. The original file is never changed.'));
    }
}
