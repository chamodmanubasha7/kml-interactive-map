/**
 * Account settings: personal information summary, email verification, password, security
 * (sign out other devices) and account deletion. Sensitive actions ask for the current password.
 */
import { changePassword, deleteAccount, fetchProfile, signOutOthers } from '../core/api.js';
import { prefersReducedMotion } from '../core/motion.js';
import {
    attachStrengthMeter, busy, checkRequired, clearErrors, emailNote, fieldError, hideAlert, passwordStrength,
    setUpPasswordToggles, showAlert, showError,
} from './forms.js';

const alertBox = document.getElementById('auth-alert');
const passwordForm = document.getElementById('password-form');
const othersForm = document.getElementById('others-form');
const deleteForm = document.getElementById('delete-form');
const deleteModalElement = document.getElementById('delete-modal');
const deleteAlert = document.getElementById('delete-alert');
let user = null;

setUpPasswordToggles();
markSection();
attachStrengthMeter(passwordForm.newPassword, {
    meter: passwordForm.querySelector('.pw-meter'),
    rules: passwordForm.querySelector('.pw-rules'),
});
load();

/** Marks the section being read in the list beside the forms. */
function markSection() {
    const links = [...document.querySelectorAll('.side-nav a')];
    const headings = links.map((link) => document.querySelector(link.hash));
    const mark = (index) => links.forEach((link, i) => (i === index ? link.setAttribute('aria-current', 'true') : link.removeAttribute('aria-current')));
    let chosen = headings.findIndex((heading) => `#${heading.id}` === window.location.hash);
    const update = () => {
        const passed = headings.filter((heading) => heading.getBoundingClientRect().top < window.innerHeight * 0.35).length - 1;
        mark(chosen >= 0 ? chosen : Math.max(0, passed));
    };
    // A section near the end cannot reach the top of the window, so the clicked one stays marked until the page is scrolled by hand.
    links.forEach((link, i) => link.addEventListener('click', () => { chosen = i; update(); }));
    for (const type of ['wheel', 'touchmove', 'keydown']) {
        window.addEventListener(type, () => { chosen = -1; }, { passive: true });
    }
    window.addEventListener('scroll', update, { passive: true });
    update();
}

async function load() {
    try {
        user = await fetchProfile();
        document.getElementById('settings-name').textContent = user.fullName;
        document.getElementById('settings-email').textContent = user.email;
        const verified = document.getElementById('settings-verified');
        verified.textContent = user.emailVerified ? '(confirmed)' : '(not confirmed yet)';
        verified.className = user.emailVerified ? 'state-ok' : 'state-wait';
        document.getElementById('settings-pending').hidden = !user.pendingEmail;
        document.getElementById('settings-pending-address').textContent = user.pendingEmail ?? '';
        document.getElementById('settings-role').textContent = user.role === 'ADMIN' ? 'Administrator' : 'User';
        document.getElementById('delete-email').textContent = user.email;
    } catch (error) {
        showAlert(alertBox, 'danger', `Your account could not be loaded: ${error.message}`);
    }
}

passwordForm.addEventListener('submit', async (event) => {
    event.preventDefault();
    clearErrors(passwordForm);
    hideAlert(alertBox);
    const ok = checkRequired(passwordForm, {
        currentPassword: 'Enter your current password.',
        newPassword: 'Enter a new password.',
        confirmPassword: 'Repeat the new password.',
    });
    if (!ok) {
        return;
    }
    const strength = passwordStrength(passwordForm.newPassword.value, user?.email);
    if (!strength.ok) {
        fieldError(passwordForm, 'newPassword', strength.problem || 'The password does not meet every rule listed below.');
        return;
    }
    if (passwordForm.newPassword.value !== passwordForm.confirmPassword.value) {
        fieldError(passwordForm, 'confirmPassword', 'The two passwords are not the same.');
        return;
    }
    try {
        const result = await busy(passwordForm.querySelector('[type="submit"]'), 'Changing password', () => changePassword({
            currentPassword: passwordForm.currentPassword.value,
            newPassword: passwordForm.newPassword.value,
            confirmPassword: passwordForm.confirmPassword.value,
        }));
        passwordForm.reset();
        passwordForm.newPassword.dispatchEvent(new Event('input'));
        showAlert(alertBox, result.emailSent === false ? 'warning' : 'success', result.message + emailNote(result));
        alertBox.scrollIntoView({ block: 'center', behavior: prefersReducedMotion() ? 'auto' : 'smooth' });
    } catch (error) {
        passwordForm.currentPassword.value = '';
        showError(passwordForm, alertBox, error);
    }
});

othersForm.addEventListener('submit', async (event) => {
    event.preventDefault();
    clearErrors(othersForm);
    hideAlert(alertBox);
    if (!checkRequired(othersForm, { currentPassword: 'Enter your current password.' })) {
        return;
    }
    try {
        const result = await busy(othersForm.querySelector('[type="submit"]'), 'Logging out',
            () => signOutOthers(othersForm.currentPassword.value));
        othersForm.reset();
        showAlert(alertBox, 'success', result.message);
        alertBox.scrollIntoView({ block: 'center', behavior: prefersReducedMotion() ? 'auto' : 'smooth' });
    } catch (error) {
        othersForm.currentPassword.value = '';
        showError(othersForm, alertBox, error);
    }
});

// ---- Deletion: a dialog that explains what is lost, the password, and typing DELETE ----------

const confirmInput = deleteForm.confirmation;
const deleteButton = deleteForm.querySelector('[type="submit"]');
const updateDeleteButton = () => {
    deleteButton.disabled = confirmInput.value.trim() !== 'DELETE' || !deleteForm.currentPassword.value;
};
confirmInput.addEventListener('input', updateDeleteButton);
deleteForm.currentPassword.addEventListener('input', updateDeleteButton);
deleteModalElement.addEventListener('hidden.bs.modal', () => {
    deleteForm.reset();
    clearErrors(deleteForm);
    hideAlert(deleteAlert);
    updateDeleteButton();
});
deleteModalElement.addEventListener('shown.bs.modal', () => deleteForm.currentPassword.focus());

deleteForm.addEventListener('submit', async (event) => {
    event.preventDefault();
    clearErrors(deleteForm);
    hideAlert(deleteAlert);
    if (confirmInput.value.trim() !== 'DELETE') {
        fieldError(deleteForm, 'confirmation', 'Type DELETE (in capital letters) to confirm.');
        return;
    }
    try {
        const result = await busy(deleteButton, 'Deleting account', () => deleteAccount({
            currentPassword: deleteForm.currentPassword.value,
            confirmation: confirmInput.value.trim(),
        }));
        deleteForm.reset();
        await import('../field/store.js').then((store) => store.forgetAccount(user.id)).catch(() => {});
        if (result.emailSent === false) {
            // The account is gone; say so honestly, including that the confirmation email failed.
            document.body.dataset.auth = '';
            showAlert(deleteAlert, 'warning', result.message + emailNote(result));
            deleteButton.hidden = true;
            setTimeout(() => window.location.assign('login.html?deleted=1'), 6000);
        } else {
            window.location.assign('login.html?deleted=1');
        }
    } catch (error) {
        deleteForm.currentPassword.value = '';
        updateDeleteButton();
        showError(deleteForm, deleteAlert, error);
    }
});
