/**
 * What OpenStreetMap has around the land: stored answers are shown at once; a distance that was never read
 * is looked up only when the person asks for it, because the land's location is sent to the Overpass service.
 */
import { fetchSurroundings, lookUpSurroundings } from '../core/api.js';
import { formatDate, formatMetres, integer } from '../core/format.js';
import { button, describeError, el, icon } from '../core/ui.js';
import { CATEGORY_COLORS, relationText } from '../map/land-overlay.js';
import { heading, panel, rows } from './parts.js';

const RADII = [100, 250, 500, 1000, 2000];
const LISTED = 60;
const label = (r) => (r >= 1000 ? `${r / 1000} km` : `${r} m`);

export function createSurroundingsSection(box, { id, overlay }) {
    const answers = new Map();
    const hidden = new Set(['BUILDING']);
    let radius = 250;
    let loading = false;
    let failure = null;

    const ready = fetchSurroundings(id, radius).then(async (answer) => {
        if (!answer.loaded && answer.availableRadii.length) {
            radius = answer.availableRadii[answer.availableRadii.length - 1];
            answer = await fetchSurroundings(id, radius);
        }
        if (answer.loaded) {
            answers.set(radius, answer);
        }
    }).catch((error) => console.warn('The stored surroundings could not be read.', error)).finally(render);

    async function choose(next) {
        radius = next;
        failure = null;
        if (!answers.has(next)) {
            const stored = await fetchSurroundings(id, next).catch(() => null);
            if (stored?.loaded) {
                answers.set(next, stored);
            }
        }
        if (radius === next) {
            render();
        }
    }

    async function lookUp(refresh = false) {
        if (loading) {
            return;
        }
        const wanted = radius;
        loading = true;
        failure = null;
        render();
        try {
            answers.set(wanted, await lookUpSurroundings(id, wanted, { refresh }));
        } catch (error) {
            failure = error;
        }
        loading = false;
        render();
    }

    function render() {
        const focused = box.contains(document.activeElement) ? document.activeElement.dataset.focus : null;
        box.replaceChildren();
        const bar = el('div', 'toolbar');
        const group = el('div', 'segments');
        group.setAttribute('role', 'group');
        group.setAttribute('aria-label', 'Distance from the boundary');
        for (const r of RADII) {
            const b = el('button', 'segment', label(r));
            b.type = 'button';
            b.dataset.focus = `r${r}`;
            b.disabled = loading;
            b.setAttribute('aria-pressed', String(r === radius));
            b.addEventListener('click', () => choose(r));
            group.append(b);
        }
        bar.append(heading('Within', 'osm'), group);
        box.append(bar);
        const answer = answers.get(radius);
        overlay.setSurroundings(answer?.features ?? [], new Set(Object.keys(CATEGORY_COLORS).filter((c) => !hidden.has(c))), 'Source: OpenStreetMap contributors');
        if (loading) {
            const wait = el('div', 'loading-line');
            wait.setAttribute('role', 'status');
            const spinner = el('span', 'spinner-border spinner-border-sm');
            spinner.setAttribute('aria-hidden', 'true');
            wait.append(spinner, 'Reading OpenStreetMap. This can take up to a minute when its servers are busy.');
            box.append(wait);
        } else if (failure) {
            const problem = el('div', 'notice is-error');
            problem.setAttribute('role', 'alert');
            problem.append(el('p', '', `The surroundings could not be read. ${describeError(failure)}`), button('Try again', 'btn-secondary btn-sm mt-2', null, () => lookUp()));
            box.append(problem);
        } else if (!answer) {
            const ask = el('div', 'panel empty');
            const go = button(`Look up ${label(radius)} around this land`, 'btn-primary', null, () => lookUp());
            go.dataset.focus = 'lookup';
            ask.append(el('h3', '', 'Not looked up yet'), el('p', '', 'Roads, buildings, water, forests and landmarks come from OpenStreetMap. The position of the land is sent to its Overpass service, and the answer is stored here.'), go);
            box.append(ask);
        } else {
            renderAnswer(answer);
        }
        if (focused) {
            box.querySelector(`[data-focus="${focused}"]`)?.focus();
        }
    }

    function renderAnswer(answer) {
        if (answer.source.incomplete) {
            box.append(el('div', 'notice is-warning mb-3', 'There are more mapped features here than can be read at once, so these counts are too low. Choose a shorter distance.'));
        }
        const list = panel();
        const mapped = answer.categories.filter((c) => c.found > 0);
        for (const c of mapped) {
            const features = answer.features.filter((f) => f.category === c.id);
            const wrap = el('details', 'category');
            const summary = el('summary');
            const check = el('input', 'form-check-input');
            check.type = 'checkbox';
            check.checked = !hidden.has(c.id);
            check.setAttribute('aria-label', `Show ${c.label.toLowerCase()} on the map`);
            check.addEventListener('click', (event) => event.stopPropagation());
            check.addEventListener('change', () => {
                hidden[check.checked ? 'delete' : 'add'](c.id);
                overlay.setCategoryVisible(c.id, check.checked);
            });
            const swatch = el('span', 'category-swatch');
            swatch.style.background = CATEGORY_COLORS[c.id];
            const nearest = features[0];
            summary.append(check, swatch, el('span', 'category-label', `${c.label} (${integer(c.found)})`),
                el('span', 'category-nearest', nearest ? (nearest.relation === 'NEARBY' ? `nearest ${formatMetres(nearest.distance)}` : 'at the land') : ''), icon('bi-chevron-right'));
            const ul = el('ul', 'feature-list');
            for (const f of features.slice(0, LISTED)) {
                const b = el('button');
                b.type = 'button';
                b.append(el('span', '', f.name ?? f.kind), el('span', '', f.relation === 'NEARBY' ? `${formatMetres(f.distance)} ${f.direction ?? ''}` : relationText(f)));
                b.addEventListener('click', () => {
                    check.checked = true;
                    hidden.delete(c.id);
                    overlay.focusFeature(f);
                });
                const li = el('li');
                li.append(b);
                ul.append(li);
            }
            wrap.append(summary, ul);
            if (c.found > LISTED) {
                wrap.append(el('p', 'px-4', `The nearest ${Math.min(LISTED, features.length)} of ${integer(c.found)} are listed.`));
            }
            list.append(wrap);
        }
        if (mapped.length) {
            box.append(list);
        } else {
            box.append(el('p', '', `OpenStreetMap has nothing mapped within ${label(radius)}.`));
        }
        const none = answer.categories.filter((c) => c.found === 0).map((c) => c.label.toLowerCase());
        if (none.length && mapped.length) {
            box.append(el('p', 'mt-3', `None mapped: ${none.join(', ')}. That does not mean there are none.`));
        }
        if (answer.administrativeAreas.length) {
            box.append(heading('Administrative areas', 'osm'), panel(rows(answer.administrativeAreas.map((a) => [a.name, a.kind ?? '']), 'facts')));
        }
        const s = answer.source;
        const again = el('button', 'link-btn', 'Read again');
        again.type = 'button';
        again.addEventListener('click', () => lookUp(true));
        const p = el('p', 'mt-3', `© OpenStreetMap contributors, ODbL. Read ${formatDate(s.retrievedAt)}${s.dataDate ? `, map data of ${formatDate(s.dataDate, { time: false })}` : ''}. `);
        p.append(again);
        box.append(p, el('p', '', 'The PDF report includes the distance chosen here. A road that touches the boundary may give access; legal access rights are not known.'));
    }

    return {
        ready,
        /** The distance whose surroundings can go into the exports, or null. */
        radius: () => (answers.has(radius) ? radius : [...answers.keys()].pop() ?? null),
    };
}
