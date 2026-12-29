/**
 * How KML features are drawn: colours, sizes, clustering and labels.
 *
 * These are display preferences of this browser only (a few bytes), so they
 * are kept in localStorage. The KML files and their data are always stored on
 * the server; changing a style never changes a file or its coordinates.
 */

const STORAGE_KEY = 'kmlmap.style';

export const DEFAULT_STYLE = Object.freeze({
    useKmlStyles: false,       // use the colours written in the KML files instead of the ones below
    pointColor: '#c8452f',
    pointSize: 1,              // 0.75 to 1.75 times the normal marker size
    lineColor: '#dd6b20',
    lineWidth: 4,
    polygonStroke: '#234b36',  // drawn white on satellite imagery, where dark green would disappear
    polygonFill: '#a3b59a',
    polygonOpacity: 0.18,
    cluster: true,             // group nearby points into numbered circles
    labels: false,             // always show the names next to the features
});

/**
 * Colour themes: only colours and the fill opacity, the other settings stay.
 */
export const STYLE_PRESETS = Object.freeze({
    standard: Object.freeze({
        pointColor: DEFAULT_STYLE.pointColor, lineColor: DEFAULT_STYLE.lineColor, polygonStroke: DEFAULT_STYLE.polygonStroke,
        polygonFill: DEFAULT_STYLE.polygonFill, polygonOpacity: DEFAULT_STYLE.polygonOpacity,
    }),
    blue: Object.freeze({
        pointColor: '#e5484d', lineColor: '#e8590c', polygonStroke: '#0a6ee0', polygonFill: '#3d8bf2', polygonOpacity: 0.15,
    }),
});

/** The theme whose colours the style has, or null when the colours were chosen one by one. */
export function presetOf(style) {
    return Object.entries(STYLE_PRESETS).find(([, preset]) => Object.entries(preset)
        .every(([key, value]) => String(style[key]).toLowerCase() === String(value).toLowerCase()))?.[0] ?? null;
}

/** The boundary colour to draw: the standard green becomes white on satellite imagery so it stays visible. */
export function boundaryColor(style, onImagery) {
    return onImagery && style.polygonStroke === DEFAULT_STYLE.polygonStroke ? '#ffffff' : style.polygonStroke;
}

const COLOR = /^#[0-9a-f]{6}$/i;

/** A complete, valid style: unknown keys are dropped and wrong values replaced by the defaults. */
export function normalizeStyle(value) {
    const style = { ...DEFAULT_STYLE };
    if (!value || typeof value !== 'object') {
        return style;
    }
    for (const key of ['pointColor', 'lineColor', 'polygonStroke', 'polygonFill']) {
        if (typeof value[key] === 'string' && COLOR.test(value[key])) {
            style[key] = value[key].toLowerCase();
        }
    }
    const number = (key, min, max) => {
        const n = Number(value[key]);
        if (Number.isFinite(n) && n >= min && n <= max) {
            style[key] = n;
        }
    };
    number('pointSize', 0.75, 1.75);
    number('lineWidth', 1, 12);
    number('polygonOpacity', 0, 1);
    for (const key of ['useKmlStyles', 'cluster', 'labels']) {
        if (typeof value[key] === 'boolean') {
            style[key] = value[key];
        }
    }
    return style;
}

export function isColor(value) {
    return typeof value === 'string' && COLOR.test(value);
}

export function loadStyle() {
    try {
        const saved = window.localStorage.getItem(STORAGE_KEY);
        return normalizeStyle(saved ? JSON.parse(saved) : null);
    } catch (error) {
        console.warn('The saved map style could not be read; the default style is used.', error);
        return { ...DEFAULT_STYLE };
    }
}

export function saveStyle(style) {
    try {
        window.localStorage.setItem(STORAGE_KEY, JSON.stringify(normalizeStyle(style)));
    } catch (error) {
        console.warn('The map style could not be saved in this browser.', error);
    }
    window.dispatchEvent(new CustomEvent('kmlmap:stylechange', { detail: normalizeStyle(style) }));
}

/**
 * Connects the style form: every change is applied at once (onChange) and
 * remembered; "Reset" restores the defaults.
 */
export function bindStyleForm(form, initial, onChange) {
    let style = normalizeStyle(initial);
    const fields = form.elements;

    const render = () => {
        for (const [key, value] of Object.entries(style)) {
            const field = fields.namedItem(key);
            if (!field) {
                continue;
            }
            if (field.type === 'checkbox') {
                field.checked = value;
            } else {
                field.value = String(value);
            }
            const output = form.querySelector(`output[for="${field.id}"]`);
            if (!output) {
                continue;
            }
            output.textContent = key === 'polygonOpacity' ? `${Math.round(value * 100)} %`
                : key === 'pointSize' ? `${Math.round(value * 100)} %` : `${value} px`;
        }
        const theme = presetOf(style);
        for (const button of form.querySelectorAll('[data-preset]')) {
            button.setAttribute('aria-pressed', String(button.dataset.preset === theme));
        }
    };

    const read = () => {
        const next = {};
        for (const key of Object.keys(DEFAULT_STYLE)) {
            const field = fields.namedItem(key);
            if (field) {
                next[key] = field.type === 'checkbox' ? field.checked
                    : field.type === 'range' ? Number(field.value) : field.value;
            }
        }
        return normalizeStyle(next);
    };

    let frame = 0;
    const apply = () => {
        style = read();
        render();
        cancelAnimationFrame(frame);
        frame = requestAnimationFrame(() => {
            saveStyle(style);
            onChange(style);
        });
    };
    form.addEventListener('input', apply);
    form.addEventListener('change', apply);
    form.addEventListener('submit', (event) => event.preventDefault());
    for (const button of form.querySelectorAll('[data-preset]')) {
        button.addEventListener('click', () => {
            style = normalizeStyle({ ...style, ...STYLE_PRESETS[button.dataset.preset] });
            render();
            saveStyle(style);
            onChange(style);
        });
    }
    form.querySelector('[data-action="reset-style"]')?.addEventListener('click', () => {
        style = { ...DEFAULT_STYLE };
        render();
        saveStyle(style);
        onChange(style);
    });
    render();
    return { get: () => style };
}
