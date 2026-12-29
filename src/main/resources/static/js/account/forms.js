/**
 * Shared behaviour of the account forms: field errors from the server, busy buttons,
 * show/hide password, the password strength meter, and status messages.
 * Passwords and tokens only ever live in the form fields and in memory: nothing is
 * written to localStorage, sessionStorage or the address bar.
 */

/** The rules the server checks (PasswordPolicy.java); the meter shows the same list. */
export const PASSWORD_RULES = [
    { id: 'length', label: 'At least 10 characters', missing: 'more characters', test: (p) => [...p].length >= 10 },
    { id: 'upper', label: 'A capital letter', missing: 'a capital letter', test: (p) => /\p{Lu}/u.test(p) },
    { id: 'lower', label: 'A small letter', missing: 'a small letter', test: (p) => /\p{Ll}/u.test(p) },
    { id: 'digit', label: 'A number', missing: 'a number', test: (p) => /\p{Nd}/u.test(p) },
    { id: 'symbol', label: 'A symbol, such as ! or #', missing: 'a symbol', test: (p) => /[^\p{L}\p{Nd}]/u.test(p) },
];

const COMMON = new Set(['password', 'password1', 'password12', 'password123', 'password1234', 'passw0rd', 'p@ssword',
    'p@ssw0rd', 'qwerty', 'qwertyuiop', 'qwerty123', '123456789', '1234567890', 'iloveyou', 'welcome', 'welcome1',
    'welcome123', 'letmein', 'admin', 'administrator', 'changeme', 'abc123']);

/** 0 (empty) to 4 (strong), and whether every rule is met. */
export function passwordStrength(password, email = '') {
    if (!password) {
        return { score: 0, ok: false, label: '' };
    }
    const met = PASSWORD_RULES.filter((rule) => rule.test(password)).length;
    const lower = password.toLowerCase();
    const local = String(email).split('@')[0].toLowerCase();
    const common = COMMON.has(lower) || COMMON.has(lower.replace(/[^a-z0-9@]/g, '').replace(/\d+$/, ''));
    const containsEmail = local.length >= 4 && lower.includes(local);
    const tooLong = new TextEncoder().encode(password).length > 72;
    const ok = met === PASSWORD_RULES.length && !common && !containsEmail && !tooLong;
    let score = Math.max(1, Math.min(3, met - 2));
    if (ok) {
        score = [...password].length >= 14 ? 4 : 3;
    }
    if (common || containsEmail) {
        score = 1;
    }
    const label = ['', 'Weak', 'Fair', 'Good', 'Strong'][score];
    const problem = tooLong ? 'Use at most 72 bytes.' : common ? 'This password is too common.'
        : containsEmail ? 'Do not use your email address in the password.' : '';
    return { score, ok, label, problem };
}

/** Connects a password input to its meter (.pw-meter) and rule list (.pw-rules). */
export function attachStrengthMeter(input, { meter, rules, emailInput } = {}) {
    if (rules) {
        rules.replaceChildren(...PASSWORD_RULES.map((rule) => {
            const li = document.createElement('li');
            li.dataset.rule = rule.id;
            li.textContent = rule.label;
            return li;
        }));
    }
    const update = () => {
        const value = input.value;
        const result = passwordStrength(value, emailInput?.value ?? '');
        if (meter) {
            meter.dataset.score = String(result.score);
            const missing = PASSWORD_RULES.filter((rule) => !rule.test(value)).map((rule) => rule.missing);
            meter.querySelector('.pw-meter-label').textContent = !value ? ''
                : missing.length ? `${result.label}. Still needs ${missing.join(', ')}.` : `${result.label}. ${result.problem}`.trim();
        }
        if (rules) {
            for (const rule of PASSWORD_RULES) {
                rules.querySelector(`[data-rule="${rule.id}"]`).classList.toggle('is-met', rule.test(value));
            }
        }
    };
    input.addEventListener('input', update);
    emailInput?.addEventListener('input', update);
    update();
    return update;
}

/** Every .pw-toggle button shows or hides the password of the input before it. */
export function setUpPasswordToggles(root = document) {
    for (const button of root.querySelectorAll('.pw-toggle')) {
        const input = button.parentElement.querySelector('input');
        button.addEventListener('click', () => {
            const show = input.type === 'password';
            input.type = show ? 'text' : 'password';
            button.setAttribute('aria-pressed', String(show));
            button.setAttribute('aria-label', show ? 'Hide password' : 'Show password');
            button.querySelector('.bi').className = `bi ${show ? 'bi-eye-slash' : 'bi-eye'}`;
        });
    }
}

/** Removes every error mark of the form. */
export function clearErrors(form) {
    for (const input of form.querySelectorAll('.is-invalid')) {
        input.classList.remove('is-invalid');
        input.removeAttribute('aria-invalid');
    }
    for (const feedback of form.querySelectorAll('.invalid-feedback[data-for]')) {
        feedback.textContent = '';
    }
}

/** Marks one field as wrong with a message (the field's name attribute). */
export function fieldError(form, name, message) {
    const input = form.elements.namedItem(name);
    if (!(input instanceof HTMLElement)) {
        return false;
    }
    input.classList.add('is-invalid');
    input.setAttribute('aria-invalid', 'true');
    const feedback = form.querySelector(`.invalid-feedback[data-for="${name}"]`);
    if (feedback) {
        feedback.textContent = message;
    }
    return true;
}

/**
 * Shows an ApiError: on its field when the server named one (details.field), otherwise in the alert.
 * Returns true when it was shown on a field.
 */
export function showError(form, alertBox, error) {
    const field = error?.details?.field;
    if (field && fieldError(form, field, error.message)) {
        form.elements.namedItem(field)?.focus();
        hideAlert(alertBox);
        return true;
    }
    showAlert(alertBox, 'danger', error.message);
    return false;
}

/** Shows a message box (type: success, danger, info, warning) with optional extra nodes. */
export function showAlert(box, type, message, ...extra) {
    if (!box) {
        return;
    }
    box.className = `auth-alert is-${type}`;
    const icon = document.createElement('i');
    icon.className = `bi ${{ success: 'bi-check-circle-fill', danger: 'bi-exclamation-octagon-fill',
        warning: 'bi-exclamation-triangle-fill', info: 'bi-info-circle-fill' }[type]}`;
    icon.setAttribute('aria-hidden', 'true');
    const text = document.createElement('div');
    const p = document.createElement('p');
    p.textContent = message;
    text.append(p, ...extra);
    box.replaceChildren(icon, text);
    box.hidden = false;
    box.setAttribute('role', type === 'danger' ? 'alert' : 'status');
}

export function hideAlert(box) {
    if (box) {
        box.hidden = true;
    }
}

/** Disables the button with a spinner while `task` runs; returns the task's result. */
export async function busy(button, text, task) {
    const original = button.innerHTML;
    button.disabled = true;
    button.setAttribute('aria-busy', 'true');
    const spinner = document.createElement('span');
    spinner.className = 'spinner-border spinner-border-sm me-2';
    spinner.setAttribute('aria-hidden', 'true');
    button.replaceChildren(spinner, document.createTextNode(text));
    try {
        return await task();
    } finally {
        button.innerHTML = original;
        button.disabled = false;
        button.removeAttribute('aria-busy');
    }
}

/** Checks required fields in the browser first (the server checks everything again). */
export function checkRequired(form, fields) {
    let first = null;
    for (const [name, message] of Object.entries(fields)) {
        const input = form.elements.namedItem(name);
        const empty = input.type === 'checkbox' ? !input.checked : !input.value.trim();
        if (empty) {
            fieldError(form, name, message);
            first ??= input;
        }
    }
    first?.focus();
    return first === null;
}

export const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/;

/** Sentence for an email that could not be sent with an action that succeeded. */
export function emailNote(result) {
    return result?.emailSent === false ? ` Note: the email about this could not be sent (${result.emailProblem})` : '';
}
