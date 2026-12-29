/**
 * Files that are not KML: the server reads them once without saving, the person sees what it found and what it
 * cannot keep, and only then the file is converted and saved. The uploaded file itself is kept unchanged.
 */
import { field, notice, openForm } from '../core/forms.js';
import { plural } from '../core/format.js';
import { importFile } from '../core/platform.js';
import { displayFileName, el } from '../core/ui.js';

export const IMPORT_FORMATS = Object.freeze({ kmz: 'KMZ', geojson: 'GeoJSON', json: 'GeoJSON', gpx: 'GPX', csv: 'CSV', zip: 'Shapefile', gpkg: 'GeoPackage' });
export const ACCEPT = '.kml,.kmz,.geojson,.json,.gpx,.csv,.zip,.gpkg,application/vnd.google-earth.kml+xml';
export const extensionOf = (name) => /\.([a-z0-9]+)$/i.exec(name)?.[1].toLowerCase() ?? '';

/** @returns the saved file (with the notes of the conversion), or null when the person stopped */
export async function importWithDialog(file) {
    const name = displayFileName(file.name);
    let epsg = null;
    let report;
    try {
        ({ report } = await importFile(file, { trial: true }));
    } catch (error) {
        if (error.code !== 'CRS_UNKNOWN') {
            throw error;
        }
        const answer = await openForm({ title: `Coordinate system of ${name}`, submit: 'Check the file', text: [error.message, 'The person or office that made the file knows the number. A wrong one puts the land in the wrong place.'],
            fields: [{ name: 'epsg', label: 'EPSG number', inputmode: 'numeric', required: true, pattern: '[0-9]{4,5}', maxlength: 5, hint: 'For example 4326 (GPS coordinates), 5235 (SLD99, Sri Lanka) or 32644 (UTM zone 44 north).' }],
            onSubmit: async (values) => ({ epsg: values.epsg, ...(await importFile(file, { epsg: values.epsg, trial: true })) }) });
        if (!answer) {
            return null;
        }
        ({ epsg, report } = answer);
    }
    const facts = el('dl', 'measures');
    for (const [k, v] of [['Format', IMPORT_FORMATS[extensionOf(file.name)] ?? report.format], ['Coordinate system', report.coordinateSystem], ['Areas, each becomes a land', String(report.areas)], ['Lines', String(report.lines)], ['Points', String(report.points)]]) {
        const row = el('div', 'measure');
        row.append(el('dt', '', k), el('dd', '', v));
        facts.append(row);
    }
    const lists = [];
    const list = (title, items, kind) => {
        if (items?.length) {
            const ul = el('ul', 'mb-0');
            ul.append(...items.map((t) => el('li', '', t)));
            const box = notice(el('strong', '', title), kind);
            box.append(ul);
            lists.push(box);
        }
    };
    list('Not taken over', report.unsupported, 'is-warning');
    list('Good to know', report.notes, '');
    const close = report.lines > 0 && ['gpx', 'csv', 'geojson', 'json', 'kmz'].includes(extensionOf(file.name));
    const answer = await openForm({ title: `Import ${name}`, submit: `Import ${plural(report.features, 'object')}`, text: [facts, ...lists, 'It is converted to KML. The file you chose is kept unchanged beside it.'],
        fields: close ? [field({ name: 'closeTracks', label: 'Make areas from lines that end where they began', type: 'switch' })] : [],
        onSubmit: ({ closeTracks = false }) => importFile(file, { epsg, closeTracks }) });
    if (!answer) {
        return null;
    }
    return { ...answer.file, warnings: [...new Set([...(answer.file.warnings ?? []), ...(answer.report?.unsupported ?? [])])] };
}
