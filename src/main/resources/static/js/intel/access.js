/** Roads, access and what lies around the land, from OpenStreetMap. */
import { lookUpSurroundings } from '../core/api.js';
import { busy, choices, failure, loading } from '../core/forms.js';
import { formatDate, formatMetres } from '../core/format.js';
import { fetchAccess } from '../core/platform.js';
import { el } from '../core/ui.js';
import { away, item, notes, percent, rows, section, tiles, title } from './parts.js';

const RADII = [[100, '100 m'], [250, '250 m'], [500, '500 m'], [1000, '1 km'], [2000, '2 km']];
let radius = 250;

export function open(box, ctx) {
    const result = el('div');
    box.append(title('Roads and surroundings', 'Roads, frontage and places near the land, as volunteers have drawn them in OpenStreetMap.'),
        section('Look within', choices('Distance', RADII, radius, (v) => { radius = v; load(); })), result);
    load();

    async function load(refresh = false) {
        result.replaceChildren(loading('Reading the map data'));
        ctx.layer.clearLayers();
        try {
            let answer = await fetchAccess(ctx.id, radius);
            if (!answer.loaded || refresh) {
                if (!refresh) {
                    if (ctx.isOpen()) {
                        offer();
                    }
                    return;
                }
                await lookUpSurroundings(ctx.id, radius, { refresh: answer.loaded });
                answer = await fetchAccess(ctx.id, radius);
            }
            if (ctx.isOpen()) {
                show(answer);
            }
        } catch (error) {
            if (ctx.isOpen()) {
                result.replaceChildren(failure('The surroundings could not be read.', error, () => load(refresh)));
            }
        }
    }

    function offer() {
        const go = ctx.button('Look up OpenStreetMap', 'btn-primary', null, () => load(true));
        result.replaceChildren(section('Not looked up yet', el('p', '', 'The land\'s position is sent to the OpenStreetMap search service (Overpass) once. The answer is then stored here.'), go));
    }

    function show(a) {
        const vehicle = a.roads.filter((r) => r.kind !== 'FOOT');
        for (const road of a.roads) {
            ctx.show(road.frontageLine, { colour: '#f2b84b', weight: 6, tip: `${road.name ?? road.highway}: ${formatMetres(road.frontage)} of the boundary` });
        }
        a.candidates.forEach((c, i) => ctx.show({ type: 'Point', coordinates: [c.longitude, c.latitude] },
            { colour: '#234b36', casing: false, tip: `Possible access ${i + 1}: ${c.road ?? c.highway}${c.restriction ? `, marked "${c.restriction}"` : ''}` }));
        result.replaceChildren(section(['Road frontage', 'calculated'], tiles([
            ['Boundary at a road', formatMetres(a.vehicleFrontage)], ['Share of the boundary', percent(a.frontageShare)],
            ['Nearest road', a.nearestRoad ? `${a.nearestRoad.name ?? a.nearestRoad.highway}, ${away(a.nearestRoad.distance, a.nearestRoad.direction)}` : 'None found', true],
            ['Nearest major road', a.nearestMajorRoad ? `${a.nearestMajorRoad.name ?? a.nearestMajorRoad.highway}, ${away(a.nearestMajorRoad.distance, a.nearestMajorRoad.direction)}` : `None within ${formatMetres(a.radius)}`, true]])));
        const spots = el('div', 'items');
        spots.append(...a.candidates.map((c, i) => item({ title: `Place ${i + 1}: ${c.road ?? `unnamed ${c.highway}`}`, detail: c.restriction ? `Marked "${c.restriction}" in OpenStreetMap` : c.highway,
            value: c.distance < 0.05 ? 'at the road' : formatMetres(c.distance), mark: '#234b36', onClick: () => { ctx.lowerSheet(); ctx.map.setView([c.latitude, c.longitude], 19); } })));
        result.append(section(['Possible access points', 'calculated'], a.candidates.length ? spots : el('p', '', 'No road for vehicles touches the boundary within a few metres.')));
        const roads = el('div', 'items');
        const LISTED = 12;
        roads.append(...a.roads.slice(0, LISTED).map((r) => item({ title: r.name ?? `Unnamed ${r.highway}`, detail: `${{ MAJOR: 'Major road', LOCAL: 'Local road', FOOT: 'Path' }[r.kind]}${r.surface ? `, ${r.surface}` : ''}${r.restriction ? `, ${r.restriction}` : ''}${r.crosses ? ', crosses the boundary' : ''}`,
            value: r.frontage ? `${formatMetres(r.frontage)} at the boundary` : away(r.distance, r.direction) })));
        result.append(section([`Roads and paths (${a.roads.length})`, 'external', 'OpenStreetMap'], a.roads.length ? roads : el('p', '', 'None drawn here.'),
            a.roads.length > LISTED ? el('p', 'muted', `The nearest ${LISTED} are listed; ${vehicle.length} of all are for vehicles.`) : null));
        for (const group of a.surroundings) {
            const list = el('div', 'items');
            list.append(...group.places.map((p) => item({ title: p.name ?? p.kind, detail: p.name ? p.kind : 'No name in OpenStreetMap', value: away(p.distance, p.direction),
                onClick: () => { ctx.lowerSheet(); mark(p); } })));
            const fold = el('details', 'fold');
            const head = el('summary', '', group.label);
            head.append(el('span', 'count', String(group.found)));
            fold.append(head, list);
            result.append(fold);
        }
        const again = ctx.button('Look up again', 'btn-secondary btn-sm', null, () => busy(again, () => load(true)));
        const s = a.source;
        result.append(section('Source', rows([['Provider', s.name], ['Map data from', formatDate(s.dataDate)], ['Looked up', formatDate(s.retrievedAt)], ['Licence', s.licence]], 'facts'), again));
        result.append(notes(a.notes));
    }

    let spot = null;
    function mark(p) {
        spot?.remove();
        spot = ctx.show({ type: 'Point', coordinates: [p.longitude, p.latitude] }, { colour: '#3f6fa8', casing: false, tip: p.name ?? p.kind });
        ctx.fit(window.L.latLngBounds([[p.latitude, p.longitude]]).extend([ctx.detail.measurements.centroidLatitude, ctx.detail.measurements.centroidLongitude]), { maxZoom: 18 });
    }
}
