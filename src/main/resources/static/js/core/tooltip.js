/**
 * One tooltip for every icon-only button: its accessible name (aria-label) or [data-tip] is shown after a
 * short rest of the pointer, or at once on keyboard focus. Escape hides it.
 */
const SELECTOR = '.icon-btn[aria-label], [data-tip]';
let tip = null;
let timer = 0;
let owner = null;

function show(target) {
    const text = target.dataset.tip ?? target.getAttribute('aria-label');
    if (!text || !target.isConnected) {
        return;
    }
    if (!tip) {
        tip = document.createElement('div');
        tip.className = 'tip';
        tip.setAttribute('aria-hidden', 'true'); // the same words are the button's name already
    }
    owner = target;
    tip.textContent = text;
    // In full screen only the full-screen element's children are painted.
    (document.fullscreenElement ?? document.body).append(tip);
    const box = target.getBoundingClientRect();
    const own = tip.getBoundingClientRect();
    const below = box.bottom + own.height + 12 < window.innerHeight;
    const x = Math.max(8, Math.min(window.innerWidth - own.width - 8, box.left + (box.width - own.width) / 2));
    tip.style.transform = `translate(${Math.round(x)}px, ${Math.round(below ? box.bottom + 6 : box.top - own.height - 6)}px)`;
}

export function hideTooltip() {
    clearTimeout(timer);
    owner = null;
    tip?.remove();
}

export function initTooltips() {
    document.addEventListener('pointerover', (event) => {
        const target = event.pointerType === 'mouse' && event.target.closest?.(SELECTOR);
        if (!target || target === owner) {
            return;
        }
        hideTooltip();
        timer = setTimeout(() => show(target), 450);
    });
    document.addEventListener('pointerout', (event) => {
        const from = event.target.closest?.(SELECTOR);
        if (from && !from.contains(event.relatedTarget)) {
            hideTooltip();
        }
    });
    document.addEventListener('focusin', (event) => {
        const target = event.target.closest?.(SELECTOR);
        if (target?.matches(':focus-visible')) {
            hideTooltip();
            show(target);
        }
    });
    document.addEventListener('focusout', hideTooltip);
    document.addEventListener('pointerdown', hideTooltip);
    document.addEventListener('scroll', hideTooltip, { capture: true, passive: true });
    document.addEventListener('keydown', (event) => event.key === 'Escape' && hideTooltip());
}
