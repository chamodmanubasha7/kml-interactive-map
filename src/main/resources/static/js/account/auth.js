/**
 * The account pages for visitors: sign in, create account, forgot password, reset password and
 * verify email. Which one runs depends on <body data-page>.
 *
 * Links from emails carry a one-time token in the address (?token=…). The page reads it once, removes it
 * from the address bar and from the browser history, and keeps it only in memory until it is sent.
 */
import {
    forgotPassword, login, register, resendVerification, resetPassword, validateResetToken, verifyEmail,
} from '../core/api.js';
import {
    attachStrengthMeter, busy, checkRequired, clearErrors, EMAIL_PATTERN, emailNote, fieldError, hideAlert,
    passwordStrength, setUpPasswordToggles, showAlert, showError,
} from './forms.js';
import { currentUser, safeNext } from '../core/session.js';

const alertBox = document.getElementById('auth-alert');
const params = new URLSearchParams(window.location.search);
setUpPasswordToggles();

switch (document.body.dataset.page) {
    case 'login': setUpLogin(); break;
    case 'register': setUpRegister(); break;
    case 'forgot': setUpForgot(); break;
    case 'reset': setUpReset(); break;
    case 'verify': setUpVerify(); break;
    default: break;
}

/** Reads ?token= once and removes it from the address bar and history. */
function takeToken() {
    const token = params.get('token');
    if (token) {
        window.history.replaceState(null, '', window.location.pathname);
    }
    return token;
}

function link(href, text) {
    const a = document.createElement('a');
    a.href = href;
    a.textContent = text;
    return a;
}

function paragraph(...children) {
    const p = document.createElement('p');
    p.append(...children);
    return p;
}

// ---- Sign in --------------------------------------------------------------------------------

async function setUpLogin() {
    const form = document.getElementById('login-form');
    const next = safeNext(params.get('next'));
    const notices = {
        registered: ['success', 'Account created. We sent you an email: open its link to verify your address, then log in here.'],
        verified: ['success', 'Your email address is verified. You can log in now.'],
        reset: ['success', 'Your password has been changed. Log in with the new password.'],
        signedOut: ['info', 'You have been logged out.'],
        deleted: ['success', 'Your account and all its data have been deleted.'],
    };
    for (const [key, [type, message]] of Object.entries(notices)) {
        if (params.has(key)) {
            showAlert(alertBox, type, message);
        }
    }
    if (params.has('next') && !params.has('signedOut')) {
        showAlert(alertBox, 'info', 'Log in to open that page.');
    }
    // Already signed in (for example the back button): go on.
    if (await currentUser()) {
        window.location.replace(next);
        return;
    }

    form.addEventListener('submit', async (event) => {
        event.preventDefault();
        clearErrors(form);
        hideAlert(alertBox);
        if (!checkRequired(form, { email: 'Enter your email address.', password: 'Enter your password.' })) {
            return;
        }
        const submit = form.querySelector('[type="submit"]');
        try {
            await busy(submit, 'Logging in', () => login({
                email: form.email.value.trim(),
                password: form.password.value,
                rememberMe: form.rememberMe.checked,
            }));
            form.password.value = '';
            window.location.assign(next);
        } catch (error) {
            form.password.value = '';
            if (error.code === 'EMAIL_NOT_VERIFIED') {
                const resend = document.createElement('button');
                resend.type = 'button';
                resend.className = 'btn btn-secondary btn-sm mt-2';
                resend.textContent = 'Send a new verification link';
                resend.addEventListener('click', () => resendLink(resend, error.details?.email ?? form.email.value.trim()));
                showAlert(alertBox, 'warning', error.message, resend);
            } else if (error.code === 'INVALID_CREDENTIALS') {
                showAlert(alertBox, 'danger', error.message,
                    paragraph(link('forgot-password.html', 'Forgot your password?')));
                form.password.focus();
            } else {
                showError(form, alertBox, error);
            }
        }
    });
}

async function resendLink(button, email) {
    try {
        const result = await busy(button, 'Sending', () => resendVerification(email));
        showAlert(alertBox, 'success', result.message);
    } catch (error) {
        showAlert(alertBox, 'danger', error.message);
    }
}

// ---- Create account -------------------------------------------------------------------------

function setUpRegister() {
    const form = document.getElementById('register-form');
    attachStrengthMeter(form.password, {
        meter: form.querySelector('.pw-meter'),
        rules: form.querySelector('.pw-rules'),
        emailInput: form.email,
    });
    currentUser().then((user) => {
        if (user) {
            showAlert(alertBox, 'info', `You are logged in as ${user.email}.`, paragraph(link('dashboard.html', 'Go to your dashboard')));
        }
    });

    form.addEventListener('submit', async (event) => {
        event.preventDefault();
        clearErrors(form);
        hideAlert(alertBox);
        // Every problem is marked at once; the first one gets the focus.
        let ok = checkRequired(form, {
            fullName: 'Enter your full name.',
            email: 'Enter your email address.',
            password: 'Enter a password.',
            confirmPassword: 'Repeat the password.',
            acceptTerms: 'Tick this box to create an account.',
        });
        const mark = (name, message) => {
            if (!form.elements.namedItem(name).classList.contains('is-invalid')) {
                fieldError(form, name, message);
            }
            ok = false;
        };
        if (form.email.value.trim() && !EMAIL_PATTERN.test(form.email.value.trim())) {
            mark('email', 'Enter a valid email address, for example name@example.com.');
        }
        const strength = passwordStrength(form.password.value, form.email.value);
        if (form.password.value && !strength.ok) {
            mark('password', strength.problem || 'The password does not meet every rule listed below.');
        }
        if (form.confirmPassword.value && form.password.value !== form.confirmPassword.value) {
            mark('confirmPassword', 'The two passwords are not the same.');
        }
        if (!ok) {
            form.querySelector('.is-invalid')?.focus();
            return;
        }
        const submit = form.querySelector('[type="submit"]');
        try {
            await busy(submit, 'Creating account', () => register({
                fullName: form.fullName.value.trim(),
                email: form.email.value.trim(),
                password: form.password.value,
                confirmPassword: form.confirmPassword.value,
                acceptTerms: form.acceptTerms.checked,
            }));
            form.reset();
            window.location.assign('login.html?registered=1');
        } catch (error) {
            showError(form, alertBox, error);
        }
    });
}

// ---- Forgot password ------------------------------------------------------------------------

function setUpForgot() {
    const form = document.getElementById('forgot-form');
    form.addEventListener('submit', async (event) => {
        event.preventDefault();
        clearErrors(form);
        hideAlert(alertBox);
        if (!checkRequired(form, { email: 'Enter your email address.' })) {
            return;
        }
        if (!EMAIL_PATTERN.test(form.email.value.trim())) {
            fieldError(form, 'email', 'Enter a valid email address, for example name@example.com.');
            return;
        }
        const submit = form.querySelector('[type="submit"]');
        try {
            const result = await busy(submit, 'Sending link', () => forgotPassword(form.email.value.trim()));
            showAlert(alertBox, 'success', result.message,
                paragraph(document.createTextNode('Did not get it? Check the spam folder, wait a minute, then try again.')));
        } catch (error) {
            showError(form, alertBox, error);
        }
    });
}

// ---- Reset password -------------------------------------------------------------------------

async function setUpReset() {
    const form = document.getElementById('reset-form');
    const token = takeToken();
    attachStrengthMeter(form.password, { meter: form.querySelector('.pw-meter'), rules: form.querySelector('.pw-rules') });
    const linkProblem = (message) => {
        form.hidden = true;
        showAlert(alertBox, 'danger', message, paragraph(link('forgot-password.html', 'Ask for a new link')));
    };
    if (!token) {
        linkProblem('This page needs the link from the password reset email. Open the link from the email again.');
        return;
    }
    try {
        await validateResetToken(token);
        form.hidden = false;
        form.password.focus();
    } catch (error) {
        linkProblem(error.message);
        return;
    }
    form.addEventListener('submit', async (event) => {
        event.preventDefault();
        clearErrors(form);
        hideAlert(alertBox);
        if (!checkRequired(form, { password: 'Enter a new password.', confirmPassword: 'Repeat the new password.' })) {
            return;
        }
        const strength = passwordStrength(form.password.value);
        if (!strength.ok) {
            fieldError(form, 'password', strength.problem || 'The password does not meet every rule listed below.');
            return;
        }
        if (form.password.value !== form.confirmPassword.value) {
            fieldError(form, 'confirmPassword', 'The two passwords are not the same.');
            return;
        }
        const submit = form.querySelector('[type="submit"]');
        try {
            const result = await busy(submit, 'Saving', () => resetPassword({
                token, password: form.password.value, confirmPassword: form.confirmPassword.value,
            }));
            form.reset();
            form.hidden = true;
            if (result.emailSent === false) {
                showAlert(alertBox, 'warning', result.message + emailNote(result),
                    paragraph(link('login.html?reset=1', 'Go to log in')));
            } else {
                window.location.assign('login.html?reset=1');
            }
        } catch (error) {
            if (['TOKEN_EXPIRED', 'TOKEN_USED', 'INVALID_TOKEN'].includes(error.code)) {
                linkProblem(error.message);
            } else {
                showError(form, alertBox, error);
            }
        }
    });
}

// ---- Verify email ---------------------------------------------------------------------------

async function setUpVerify() {
    const status = document.getElementById('verify-status');
    const resendForm = document.getElementById('resend-form');
    const token = takeToken();
    const finish = (type, message, ...extra) => {
        status.hidden = true;
        showAlert(alertBox, type, message, ...extra);
    };
    resendForm.addEventListener('submit', async (event) => {
        event.preventDefault();
        clearErrors(resendForm);
        if (!EMAIL_PATTERN.test(resendForm.email.value.trim())) {
            fieldError(resendForm, 'email', 'Enter a valid email address.');
            return;
        }
        try {
            const result = await busy(resendForm.querySelector('[type="submit"]'), 'Sending',
                () => resendVerification(resendForm.email.value.trim()));
            finish('success', result.message);
        } catch (error) {
            showError(resendForm, alertBox, error);
        }
    });
    if (!token) {
        finish('info', 'Open the link from the verification email to verify your address, or ask for a new link below.');
        resendForm.hidden = false;
        return;
    }
    try {
        const result = await verifyEmail(token);
        const user = await currentUser();
        const next = user ? link('profile.html', 'Go to your profile') : link('login.html?verified=1', 'Log in');
        next.className = 'btn btn-primary mt-2';
        finish(result.emailSent === false ? 'warning' : 'success', result.message + emailNote(result), paragraph(next));
    } catch (error) {
        finish('danger', error.message);
        if (error.code !== 'EMAIL_IN_USE') {
            resendForm.hidden = false;
        }
    }
}
