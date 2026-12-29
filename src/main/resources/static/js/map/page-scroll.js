/**
 * Keeps a map inside a page from taking over scrolling: the wheel zooms only while Ctrl (or Cmd) is held,
 * and on touch screens one finger scrolls the page while two fingers move the map. In full screen the map
 * works as usual.
 */
import { el } from '../core/ui.js';

export function keepPageScrolling(map, container) {
    const touch = window.matchMedia('(pointer: coarse)').matches;
    const full = () => Boolean(document.fullscreenElement?.contains(container) || container.closest('.is-pseudo-fullscreen'));
    const hint = el('div', 'mini-hint', touch ? 'Use two fingers to move the map' : 'Hold Ctrl while scrolling to zoom');
    hint.setAttribute('aria-hidden', 'true');
    container.append(hint);
    let timer = 0;
    const showHint = () => {
        hint.classList.add('is-shown');
        clearTimeout(timer);
        timer = setTimeout(() => hint.classList.remove('is-shown'), 1100);
    };
    map.scrollWheelZoom.disable();
    container.addEventListener('wheel', (event) => {
        if (event.target.closest('.app-style-panel')) {
            return;
        }
        if (event.ctrlKey || event.metaKey || full()) {
            event.preventDefault();
            map.setZoomAround(map.mouseEventToContainerPoint(event), map.getZoom() + (event.deltaY < 0 ? 1 : -1));
        } else {
            showHint();
        }
    }, { passive: false });
    if (touch) {
        map.dragging.disable();
        container.classList.add('is-page-map');
        container.addEventListener('touchstart', (event) => (event.touches.length > 1 || full() ? map.dragging.enable() : map.dragging.disable()), { capture: true, passive: true });
        container.addEventListener('touchmove', (event) => event.touches.length === 1 && !full() && showHint(), { passive: true });
    }
}
