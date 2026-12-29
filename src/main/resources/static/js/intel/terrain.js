/** Heights, slopes, contour lines and a profile along a drawn line. */
import { barList, profileChart } from '../core/charts.js';
import { busy, choices, failure, loading, notice } from '../core/forms.js';
import { decimal, formatDate, formatMetres } from '../core/format.js';
import { analyseTerrain, fetchProfile, fetchTerrain } from '../core/platform.js';
import { el } from '../core/ui.js';
import { draw, lineString } from '../map/draw.js';
import { direction, notes, percent, section, tiles, title } from './parts.js';

export function open(box, ctx) {
    const result = el('div');
    box.append(title('Terrain', 'Heights above sea level and slopes from a worldwide elevation model.'), result);
    load();

    async function load(refresh = false) {
        result.replaceChildren(loading(refresh ? 'Reading heights and calculating slopes' : 'Reading the stored result'));
        try {
            const answer = refresh ? await analyseTerrain(ctx.id) : await fetchTerrain(ctx.id);
            if (!ctx.isOpen()) {
                return;
            }
            if (answer.loaded) {
                show(answer);
            } else {
                result.replaceChildren(section('Not calculated yet', el('p', '', 'Height tiles for this area are read from the public Terrain Tiles data set. The result is stored with the land.'),
                    ctx.button('Calculate the terrain', 'btn-primary', null, () => load(true))));
            }
        } catch (error) {
            if (ctx.isOpen()) {
                result.replaceChildren(failure('The terrain could not be read.', error, () => load(refresh)));
            }
        }
    }

    function show({ outdated, retrievedAt, result: t }) {
        const contours = window.L.featureGroup();
        const drawContours = () => {
            contours.clearLayers();
            const every = Math.max(1, Math.round(t.contours.length / 8));
            t.contours.forEach((c, i) => {
                window.L.geoJSON(c.geometry, { pane: 'landPane', interactive: false, style: { color: '#1d1d1f', weight: 3, opacity: 0.35 } }).addTo(contours);
                window.L.geoJSON(c.geometry, { pane: 'landPane', style: { color: '#f2b84b', weight: 1.75 } }).bindTooltip(`${c.elevation} m`, { sticky: true, permanent: false }).addTo(contours);
                if (i % every === 0) {
                    const line = c.geometry.coordinates.reduce((a, b) => (b.length > a.length ? b : a));
                    const [lng, lat] = line[Math.floor(line.length / 2)];
                    window.L.marker([lat, lng], { interactive: false, keyboard: false, pane: 'landLabelPane', icon: window.L.divIcon({ className: 'app-side-label', html: `<span>${Number(c.elevation)} m</span>`, iconSize: null }) }).addTo(contours);
                }
            });
        };
        drawContours();
        contours.addTo(ctx.layer);
        for (const [p, text] of [[t.lowest, `Lowest, ${decimal(t.minimum, 1)} m`], [t.highest, `Highest, ${decimal(t.maximum, 1)} m`]]) {
            ctx.show({ type: 'Point', coordinates: [p.longitude, p.latitude] }, { colour: text.startsWith('L') ? '#3f6fa8' : '#a63d2f', casing: false, tip: text });
        }
        result.replaceChildren();
        if (outdated) {
            result.append(notice('The boundary has changed since this was calculated.', 'is-warning'));
        }
        result.append(section(['Heights', 'calculated'], tiles([['Lowest', `${decimal(t.minimum, 1)} m`], ['Highest', `${decimal(t.maximum, 1)} m`], ['Average', `${decimal(t.average, 1)} m`],
            ['Difference', `${decimal(t.maximum - t.minimum, 1)} m`], ['Average slope', `${decimal(t.averageSlope, 1)}°`], ['Steepest', `${decimal(t.maximumSlope, 1)}°`],
            ['Faces mostly', t.facing ? direction(t.facing) : 'No direction, nearly flat', true]])));
        const classes = t.slopeClasses.filter((c) => c.share > 0);
        result.append(section(['Slope', 'calculated'], barList(classes.map((c) => ({ name: c.to === null || c.to === undefined ? `Over ${c.from}°` : `${c.from}° to ${c.to}°`, value: c.share, text: percent(c.share) })), { label: 'Share of the land by slope' })));
        result.append(section(['Contour lines', 'calculated'], el('p', '', t.contours.length ? `One line every ${t.contourInterval} m of height, shown on the map.` : 'The land is too flat for contour lines.'),
            t.contours.length ? choices('Contour lines', [['on', 'Shown'], ['off', 'Hidden']], 'on', (v) => (v === 'on' ? contours.addTo(ctx.layer) : contours.remove())) : null));

        const profile = el('div');
        const start = ctx.button('Draw a line on the map', 'btn-primary btn-sm', 'bi-graph-up', async () => {
            ctx.lowerSheet();
            const points = await draw(ctx.map, 'line', { text: 'Click along the way you want to see' });
            ctx.raiseSheet();
            if (points && ctx.isOpen()) {
                await busy(start, () => showProfile(profile, lineString(points)), { title: 'The profile could not be calculated' });
            }
        });
        result.append(section(['Height profile', 'calculated'], el('p', '', 'Draw a line to see how the ground rises and falls along it.'), start, profile));
        const again = ctx.button('Calculate again', 'btn-secondary btn-sm', null, () => load(true));
        result.append(section('Source', el('p', '', `Terrain Tiles on AWS (${t.sources.join(', ')}), read ${formatDate(retrievedAt)}, one height every ${decimal(t.cellSize, 1)} m on the ground.`), again), notes(t.notes));
    }

    let shown = [];
    async function showProfile(target, line) {
        const p = await fetchProfile(ctx.id, line);
        if (!ctx.isOpen()) {
            return;
        }
        shown.forEach((l) => l.remove());
        const path = ctx.show(line, { colour: '#1d1d1f', weight: 3, fill: 0 });
        const dot = window.L.circleMarker([0, 0], { pane: 'landLabelPane', radius: 7, color: '#ffffff', weight: 3, fillColor: '#2f7d4f', fillOpacity: 1, interactive: false });
        shown = [path, dot];
        target.replaceChildren(profileChart(p.points, { format: formatMetres, onHover: (at) => (at ? dot.setLatLng([at.latitude, at.longitude]).addTo(ctx.layer) : dot.remove()) }),
            tiles([['Length', formatMetres(p.length)], ['Up and down', `${decimal(p.climb, 1)} m up, ${decimal(p.descent, 1)} m down`]]));
    }
}
