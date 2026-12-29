/**
 * The opening of the homepage: a flight over the real valley of the sample parcel. It plays once when the page
 * opens (the camera settles, the boundary is drawn, contour lines spread), then it belongs to the scroll position.
 *
 * The still picture under the canvas is the first frame of this flight. It simply stays when the browser has no
 * WebGL 2 or no graphics chip, when the person saves data or has a slow connection, or when a download fails.
 */
import { createLandscape } from './landscape.js';

const PINS_LEAVE_AT = 0.34;

export function createOpening(gsap) {
    const hero = document.querySelector('.hero');
    const canvas = document.getElementById('hero-land');
    const pins = [...hero.querySelectorAll('.pin')].map((node) => ({ node, at: node.dataset.at.split(',').map(Number) }));
    const state = { rise: 0, arrive: 0, drawn: 0, survey: 0, lineOpacity: 1, pins: 0, lookX: 0, lookY: 0 };
    let land = null;
    let waiting = false;

    /** Draws at most once per frame, and only when something has changed. */
    const render = () => {
        if (!land || waiting) {
            return;
        }
        waiting = true;
        requestAnimationFrame(() => {
            waiting = false;
            if (!land || state.gone) {
                return;
            }
            land.draw(state);
            const seen = state.pins * Math.max(0, 1 - state.rise / PINS_LEAVE_AT);
            for (const { node, at } of pins) {
                node.style.opacity = seen;
                if (seen > 0) {
                    const { x, y } = land.project(...at);
                    node.style.transform = `translate(${x.toFixed(1)}px, ${y.toFixed(1)}px)`;
                }
            }
        });
    };

    const keepStill = () => {
        land = null;
        hero.classList.remove('is-live');
        pins.forEach(({ node }) => { node.style.opacity = 0; });
    };

    async function start() {
        if (navigator.connection?.saveData || /2g|3g/.test(navigator.connection?.effectiveType)) {
            return;
        }
        if (document.readyState !== 'complete') { // the text and the still picture come first
            await new Promise((resolve) => { window.addEventListener('load', resolve, { once: true }); });
        }
        const points = canvas.dataset.points.split(' ').map((pair) => pair.split(',').map(Number));
        land = await createLandscape(canvas, points, { small: window.innerWidth < 900 });
        if (!land) {
            return;
        }
        canvas.addEventListener('webglcontextlost', keepStill, { once: true });
        new ResizeObserver(() => {
            land?.resize();
            render();
        }).observe(canvas);
        const settled = { arrive: 1, drawn: 1, survey: 1, pins: 1 };
        if (window.scrollY > window.innerHeight * 0.2) { // opened in the middle of the page
            Object.assign(state, settled);
        } else {
            gsap.timeline({ onUpdate: render })
                .to(state, { arrive: 1, duration: 4.6, ease: 'sine.out' }, 0.2)
                .to(state, { survey: 1, duration: 3.4, ease: 'power1.inOut' }, 0.9)
                .to(state, { drawn: 1, duration: 2.6, ease: 'power2.inOut' }, 1)
                .to(state, { pins: 1, duration: 0.7, ease: 'none' }, 3.3);
        }
        render();
        requestAnimationFrame(() => hero.classList.add('is-live'));
    }
    start().catch((error) => {
        console.warn('The landscape could not be drawn; its picture stays.', error);
        keepStill();
    });

    /** The view leans a little towards the pointer. */
    function followPointer() {
        const lean = ['lookX', 'lookY'].map((key) => gsap.quickTo(state, key, { duration: 1.4, ease: 'power3', onUpdate: render }));
        const move = (event) => {
            if (state.rise < 0.6) {
                lean[0]((event.clientX / window.innerWidth - 0.5) * 2);
                lean[1]((event.clientY / window.innerHeight - 0.5) * -2);
            }
        };
        hero.addEventListener('pointermove', move, { passive: true });
        return () => hero.removeEventListener('pointermove', move);
    }

    return Object.freeze({ state, render, followPointer });
}
