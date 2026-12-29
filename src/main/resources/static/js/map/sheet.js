/**
 * The bottom sheet of the map pages on phones. It has three heights: a strip that keeps the map in view,
 * half and nearly the whole screen. The handle can be dragged, clicked, or moved with the arrow keys.
 */
import { prefersReducedMotion } from '../core/motion.js';

const STEPS = ['peek', 'half', 'full'];

/**
 * @param sheet   the element at the bottom
 * @param handle  the button on top of it
 * @param options active(): whether the sheet layout is in use; peek(): height of the strip in px;
 *                onHeight(px): the height changed (the map keeps its content above it)
 */
export function createSheet(sheet, handle, { active, peek = () => 112, onHeight = () => {} }) {
    let step = 'peek';
    let height = 0;
    let drag = null;

    const room = () => sheet.parentElement.clientHeight;
    const heightOf = (name) => Math.round(name === 'peek' ? Math.min(peek(), room() * 0.5) : name === 'half' ? room() * 0.52 : room() - 68);

    function go(next, { animate = true } = {}) {
        step = next;
        handle.setAttribute('aria-expanded', String(step !== 'peek'));
        handle.setAttribute('aria-label', { peek: 'Open the panel', half: 'Make the panel larger', full: 'Make the panel smaller' }[step]);
        sheet.dataset.step = step;
        const target = heightOf(step);
        const moved = drag?.by ?? 0;
        const from = height - moved;
        drag = null;
        height = target;
        sheet.getAnimations().forEach((a) => a.cancel());
        const larger = Math.max(from, target);
        sheet.style.transform = '';
        sheet.style.height = `${larger}px`;
        const done = () => { sheet.style.height = `${target}px`; };
        if (animate && !prefersReducedMotion() && from !== target) {
            const motion = sheet.animate([{ transform: `translateY(${larger - from}px)` }, { transform: `translateY(${larger - target}px)` }],
                { duration: 260, easing: 'cubic-bezier(0.2, 0, 0, 1)' });
            motion.onfinish = done;
        } else {
            done();
        }
        onHeight(target);
    }

    handle.addEventListener('click', () => {
        if (handle.dataset.dragged) {
            delete handle.dataset.dragged;
            return;
        }
        go(step === 'peek' ? 'half' : step === 'half' ? 'full' : 'peek');
    });
    handle.addEventListener('keydown', (event) => {
        const by = event.key === 'ArrowUp' ? 1 : event.key === 'ArrowDown' ? -1 : 0;
        if (by) {
            event.preventDefault();
            go(STEPS[Math.max(0, Math.min(2, STEPS.indexOf(step) + by))]);
        }
    });
    handle.addEventListener('pointerdown', (event) => {
        if (!active()) {
            return;
        }
        drag = { y: event.clientY, by: 0, at: performance.now() };
        handle.setPointerCapture(event.pointerId);
        sheet.style.height = `${heightOf('full')}px`;
        sheet.style.transform = `translateY(${heightOf('full') - height}px)`;
    });
    handle.addEventListener('pointermove', (event) => {
        if (drag) {
            const full = heightOf('full');
            drag.by = Math.max(height - full, Math.min(height - 60, event.clientY - drag.y));
            sheet.style.transform = `translateY(${full - height + drag.by}px)`;
        }
    });
    const release = () => {
        if (!drag) {
            return;
        }
        const now = height - drag.by;
        if (Math.abs(drag.by) < 6) {
            drag.by = 0;
            go(step, { animate: false });
            return; // a tap: the click does the rest
        }
        handle.dataset.dragged = '1';
        setTimeout(() => { delete handle.dataset.dragged; }, 50);
        const speed = drag.by / Math.max(1, performance.now() - drag.at);
        const near = STEPS.reduce((a, b) => (Math.abs(heightOf(b) - now) < Math.abs(heightOf(a) - now) ? b : a));
        const flick = Math.abs(speed) > 0.6 ? STEPS[Math.max(0, Math.min(2, STEPS.indexOf(step) + (speed < 0 ? 1 : -1)))] : near;
        go(flick);
    };
    handle.addEventListener('pointerup', release);
    handle.addEventListener('pointercancel', release);

    /** Call when the layout changes (rotation, wider window). */
    function layout() {
        if (active()) {
            go(step, { animate: false });
        } else {
            sheet.getAnimations().forEach((a) => a.cancel());
            sheet.style.height = '';
            sheet.style.transform = '';
        }
    }
    return Object.freeze({ go, layout, step: () => step, height: () => height });
}
