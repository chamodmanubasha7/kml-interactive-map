/** Protected areas, land cover, floods, water and wetlands from named external sources. Nothing is rated here. */
import { barList } from '../core/charts.js';
import { failure, loading, notice } from '../core/forms.js';
import { formatDate } from '../core/format.js';
import { fetchEnvironment, lookUpEnvironment } from '../core/platform.js';
import { el } from '../core/ui.js';
import { item, away, percent, rows, section, title } from './parts.js';

const ICON = { FOUND: 'bi-info-circle', NONE: 'bi-dash-circle', NOT_COVERED: 'bi-slash-circle', UNAVAILABLE: 'bi-cloud-slash', DISABLED: 'bi-toggle-off' };
const STATUS = { FOUND: 'Recorded here', NONE: 'Nothing recorded here', NOT_COVERED: 'This source does not cover the area', UNAVAILABLE: 'The source did not answer', DISABLED: 'Switched off on this server' };

export function open(box, ctx) {
    const result = el('div');
    box.append(title('Nature and environment', 'What public data sets record at this place. This is no official decision about the land.'), result);
    load();

    async function load(refresh = false) {
        result.replaceChildren(loading(refresh ? 'Asking the data providers' : 'Reading the stored result'));
        ctx.layer.clearLayers();
        try {
            const answer = refresh ? await lookUpEnvironment(ctx.id) : await fetchEnvironment(ctx.id);
            if (!ctx.isOpen()) {
                return;
            }
            if (answer.loaded) {
                show(answer);
            } else {
                result.replaceChildren(section('Not looked up yet', el('p', '', 'The land\'s position is sent to the providers of these data sets: UNEP-WCMC, Impact Observatory and Esri, the Joint Research Centre of the European Commission, and WRI. The answers are stored with the land.'),
                    ctx.button('Look up the data sets', 'btn-primary', null, () => load(true))));
            }
        } catch (error) {
            if (ctx.isOpen()) {
                result.replaceChildren(failure('The data sets could not be read.', error, () => load(refresh)));
            }
        }
    }

    function show({ outdated, retrievedAt, result: { sections } }) {
        result.replaceChildren();
        if (outdated) {
            result.append(notice('The boundary has changed since this was looked up.', 'is-warning'));
        }
        for (const s of sections) {
            const state = el('p', `env-state is-${s.status.toLowerCase()}`);
            state.append(Object.assign(el('i', `bi ${ICON[s.status]}`), { ariaHidden: 'true' }), STATUS[s.status]);
            const more = el('details', 'fold');
            const link = el('a', '', s.source);
            link.href = s.sourceUrl;
            link.target = '_blank';
            link.rel = 'noopener noreferrer';
            more.append(el('summary', '', 'Source and limits'), rows([['Source', link], ['Data from', s.dataDate], ['Licence', s.licence], ['Limits', s.limits]], 'facts'));
            result.append(section([s.title, 'external'], state, el('p', '', s.summary), details(s), more));
        }
        result.append(section('Looked up', el('p', '', formatDate(retrievedAt)), ctx.button('Look up again', 'btn-secondary btn-sm', null, () => load(true))));
    }

    function details(s) {
        if (!s.data) {
            return null;
        }
        if (s.id === 'landcover') {
            const years = [...s.data].sort((a, b) => b.year - a.year);
            const chart = el('div');
            const draw = (year) => chart.replaceChildren(barList(years.find((y) => y.year === year).classes.map((c) => ({ name: c.name, value: c.share, text: percent(c.share) })), { label: `Land cover in ${year}` }));
            const select = el('select', 'form-select form-select-sm');
            select.setAttribute('aria-label', 'Year of the land cover');
            select.append(...years.map((y) => new Option(String(y.year), y.year)));
            select.addEventListener('change', () => draw(Number(select.value)));
            draw(years[0].year);
            const wrap = el('div', 'stack');
            wrap.append(select, chart);
            return wrap;
        }
        if (s.id === 'protected' || s.id === 'wetlands') {
            const list = el('div', 'items');
            list.append(...s.data.map((a) => {
                const name = a.name ?? a.type;
                const shape = ctx.show(a.geometry, { colour: s.id === 'protected' ? '#b8741a' : '#3f6fa8', weight: 2, fill: 0.15, tip: name });
                return item({ title: name, detail: s.id === 'protected' ? [a.designation, a.year, a.authority].filter(Boolean).join(', ') : `Class ${a.code}`,
                    value: a.coveredShare > 0 ? `${percent(a.coveredShare)} of the land` : away(a.distance), mark: s.id === 'protected' ? '#b8741a' : '#3f6fa8',
                    onClick: shape && (() => { ctx.lowerSheet(); ctx.fit(shape.getBounds()); }) });
            }));
            return list;
        }
        return null;
    }
}
