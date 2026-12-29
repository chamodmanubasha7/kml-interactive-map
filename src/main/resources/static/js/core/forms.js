/** Small building blocks for forms, dialogs and lists. Text from users is always set as text, never as HTML. */
import { describeError, el, icon, showToast } from './ui.js';

let count = 0;

/**
 * One labelled input. {@code type}: text, textarea, select, switch or any input type.
 * {@code options} of a select: [value, text] pairs.
 */
export function field({ name, label, type = 'text', value = '', options = [], hint = null, required = false, ...rest }) {
    count += 1;
    const id = `f-${count}`;
    const box = el('div', type === 'switch' ? 'form-check form-switch field' : 'field');
    const input = el(type === 'textarea' ? 'textarea' : type === 'select' ? 'select' : 'input',
        type === 'switch' ? 'form-check-input' : type === 'select' ? 'form-select' : type === 'range' ? 'form-range' : 'form-control');
    if (type === 'switch') {
        input.type = 'checkbox';
        input.setAttribute('role', 'switch');
        input.checked = Boolean(value);
    } else if (type === 'select') {
        input.append(...options.map(([v, text]) => new Option(text, v, false, String(v) === String(value))));
    } else {
        if (type !== 'textarea') {
            input.type = type;
        }
        if (type !== 'file') {
            input.value = value ?? '';
        }
    }
    input.id = id;
    input.name = name;
    input.required = required;
    for (const [key, v] of Object.entries(rest)) {
        input.setAttribute(key.toLowerCase(), v);
    }
    const caption = el('label', type === 'switch' ? 'form-check-label' : 'form-label', label);
    caption.htmlFor = id;
    box.append(...(type === 'switch' ? [input, caption] : [caption, input]));
    if (hint) {
        const note = el('div', 'form-text', hint);
        note.id = `${id}-hint`;
        input.setAttribute('aria-describedby', note.id);
        box.append(note);
    }
    box.input = input;
    return box;
}

/** Runs {@code task} while the button shows that it works. Errors are shown, not swallowed. */
export async function busy(trigger, task, { title = 'That did not work', rethrow = false } = {}) {
    const before = [...trigger.childNodes];
    const spinner = el('span', 'spinner-border spinner-border-sm');
    spinner.setAttribute('aria-hidden', 'true');
    trigger.disabled = true;
    trigger.setAttribute('aria-busy', 'true');
    if (!trigger.classList.contains('icon-btn')) {
        trigger.prepend(spinner);
    }
    try {
        return await task();
    } catch (error) {
        if (rethrow) {
            throw error;
        }
        console.warn(title, error);
        showToast({ type: 'error', title, message: describeError(error), key: title, replace: true });
        return undefined;
    } finally {
        trigger.disabled = false;
        trigger.removeAttribute('aria-busy');
        trigger.replaceChildren(...before);
    }
}

/**
 * A dialog with a form. {@code onSubmit} gets the values; when it fails, the reason is shown and the dialog stays open.
 * Resolves to what onSubmit returned, or null when the dialog was closed.
 */
export function openForm({ title, text = null, fields = [], submit = 'Save', danger = false, wide = false, onSubmit }) {
    return new Promise((resolve) => {
        count += 1;
        const opener = document.activeElement;
        const dialog = el('div', 'modal fade');
        dialog.tabIndex = -1;
        dialog.setAttribute('aria-labelledby', `d-${count}`);
        const frame = el('div', `modal-dialog modal-dialog-centered modal-dialog-scrollable${wide ? ' modal-lg' : ''}`);
        const form = el('form', 'modal-content');
        const head = el('div', 'modal-header');
        const h = el('h2', 'modal-title', title);
        h.id = `d-${count}`;
        const close = el('button', 'btn-close');
        close.type = 'button';
        close.dataset.bsDismiss = 'modal';
        close.setAttribute('aria-label', 'Close');
        head.append(h, close);
        const body = el('div', 'modal-body form-stack');
        if (text) {
            body.append(...[text].flat().map((t) => (t instanceof Node ? t : el('p', '', t))));
        }
        const parts = fields.map((f) => (f instanceof Node ? f : field(f)));
        const problem = el('div', 'notice is-error');
        problem.setAttribute('role', 'alert');
        problem.hidden = true;
        body.append(...parts, problem);
        const foot = el('div', 'modal-footer');
        const cancel = el('button', 'btn btn-secondary', 'Cancel');
        cancel.type = 'button';
        cancel.dataset.bsDismiss = 'modal';
        const go = el('button', `btn ${danger ? 'btn-danger' : 'btn-primary'}`, submit);
        go.type = 'submit';
        foot.append(cancel, go);
        form.append(head, body, foot);
        frame.append(form);
        dialog.append(frame);
        (document.fullscreenElement ?? document.body).append(dialog);
        const modal = new window.bootstrap.Modal(dialog);
        let result = null;
        form.addEventListener('submit', async (event) => {
            event.preventDefault();
            problem.hidden = true;
            const values = Object.fromEntries([...form.elements].filter((e) => e.name)
                .map((e) => [e.name, e.type === 'checkbox' ? e.checked : e.type === 'file' ? [...e.files] : e.value.trim()]));
            try {
                result = await busy(go, () => onSubmit(values), { rethrow: true }) ?? true;
                modal.hide();
            } catch (error) {
                problem.textContent = describeError(error);
                problem.hidden = false;
            }
        });
        dialog.addEventListener('shown.bs.modal', () => (danger ? cancel : form.querySelector('.modal-body :is(input, select, textarea):not([type=hidden])') ?? go).focus());
        dialog.addEventListener('hidden.bs.modal', () => {
            modal.dispose();
            dialog.remove();
            opener?.isConnected && opener.focus({ preventScroll: true });
            resolve(result);
        });
        modal.show();
    });
}

export const confirmAction = ({ title, text, action, onConfirm }) => openForm({ title, text, submit: action, danger: true, onSubmit: onConfirm });

export function notice(text, kind = '') {
    const box = el('div', `notice ${kind}`);
    box.append(text);
    return box;
}

export function loading(text) {
    const line = el('p', 'loading-line');
    line.setAttribute('role', 'status');
    const spinner = el('span', 'spinner-border spinner-border-sm');
    spinner.setAttribute('aria-hidden', 'true');
    line.append(spinner, text);
    return line;
}

/** A failed load inside a panel, with a way to go on. */
export function failure(text, error, retry) {
    const box = el('div', 'notice is-error');
    box.setAttribute('role', 'alert');
    box.append(el('p', '', `${text} ${describeError(error)}`));
    if (retry) {
        const b = el('button', 'btn btn-secondary btn-sm mt-2', 'Try again');
        b.type = 'button';
        b.addEventListener('click', retry);
        box.append(b);
    }
    return box;
}

/** Where a value comes from. The five kinds are never mixed up on the site. */
const ORIGINS = {
    user: ['bi-person', 'Entered by a user'], calculated: ['bi-calculator', 'Calculated'], external: ['bi-cloud', 'External source'],
    official: ['bi-patch-check', 'Officially verified'], ai: ['bi-stars', 'Written by AI'],
};
export function origin(kind, detail = null) {
    const [iconName, text] = ORIGINS[kind];
    const tag = el('span', `origin is-${kind}`);
    tag.append(icon(iconName), detail ? `${text}: ${detail}` : text);
    return tag;
}

/** A row of choices of which one is on. */
export function choices(label, options, value, onChange) {
    const box = el('div', 'segments');
    box.setAttribute('role', 'group');
    box.setAttribute('aria-label', label);
    const set = (v) => [...box.children].forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.value === String(v))));
    for (const [v, text] of options) {
        const b = el('button', 'segment', text);
        b.type = 'button';
        b.dataset.value = v;
        b.addEventListener('click', () => { set(v); onChange(v); });
        box.append(b);
    }
    set(value);
    box.set = set;
    return box;
}
