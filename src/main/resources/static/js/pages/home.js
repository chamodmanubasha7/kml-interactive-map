/**
 * Homepage. Everything is visible without this script; it adds the live map of the sample parcel, the
 * buttons that pick out roads, rivers or buildings, and starts the scroll scenes.
 */
import { onFirstView, prefersReducedMotion } from '../core/motion.js';

// The Map Viewer used to be the start page: links such as /#land=3 still open it.
function forwardOldLink() {
    if (/(^|[#&])land=\d+/.test(window.location.hash)) {
        window.location.replace(`map.html${window.location.hash}`);
    }
}
forwardOldLink();
window.addEventListener('hashchange', forwardOldLink);

// ---- Motion: the opening and the scroll scenes ---------------------------------------------------------

if (!prefersReducedMotion()) {
    const giveUp = (error) => { // without GSAP every scene is an ordinary, finished section
        console.error('The scroll scenes could not be started.', error);
        document.documentElement.classList.remove('motion');
    };
    const begin = () => import('./home-motion.js').then(({ startScenes }) => startScenes()).catch(giveUp);
    (document.readyState === 'complete') ? begin() : window.addEventListener('load', begin, { once: true });
}

// ---- Surroundings ------------------------------------------------------------------------------------

const list = document.getElementById('around-list');
const drawing = document.getElementById('around-frame');
let chosen = null;
const show = (kind) => {
    if (kind) {
        drawing.dataset.on = kind;
    } else {
        delete drawing.dataset.on;
    }
};
for (const button of list.querySelectorAll('button')) {
    const kind = button.dataset.show;
    button.addEventListener('click', () => {
        chosen = chosen === kind ? null : kind;
        list.querySelectorAll('button').forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.show === chosen)));
        show(chosen);
    });
    button.addEventListener('pointerenter', (event) => event.pointerType === 'mouse' && show(kind));
    button.addEventListener('pointerleave', () => show(chosen));
}

// ---- The live map: Leaflet is only loaded when this part of the page comes near ------------------------

const world = document.getElementById('world-map');
onFirstView(world, startMap, { threshold: 0, rootMargin: '600px 0px' });

async function startMap() {
    try {
        await loadLeaflet();
        const [{ createMiniMap }, { SAMPLE_BOUNDARY }] = await Promise.all([import('../map/mini-map.js'), import('./sample-parcel.js')]);
        const holder = document.createElement('div');
        holder.className = 'world-live';
        world.replaceChildren(holder);
        const { map, setBase } = createMiniMap(holder);
        const casing = window.L.polygon(SAMPLE_BOUNDARY, { weight: 6, opacity: 0.75, fill: false, interactive: false }).addTo(map);
        const line = window.L.polygon(SAMPLE_BOUNDARY, { weight: 3, fillOpacity: 0.08, interactive: false }).addTo(map);
        const paint = (imagery) => {
            casing.setStyle({ color: imagery ? '#252d29' : '#ffffff' });
            line.setStyle({ color: imagery ? '#ffffff' : '#234b36' });
        };
        paint(true);
        line.bindTooltip('Sample parcel', { permanent: true, direction: 'center', className: 'app-label' });
        map.fitBounds(line.getBounds(), { padding: [40, 40], animate: false });
        const choice = document.getElementById('world-switch');
        choice.hidden = false;
        choice.addEventListener('click', (event) => {
            const button = event.target.closest('button');
            if (button) {
                choice.querySelectorAll('button').forEach((b) => b.setAttribute('aria-pressed', String(b === button)));
                setBase(button.dataset.base);
                paint(button.dataset.base === 'satellite');
            }
        });
    } catch (error) {
        console.error('The map on the homepage could not be started.', error); // the photograph stays
    }
}

function loadLeaflet() {
    if (window.L) {
        return Promise.resolve();
    }
    const load = (tag, attributes) => new Promise((resolve, reject) => {
        const node = Object.assign(document.createElement(tag), attributes);
        node.onload = resolve;
        node.onerror = () => reject(new Error(`${attributes.href ?? attributes.src} did not load`));
        document.head.append(node);
    });
    return Promise.all([
        load('link', { rel: 'stylesheet', href: 'vendor/leaflet-1.9.4/leaflet.css' }),
        load('link', { rel: 'stylesheet', href: 'css/pages/map.css' }),
        load('script', { src: 'vendor/leaflet-1.9.4/leaflet.js' }),
    ]);
}
