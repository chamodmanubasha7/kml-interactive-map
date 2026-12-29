/**
 * The scroll scenes of the homepage. Each one shows what the app does, on the same real parcel:
 * numbers become corners, a corner is moved, the land is measured, its surroundings appear, layers join.
 *
 * The page is finished without this file. Everything is created inside gsap.matchMedia(), so all scenes and
 * their ScrollTriggers are removed again when the window changes class or the person asks for less motion.
 */
import { loadGsap } from '../core/motion.js';
import { createOpening } from '../home/opening.js';

const one = (selector, root = document) => root.querySelector(selector);
const all = (selector, root = document) => [...root.querySelectorAll(selector)];

export async function startScenes() {
    const gsap = await loadGsap();
    const { ScrollTrigger } = window;
    ScrollTrigger.config({ ignoreMobileResize: true });
    const flight = createOpening(gsap);
    const media = gsap.matchMedia();
    media.add({
        calm: '(prefers-reduced-motion: reduce)',
        wide: '(min-width: 900px)',
        tall: '(min-height: 600px)',
        mouse: '(hover: hover) and (pointer: fine)',
    }, (context) => {
        const { calm, wide, tall, mouse } = context.conditions;
        if (calm) {
            return undefined;
        }
        opening(gsap, flight);
        const clearPicture = picture(gsap, wide);
        if (tall) {
            story(gsap);
            know(gsap);
            joined(gsap);
        }
        const clearPlaces = tall && wide ? places(gsap) : null;
        around(gsap);
        headings(gsap);
        ending(gsap);
        const clearDepth = mouse && wide ? flight.followPointer() : null;
        return () => {
            clearPicture();
            clearDepth?.();
            clearPlaces?.();
        };
    });
    document.fonts?.ready.then(() => ScrollTrigger.refresh());
}

/** One timeline tied to the scroll position of a tall scene. */
function scene(gsap, name) {
    return gsap.timeline({
        defaults: { ease: 'none' },
        scrollTrigger: { trigger: `[data-scene="${name}"]`, start: 'top top', end: 'bottom bottom', scrub: 0.6 },
    });
}

/** The camera rises until it looks straight down, then the opening dissolves into the photograph under it. */
function opening(gsap, { state, render }) {
    gsap.timeline({ defaults: { ease: 'none' }, onUpdate: render, scrollTrigger: { trigger: '.hero', start: 'top top', end: 'bottom bottom', scrub: 0.5 } })
        .to('.hero h1', { yPercent: -60, autoAlpha: 0, duration: 0.22 }, 0)
        .to('.hero-foot, .hero-note', { y: 40, autoAlpha: 0, duration: 0.16 }, 0)
        .to('.hero-shade', { opacity: 0, duration: 0.3 }, 0.05)
        .fromTo('.hero-still', { scale: 1 }, { scale: 1.15, duration: 0.7 }, 0)
        .fromTo(state, { rise: 0 }, { rise: 1, duration: 0.72 }, 0)
        .fromTo(state, { lineOpacity: 1 }, { lineOpacity: 0, duration: 0.14 }, 0.58)
        .fromTo('.hero-stage', { autoAlpha: 1 }, { autoAlpha: 0, duration: 0.24 }, 0.74)
        .to({}, { duration: 0.02 });
}

/** 1. The lines of the file fly to their corners, the boundary closes, the view moves in. */
function picture(gsap, wide) {
    const root = one('.picture');
    const beats = all('.beats li', root);
    const corners = all('.dots circle', root);
    const lines = all('.kml li', root);
    const links = one('.links', root);
    const shown = wide ? 6 : 4;
    const paths = lines.slice(0, wide ? shown : 0).map(() => links.appendChild(document.createElementNS('http://www.w3.org/2000/svg', 'path')));

    /** Lines from the panel to the corners, measured on the page before any scene has moved it. */
    const connect = () => {
        const frame = one('.picture-frame', root);
        const plate = one('.plate', root);
        const [width, height] = [plate.offsetWidth, plate.offsetHeight];
        // The same place as in home.css: a little to the right of the middle, as far as the photograph reaches.
        const left = frame.offsetWidth / 2 - Math.min(0.52 * width, width - frame.offsetWidth / 2);
        const top = frame.offsetHeight / 2 - height / 2;
        const kml = one('.kml', root);
        paths.forEach((path, i) => {
            const x = left + (corners[i].cx.baseVal.value / 2880) * width;
            const y = top + (corners[i].cy.baseVal.value / 1620) * height;
            const fromX = kml.offsetLeft + kml.offsetWidth - 18;
            const fromY = frame.offsetHeight / 2 - kml.offsetHeight / 2 + lines[i].offsetTop + lines[i].offsetHeight / 2;
            path.setAttribute('d', `M${fromX} ${fromY}C${fromX + (x - fromX) * 0.5} ${fromY} ${x - (x - fromX) * 0.35} ${y} ${x} ${y}`);
            path.setAttribute('pathLength', '1');
        });
    };
    connect();
    window.ScrollTrigger.addEventListener('refreshInit', connect);

    if (wide) {
        gsap.set(paths, { strokeDasharray: 1 });
    }
    gsap.set('.picture .draw', { strokeDasharray: 1 });
    const line = scene(gsap, 'picture')
        .from('.picture .scene-head', { autoAlpha: 0, y: 50, duration: 0.45, ease: 'power2.out' }, 0.45)
        .to('.picture .scene-head', { autoAlpha: 0, y: -50, duration: 0.35, ease: 'power1.in' }, 1.6)
        .from('.kml', { autoAlpha: 0, x: -60, duration: 0.4, ease: 'power2.out' }, 1.9)
        .from(beats[0], { autoAlpha: 0, y: 14, duration: 0.25 }, 2)
        .from(lines, { opacity: 0.6, stagger: 0.1, duration: 0.2 }, 2.1)
        .to(beats[0], { autoAlpha: 0, y: -14, duration: 0.2 }, 2.75)
        .from(beats[1], { autoAlpha: 0, y: 14, duration: 0.2 }, 2.96)
        .from(corners.slice(0, shown), { scale: 0, transformOrigin: '50% 50%', stagger: 0.14, duration: 0.15 }, 3.2)
        .from(corners.slice(shown), { scale: 0, transformOrigin: '50% 50%', stagger: 0.02, duration: 0.12 }, 3.9)
        .to('.kml', { autoAlpha: 0, x: -40, duration: 0.35 }, 4.4)
        .to(beats[1], { autoAlpha: 0, y: -14, duration: 0.2 }, 4.5)
        .from(beats[2], { autoAlpha: 0, y: 14, duration: 0.2 }, 4.72)
        .fromTo('.picture .draw', { strokeDashoffset: 1 }, { strokeDashoffset: 0, duration: 1 }, 4.5)
        .from('.picture :is(.fill, .cas)', { opacity: 0, duration: 0.4 }, 5.3)
        .fromTo('.picture .camera', { scale: 1 }, { scale: wide ? 1.45 : 1.15, duration: 2, ease: 'power1.inOut' }, 4.5)
        .from('.picture .map-name', { autoAlpha: 0, scale: 0.7, duration: 0.25 }, 5.7)
        .to({}, { duration: 0.4 });
    if (wide) {
        line.fromTo(paths, { strokeDashoffset: 1 }, { strokeDashoffset: 0, stagger: 0.14, duration: 0.45 }, 2.8)
            .to(paths, { opacity: 0, duration: 0.3 }, 4.4);
    }
    return () => { // the paths and the listener are ours, GSAP does not know about them
        window.ScrollTrigger.removeEventListener('refreshInit', connect);
        paths.forEach((path) => path.remove());
    };
}

/** 2. The corner is moved. Both areas were measured by the app; they are shown, never counted through. */
function story(gsap) {
    const shape = [one('#edit-now'), one('#edit-cas')];
    const held = one('#edit-held');
    const points = shape[0].getAttribute('d').slice(1, -1).split('L').map((p) => p.split(' ').map(Number));
    const to = points[4];
    const from = [1290, 490];
    const corner = { t: 0 };
    const draw = () => {
        const x = from[0] + (to[0] - from[0]) * corner.t;
        const y = from[1] + (to[1] - from[1]) * corner.t;
        const d = `M${points.map((p, i) => (i === 4 ? `${x} ${y}` : p.join(' '))).join('L')}Z`;
        shape.forEach((path) => path.setAttribute('d', d));
        held.setAttribute('cx', x);
        held.setAttribute('cy', y);
    };
    const steps = all('.steps li');
    const line = scene(gsap, 'story')
        .set(steps, { '--done': 0 }, 0)
        .to(steps[0], { '--done': 1, duration: 1 }, 0.01)
        .from('.handles circle:not(.held)', { scale: 0, transformOrigin: '50% 50%', stagger: 0.022, duration: 0.12 }, 0.05)
        .from('.handles .held', { scale: 0, transformOrigin: '50% 50%', duration: 0.15 }, 0.85)
        .to(steps[1], { '--done': 1, duration: 1 }, 1.05)
        .from('.story .was', { opacity: 0, duration: 0.1 }, 1.05)
        .fromTo(corner, { t: 0 }, { t: 1, duration: 0.9, ease: 'power1.inOut', onUpdate: draw }, 1.05)
        .from('.versions-card .v1', { autoAlpha: 0, y: 30, duration: 0.2 }, 0.3)
        .to(steps[2], { '--done': 1, duration: 0.9 }, 2.1)
        .from('.versions-card .v2', { autoAlpha: 0, y: 30, duration: 0.25 }, 2.05)
        .to({}, { duration: 0.3 });
    if (window.matchMedia('(max-width: 899.98px)').matches) { // one step at a time on phones
        line.from(steps[1], { autoAlpha: 0, duration: 0.12 }, 1.08).to(steps[0], { autoAlpha: 0, duration: 0.12 }, 0.96)
            .to(steps[1], { autoAlpha: 0, duration: 0.12 }, 2.02).from(steps[2], { autoAlpha: 0, duration: 0.12 }, 2.14);
    }
    draw();
    return line;
}

/** 3. The land lifts out of the ground, turns to face the reader, and is measured. */
function know(gsap) {
    const slab = one('.slab');
    const depthOf = all('i', slab);
    gsap.set('.dims path:not(.end)', { strokeDasharray: 1 });
    scene(gsap, 'know')
        .fromTo(slab, { '--lift': 1 }, { '--lift': 0, duration: 1.7, ease: 'power1.inOut' }, 0)
        .fromTo(depthOf, { z: (i) => (i - 8) * 7 }, { z: 0, duration: 1.7, ease: 'power1.inOut' }, 0)
        .fromTo('.dims path:not(.end)', { strokeDashoffset: 1 }, { strokeDashoffset: 0, duration: 0.5, stagger: 0.25 }, 1.6)
        .from('.dims .end', { opacity: 0, duration: 0.2 }, 1.6)
        .from('.dim', { autoAlpha: 0, duration: 0.2, stagger: 0.25 }, 1.85)
        .from('.know-facts > div', { autoAlpha: 0, y: 26, duration: 0.3, stagger: 0.14 }, 0.9)
        .to({}, { duration: 0.35 });
}

/** 4. Distances spread from the boundary, then what lies within them. Plays once. */
function around(gsap) {
    const frame = '#around-frame';
    gsap.fromTo('.around-frame .camera', { scale: 1.32 }, { scale: 1.12, ease: 'none', scrollTrigger: { trigger: frame, start: 'top bottom', end: 'bottom bottom', scrub: true } });
    const strokes = '.around .k-river > path, .around .k-road > path';
    gsap.set(`${strokes}, .around .near path`, { strokeDasharray: 1 });
    gsap.timeline({ defaults: { ease: 'power2.out' }, scrollTrigger: { trigger: frame, start: 'top 45%', once: true } })
        .from('.bands path', { opacity: 0, duration: 0.8, stagger: { each: 0.35, from: 'end' } }, 0)
        .fromTo(strokes, { strokeDashoffset: 1 }, { strokeDashoffset: 0, duration: 1.8, stagger: 0.08, ease: 'power1.inOut' }, 0.5)
        .from('.around .k-building > path', { scale: 0, transformOrigin: '50% 50%', duration: 0.5, stagger: 0.08 }, 1.3)
        .fromTo('.around .near path', { strokeDashoffset: 1 }, { strokeDashoffset: 0, duration: 0.5 }, 1.8)
        .from('.around .tagline', { autoAlpha: 0, scale: 0.8, duration: 0.45, stagger: 0.14, clearProps: 'transform,opacity,visibility' }, 1.9)
        .from('.around .dock', { autoAlpha: 0, y: 30, duration: 0.6, clearProps: 'transform,opacity,visibility' }, 0.4);
}

/** 5. Separate sheets come together as one map. */
function joined(gsap) {
    const sheets = all('.stack > svg');
    const names = all('.sheet-names li');
    const gap = one('.stack').offsetWidth * 0.17;
    const height = (i) => (i - 1.3) * gap;
    scene(gsap, 'joined')
        .fromTo('.stack', { '--lift': 1 }, { '--lift': 1, duration: 1.6 }, 0)
        .fromTo(sheets, { z: (i) => height(i) + (i ? gap : 0) }, { z: height, stagger: 0.4, duration: 0.4, ease: 'power2.out' }, 0)
        .from(sheets.slice(1), { autoAlpha: 0, stagger: 0.4, duration: 0.3 }, 0.4)
        .fromTo(names, { '--on': 0 }, { '--on': 1, stagger: 0.4, duration: 0.35 }, 0.02)
        .from(names.slice(1), { opacity: 0.68, stagger: 0.4, duration: 0.2 }, 0.45)
        .fromTo('.stack .glass', { opacity: 1 }, { opacity: 0, duration: 0.8 }, 1.8)
        .to(sheets, { z: 0, duration: 1.2, ease: 'power2.inOut' }, 1.75)
        .to('.stack', { '--lift': 0, duration: 1.2, ease: 'power2.inOut' }, 1.75)
        .to({}, { duration: 0.35 });
}

/** Large headings rise line by line as they come into view. */
function headings(gsap) {
    for (const text of all('.around .scene-head h2, .keep-text h2, .around .scene-head p, .keep-text p')) {
        gsap.from(text, { autoAlpha: 0, y: 44, duration: 1, ease: 'power3.out', clearProps: 'transform,opacity,visibility', scrollTrigger: { trigger: text, start: 'top 88%', once: true } });
    }
    gsap.fromTo('.keep-pages img:first-child', { y: 90, rotate: 4 }, { y: -20, rotate: 0, ease: 'none', scrollTrigger: { trigger: '.keep-pages', start: 'top bottom', end: 'bottom 60%', scrub: true } });
    gsap.fromTo('.keep-pages img:last-child', { y: 30, rotate: -2 }, { y: 0, rotate: 0, ease: 'none', scrollTrigger: { trigger: '.keep-pages', start: 'top bottom', end: 'bottom 60%', scrub: true } });
}

/** 6. Eight places pass by while the page scrolls. On phones the row is swiped instead. */
function places(gsap) {
    const row = one('.places-row');
    gsap.fromTo(row, { x: 0 }, {
        x: () => window.innerWidth - row.scrollWidth, ease: 'none',
        scrollTrigger: { trigger: '[data-scene="places"]', start: 'top top', end: 'bottom bottom', scrub: 0.6, invalidateOnRefresh: true },
    });
    // The keyboard can reach the row too: the arrow keys move the page, and with it the row.
    const step = (event) => {
        const way = { ArrowRight: 1, ArrowLeft: -1 }[event.key];
        if (way) {
            event.preventDefault();
            window.scrollBy({ top: way * window.innerHeight * 0.45, behavior: 'smooth' });
        }
    };
    row.addEventListener('keydown', step);
    return () => row.removeEventListener('keydown', step);
}

function ending(gsap) {
    gsap.from('.last-text > *', { autoAlpha: 0, y: 44, duration: 1, stagger: 0.12, ease: 'power3.out', clearProps: 'transform,opacity,visibility', scrollTrigger: { trigger: '.last', start: 'top 55%', once: true } });
    gsap.fromTo('.last-view', { scale: 1.18, transformOrigin: '60% 45%' }, { scale: 1, ease: 'none', scrollTrigger: { trigger: '.last', start: 'top bottom', end: 'bottom bottom', scrub: true } });
}
