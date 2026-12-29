/**
 * Motion helpers. Every page is complete without this file: it only adds movement, and never when the
 * person asked their system for less of it.
 */
const reducedQuery = window.matchMedia('(prefers-reduced-motion: reduce)');

/** True when the person asked their system for less motion. */
export function prefersReducedMotion() {
    return reducedQuery.matches;
}

/** Calls `enter` once, when a good part of `element` is on screen. */
export function onFirstView(element, enter, { threshold = 0.35, rootMargin = '0px' } = {}) {
    if (!element) {
        return;
    }
    if (!('IntersectionObserver' in window)) {
        enter();
        return;
    }
    const observer = new IntersectionObserver(([entry]) => {
        if (entry.isIntersecting) {
            observer.disconnect();
            enter();
        }
    }, { threshold, rootMargin });
    observer.observe(element);
}

/** Leaflet movement options: map moves are instant with reduced motion. */
export const mapMotion = (duration = 0.5) => (prefersReducedMotion() ? { animate: false } : { animate: true, duration });

/** Panels settle one after another, once. What is already gone from the screen or below it simply stays. */
export function arrive(elements, { step = 70 } = {}) {
    if (prefersReducedMotion()) {
        return;
    }
    const seen = [...elements].filter((e) => e && !e.classList.contains('has-arrived') && e.getBoundingClientRect().top < window.innerHeight);
    seen.forEach((element, i) => {
        element.style.setProperty('--wait', `${i * step}ms`);
        element.classList.add('will-arrive');
    });
    requestAnimationFrame(() => requestAnimationFrame(() => seen.forEach((element, i) => {
        element.classList.add('has-arrived');
        element.classList.remove('will-arrive');
        setTimeout(() => element.classList.remove('has-arrived'), 900 + i * step); // no transform stays behind
    })));
}

/** Counts up to a whole number. Only for counts of things: measurements of land are never animated. */
export function countUp(element, value, format, duration = 900) {
    if (prefersReducedMotion() || value < 2 || document.hidden) {
        element.textContent = format(value);
        return;
    }
    const start = performance.now();
    const label = format(value);
    element.setAttribute('aria-label', label);
    const tick = (now) => {
        const t = Math.min(1, (now - start) / duration);
        element.textContent = t < 1 ? format(Math.round(value * (1 - (1 - t) ** 4))) : label;
        if (t < 1) {
            requestAnimationFrame(tick);
        } else {
            element.removeAttribute('aria-label');
        }
    };
    requestAnimationFrame(tick);
}

let gsapLoading = null;

/** Loads GSAP and ScrollTrigger from this server, once and only on pages that use them. */
export function loadGsap() {
    const load = (file) => new Promise((resolve, reject) => {
        const script = document.createElement('script');
        script.src = `vendor/gsap-3.15.1/${file}`;
        script.onload = resolve;
        script.onerror = () => reject(new Error(`${file} did not load`));
        document.head.append(script);
    });
    gsapLoading ??= load('gsap.min.js').then(() => load('ScrollTrigger.min.js')).then(() => {
        window.gsap.registerPlugin(window.ScrollTrigger);
        return window.gsap;
    });
    return gsapLoading;
}
