import { prefersReducedMotion } from './motion.js';

/**
 * Tabs (role="tablist"): click, arrow keys, Home and End. Each tab names its panel with aria-controls.
 * @returns select(tabId, focus)
 */
export function createTabs(list, onChange = () => {}) {
    const tabs = [...list.querySelectorAll('[role="tab"]')];
    function select(id, { focus = false, silent = false } = {}) {
        const chosen = tabs.find((tab) => tab.id === id) ?? tabs[0];
        const before = tabs.findIndex((tab) => tab.getAttribute('aria-selected') === 'true');
        const step = tabs.indexOf(chosen) - before;
        for (const tab of tabs) {
            const on = tab === chosen;
            tab.setAttribute('aria-selected', String(on));
            tab.tabIndex = on ? 0 : -1;
            const panel = document.getElementById(tab.getAttribute('aria-controls'));
            if (panel) {
                panel.hidden = !on;
                if (on && before >= 0 && step !== 0 && !silent && !prefersReducedMotion()) {
                    panel.animate([{ opacity: 0, transform: `translateX(${Math.sign(step) * 24}px)` }, { opacity: 1, transform: 'none' }], { duration: 380, easing: 'cubic-bezier(.32,.72,0,1)' });
                }
            }
        }
        if (focus) {
            chosen.focus();
        }
        if (list.scrollWidth > list.clientWidth) {
            list.scrollLeft = chosen.offsetLeft - (list.clientWidth - chosen.offsetWidth) / 2;
        }
        if (!silent) {
            onChange(chosen.id);
        }
    }
    list.addEventListener('click', (event) => {
        const tab = event.target.closest('[role="tab"]');
        if (tab) {
            select(tab.id);
        }
    });
    list.addEventListener('keydown', (event) => {
        const at = tabs.findIndex((tab) => tab.getAttribute('aria-selected') === 'true');
        const next = { ArrowRight: at + 1, ArrowLeft: at - 1, Home: 0, End: tabs.length - 1 }[event.key];
        if (next !== undefined) {
            event.preventDefault();
            select(tabs[(next + tabs.length) % tabs.length].id, { focus: true });
        }
    });
    return Object.freeze({ select, current: () => tabs.find((tab) => tab.getAttribute('aria-selected') === 'true')?.id });
}
