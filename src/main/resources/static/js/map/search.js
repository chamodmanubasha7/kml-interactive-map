/**
 * The map search. It looks in the person's own data only: coordinates typed as "latitude, longitude", the
 * names of their files, their land records, and then every placemark on the server (also in hidden files).
 * Results are grouped by kind. Arrow keys, Enter and Escape work as in other search boxes.
 */
import { searchFeatures } from '../core/api.js';
import { formatHectares, formatLatLng, landName } from '../core/format.js';
import { describeError, displayFileName, el, icon } from '../core/ui.js';
import { KIND_INFO } from './locations.js';

const DEBOUNCE_MS = 250;
const PER_GROUP = 6;

/** "6.9271, 79.8612" → { lat, lng }; null when the text is something else. */
export function parseCoordinates(text) {
    const match = /^\s*(-?\d{1,2}(?:\.\d+)?)\s*°?\s*[, ]\s*(-?\d{1,3}(?:\.\d+)?)\s*°?\s*$/.exec(text);
    const lat = match && Number(match[1]);
    const lng = match && Number(match[2]);
    return match && Math.abs(lat) <= 90 && Math.abs(lng) <= 180 ? { lat, lng } : null;
}

/**
 * @param elements form, input, results, clear
 * @param sources getFiles(): file details; getLands(): land records
 * @param onChoose ({ type: 'coordinates'|'file'|'land'|'placemark', value })
 */
export function createSearch({ form, input, results, clear }, { getFiles, getLands }, onChoose) {
    let timer = 0;
    let controller = null;
    let options = [];
    let active = -1;

    input.addEventListener('input', () => {
        clear.hidden = input.value === '';
        clearTimeout(timer);
        timer = setTimeout(run, DEBOUNCE_MS);
    });
    input.addEventListener('focus', () => results.childElementCount > 0 && open());
    input.addEventListener('keydown', (event) => {
        if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
            event.preventDefault();
            open();
            move(event.key === 'ArrowDown' ? 1 : -1);
        } else if (event.key === 'Escape') {
            close();
        }
    });
    clear.addEventListener('click', () => {
        input.value = '';
        clear.hidden = true;
        run();
        input.focus();
    });
    form.addEventListener('submit', async (event) => {
        event.preventDefault();
        if (active < 0) {
            clearTimeout(timer);
            await run();
        }
        const chosen = options[Math.max(active, 0)];
        if (chosen) {
            choose(chosen.item);
        }
    });
    document.addEventListener('pointerdown', (event) => !form.contains(event.target) && close());
    form.addEventListener('focusout', (event) => event.relatedTarget && !form.contains(event.relatedTarget) && close());

    async function run() {
        const text = input.value.trim();
        controller?.abort();
        options = [];
        active = -1;
        input.removeAttribute('aria-activedescendant');
        results.replaceChildren();
        if (text === '') {
            close();
            return;
        }
        const query = text.toLowerCase();
        const point = parseCoordinates(text);
        if (point) {
            group('Coordinates', [{ type: 'coordinates', value: point, icon: 'bi-crosshair', title: formatLatLng(point.lat, point.lng), detail: 'Go to this latitude and longitude' }]);
        }
        const files = getFiles().filter((f) => `${f.originalFileName} ${f.documentName ?? ''}`.toLowerCase().includes(query));
        group('Files', files.slice(0, PER_GROUP).map((f) => ({ type: 'file', value: f, icon: 'bi-file-earmark',
            title: displayFileName(f.originalFileName), detail: f.visible ? 'Shown on the map' : 'Hidden' })));
        const lands = getLands().filter((l) => `${landName(l)} ${l.reference}`.toLowerCase().includes(query));
        group('Land records', lands.slice(0, PER_GROUP).map((l) => ({ type: 'land', value: l, icon: 'bi-pentagon', title: landName(l),
            detail: `${formatHectares(l.netArea)}, ${displayFileName(l.fileName)}` })));
        const status = el('div', 'search-message', 'Searching placemarks…');
        status.setAttribute('role', 'status');
        results.append(status);
        open();
        if (text.length > 100) {
            status.textContent = 'Use at most 100 characters.';
            return;
        }
        const own = new AbortController();
        controller = own;
        try {
            const found = await searchFeatures(text, { limit: 20, signal: own.signal });
            if (own !== controller) {
                return;
            }
            status.remove();
            const known = new Set(getLands().map((l) => `${l.fileId}/${l.featureIndex}`));
            group('Placemarks', found.filter((r) => !(known.has(`${r.fileId}/${r.featureIndex}`) && lands.some((l) => l.fileId === r.fileId && l.featureIndex === r.featureIndex)))
                .slice(0, 12).map((r) => ({ type: 'placemark', value: r, icon: (KIND_INFO[r.geometryType] ?? KIND_INFO.NONE).icon,
                    title: r.name ?? 'Unnamed placemark', detail: `${(KIND_INFO[r.geometryType] ?? KIND_INFO.NONE).label}, ${displayFileName(r.fileName)}${r.fileVisible ? '' : ' (hidden)'}` })));
            if (options.length === 0) {
                results.append(el('div', 'search-message', `Nothing in your files matches “${text}”.`));
            }
        } catch (error) {
            if (!own.signal.aborted) {
                console.warn('The search failed:', error);
                status.textContent = `Placemarks could not be searched: ${describeError(error)}`;
            }
        }
    }

    function group(title, items) {
        if (items.length === 0) {
            return;
        }
        const box = el('div', 'search-group');
        box.setAttribute('role', 'group');
        const heading = el('div', 'search-group-title', title);
        heading.id = `search-group-${title.replace(/\s/g, '-').toLowerCase()}`;
        box.setAttribute('aria-labelledby', heading.id);
        box.append(heading);
        for (const item of items) {
            const option = el('div', 'search-result');
            option.id = `search-result-${options.length}`;
            option.setAttribute('role', 'option');
            option.setAttribute('aria-selected', 'false');
            const text = el('div', 'search-result-text');
            text.append(el('div', 'search-result-title', item.title), el('div', 'search-result-detail', item.detail));
            option.append(icon(item.icon), text);
            option.addEventListener('pointerdown', (event) => event.preventDefault()); // the box keeps the focus
            option.addEventListener('click', () => choose(item));
            options.push({ option, item });
            box.append(option);
        }
        results.append(box);
    }

    function move(step) {
        if (options.length === 0) {
            return;
        }
        active = active < 0 && step < 0 ? options.length - 1 : (active + step + options.length) % options.length;
        options.forEach(({ option }, i) => option.setAttribute('aria-selected', String(i === active)));
        input.setAttribute('aria-activedescendant', options[active].option.id);
        options[active].option.scrollIntoView({ block: 'nearest' });
    }

    function choose(item) {
        close();
        input.blur();
        onChoose(item);
    }

    function open() {
        results.hidden = false;
        input.setAttribute('aria-expanded', 'true');
    }

    function close() {
        results.hidden = true;
        input.setAttribute('aria-expanded', 'false');
    }

    return Object.freeze({ close });
}
