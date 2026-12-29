/**
 * Small user-interface helpers: notifications ("toasts") and the visible
 * reporting of unexpected JavaScript errors.
 *
 * All text is inserted with textContent, never as HTML, so messages that
 * contain text from KML files or from the server cannot inject markup.
 */

const MAX_VISIBLE_TOASTS = 4;
const ICONS = {
    success: 'bi-check-circle',
    info: 'bi-info-circle',
    warning: 'bi-exclamation-triangle',
    error: 'bi-exclamation-octagon',
};
const openToasts = new Map(); // key -> toast element

/** Creates an element with optional CSS classes and text. */
export function el(tag, className = '', text = null) {
    const element = document.createElement(tag);
    if (className) {
        element.className = className;
    }
    if (text !== null && text !== undefined) {
        element.textContent = String(text);
    }
    return element;
}

/** A decorative icon (the text or the accessible name says the same). */
export function icon(name) {
    const i = el('i', `bi ${name}`);
    i.setAttribute('aria-hidden', 'true');
    return i;
}

/** A text button with an optional icon. */
export function button(text, className, iconName, onClick) {
    const b = el('button', `btn ${className}`);
    b.type = 'button';
    if (iconName) {
        b.append(icon(iconName));
    }
    b.append(text);
    b.addEventListener('click', onClick);
    return b;
}

/** An icon-only button or link; the label is its accessible name and its tooltip. */
export function iconButton(iconName, label, onClick = null, { href = null, danger = false } = {}) {
    const b = el(href === null ? 'button' : 'a', `icon-btn${danger ? ' is-danger' : ''}`);
    if (href === null) {
        b.type = 'button';
    } else {
        b.href = href;
    }
    b.setAttribute('aria-label', label);
    b.append(icon(iconName));
    if (onClick) {
        b.addEventListener('click', onClick);
    }
    return b;
}

/** The parcel outline used for empty states. */
export function emptyOutline() {
    const box = document.createElement('div');
    box.innerHTML = '<svg class="empty-outline" viewBox="0 0 96 64" aria-hidden="true"><path d="M10 14 46 6l38 12-6 26-34 14-28-10z"/>'
        + '<circle cx="10" cy="14" r="3.5"/><circle cx="46" cy="6" r="3.5"/><circle cx="84" cy="18" r="3.5"/>'
        + '<circle cx="78" cy="44" r="3.5"/><circle cx="44" cy="58" r="3.5"/><circle cx="16" cy="48" r="3.5"/></svg>';
    return box.firstElementChild;
}

/** Copies text and says so on the button for a moment. */
export async function copyText(text, trigger) {
    const before = trigger.getAttribute('aria-label');
    let result = 'Copied';
    try {
        await navigator.clipboard.writeText(text);
    } catch {
        result = 'Copying is not allowed here';
    }
    if (before) {
        trigger.setAttribute('aria-label', result);
        trigger.firstElementChild?.classList.replace('bi-copy', 'bi-check2');
        setTimeout(() => {
            trigger.setAttribute('aria-label', before);
            trigger.firstElementChild?.classList.replace('bi-check2', 'bi-copy');
        }, 1400);
    } else {
        const label = trigger.textContent;
        trigger.textContent = result;
        setTimeout(() => { trigger.textContent = label; }, 1400);
    }
}

/** A file size for people: "850 bytes", "1.5 KB", "12 MB" (the same text as the server writes). */
export function formatSize(bytes) {
    if (bytes < 1024) {
        return `${bytes} ${bytes === 1 ? 'byte' : 'bytes'}`;
    }
    const units = ['KB', 'MB', 'GB', 'TB'];
    let value = bytes / 1024;
    let unit = 0;
    while (value >= 1024 && unit < units.length - 1) {
        value /= 1024;
        unit += 1;
    }
    const number = value >= 100 ? String(Math.round(value)) : value.toFixed(1).replace(/\.0$/, '');
    return `${number} ${units[unit]}`;
}

/**
 * A file name for display: without invisible or control characters (such as
 * the right-to-left override, which can make "evil\u202Elmk.exe" look like
 * "evilexe.kml"), like the server's FileNames.displayName().
 */
export function displayFileName(name) {
    const clean = String(name ?? '').replace(/[\p{Cc}\p{Cf}\p{Co}\p{Cn}]/gu, '').replace(/\s+/g, ' ').trim();
    return clean === '' || clean === '.' || clean === '..' ? 'unnamed.kml' : clean;
}

/**
 * True when the user can currently see the element: it is not hidden, not in a
 * closed slide-in panel, and not covered (for example by the map in full-screen
 * mode, which CSS alone does not reveal).
 */
export function isShown(element) {
    const styleVisible = typeof element.checkVisibility === 'function'
        ? element.checkVisibility({ visibilityProperty: true, checkVisibilityCSS: true }) // newer and older option names
        : element.offsetParent !== null && getComputedStyle(element).visibility !== 'hidden';
    if (!styleVisible) {
        return false;
    }
    const box = element.getBoundingClientRect();
    const x = box.left + box.width / 2;
    const y = box.top + Math.min(box.height / 2, 12);
    if (box.width === 0 || x < 0 || y < 0 || x >= window.innerWidth || y >= window.innerHeight) {
        return false;
    }
    const topmost = document.elementFromPoint(x, y);
    return topmost !== null && element.contains(topmost);
}

/** A readable message for any thrown value. */
export function describeError(error) {
    if (error instanceof Error) {
        return error.message || error.name;
    }
    if (typeof error === 'string') {
        return error;
    }
    try {
        return JSON.stringify(error);
    } catch {
        return String(error);
    }
}

/**
 * Shows a notification at the bottom of the page (inside the map area while the map is in full screen).
 *
 * - Errors stay until they are closed; other types disappear after `delayMs`.
 * - `key`: while a notification with the same key is open, it is not shown
 *   twice; with `replace: true` the open one is replaced instead.
 * - `action`: optional button `{ label, onClick }`, for example "Retry".
 */
export function showToast({ type = 'info', title = '', message = '', key = null, replace = false,
                            delayMs = 6000, action = null } = {}) {
    const area = document.getElementById('toast-area');
    if (!area) {
        console.warn('The page has no notification area. Message:', title, message);
        return null;
    }
    if (key && openToasts.has(key)) {
        if (!replace) {
            return openToasts.get(key);
        }
        removeToast(openToasts.get(key));
    }
    // Toasts that are fading out do not count; the oldest open ones make room at once.
    let open = area.querySelectorAll('.toast-note:not(.is-leaving)');
    while (open.length >= MAX_VISIBLE_TOASTS) {
        removeToast(open[0], { instant: true });
        open = area.querySelectorAll('.toast-note:not(.is-leaving)');
    }

    const toast = el('div', 'toast-note');
    toast.dataset.type = type;
    toast.setAttribute('role', type === 'error' || type === 'warning' ? 'alert' : 'status');
    toast.setAttribute('aria-atomic', 'true');
    const content = el('div', 'toast-note-body');
    if (title) {
        content.append(el('div', 'toast-note-title', title));
    }
    if (message) {
        content.append(el('div', '', message));
    }
    if (action) {
        const button = el('button', 'link-btn', action.label);
        button.type = 'button';
        button.addEventListener('click', () => {
            removeToast(toast);
            action.onClick();
        });
        content.append(button);
    }
    const close = el('button', 'btn-close');
    close.type = 'button';
    close.setAttribute('aria-label', 'Close');
    close.addEventListener('click', () => removeToast(toast));
    toast.append(icon(ICONS[type] ?? ICONS.info), content, close);

    if (key) {
        toast.dataset.key = key;
        openToasts.set(key, toast);
    }
    if (type !== 'error') {
        toast.dataset.timer = String(setTimeout(() => removeToast(toast), delayMs));
    }
    area.append(toast);
    return toast;
}

/** Closes the open notification with this key, if there is one (for example a warning that no longer applies). */
export function closeToast(key) {
    removeToast(openToasts.get(key));
}

function removeToast(toast, { instant = false } = {}) {
    if (!toast || toast.classList.contains('is-leaving')) {
        return;
    }
    clearTimeout(Number(toast.dataset.timer));
    if (toast.dataset.key && openToasts.get(toast.dataset.key) === toast) {
        openToasts.delete(toast.dataset.key);
    }
    if (instant || !toast.isConnected || document.hidden
        || window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
        toast.remove();
        return;
    }
    // A short fade before it goes.
    toast.classList.add('is-leaving');
    toast.setAttribute('aria-hidden', 'true');
    const done = () => toast.remove();
    setTimeout(done, 170);
}

let errorReportingInstalled = false;

/**
 * Shows unexpected JavaScript errors on the page. The browser still writes
 * them to its console (F12) as usual: nothing is hidden or swallowed here.
 */
export function installGlobalErrorReporting() {
    if (errorReportingInstalled) {
        return;
    }
    errorReportingInstalled = true;
    window.addEventListener('error', (event) => reportUnexpected(event.error ?? event.message));
    window.addEventListener('unhandledrejection', (event) => reportUnexpected(event.reason));
}

function reportUnexpected(reason) {
    const message = describeError(reason);
    showToast({
        type: 'error',
        title: 'Unexpected error',
        message: `${message} (the details are in the browser console, F12).`,
        key: `unexpected:${message}`,
    });
}
