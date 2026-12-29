/**
 * Profile page: picture, name, email address and account facts of the signed-in account.
 * Every change is saved by the server first; the page then shows what the server answered.
 */
import {
    cancelEmailChange, fetchProfile, removeProfilePicture, updateProfile, uploadProfilePicture,
} from '../core/api.js';
import {
    busy, checkRequired, clearErrors, EMAIL_PATTERN, fieldError, hideAlert, setUpPasswordToggles, showAlert, showError,
} from './forms.js';
import { formatDate } from '../core/format.js';
import { initials } from '../core/session.js';

const alertBox = document.getElementById('auth-alert');
const form = document.getElementById('profile-form');
const passwordGroup = document.getElementById('email-password-group');
const pictureInput = document.getElementById('picture-input');
const removeButton = document.getElementById('picture-remove');
const pending = document.getElementById('pending-email');
let user = null;

setUpPasswordToggles();
load();

async function load() {
    try {
        show(await fetchProfile());
    } catch (error) {
        showAlert(alertBox, 'danger', `Your profile could not be loaded: ${error.message}`);
    }
}

/** Fills every part of the page from the server's answer (also after each change). */
function show(profile) {
    user = profile;
    const picture = document.getElementById('profile-avatar');
    picture.replaceChildren();
    if (profile.profilePictureUrl) {
        const img = document.createElement('img');
        img.src = profile.profilePictureUrl;
        img.alt = `Profile picture of ${profile.fullName}`;
        picture.append(img);
    } else {
        picture.textContent = initials(profile.fullName);
    }
    removeButton.hidden = !profile.profilePictureUrl;
    text('profile-name', profile.fullName);
    text('profile-email', profile.email);
    text('fact-role', profile.role === 'ADMIN' ? 'Administrator' : 'User');
    text('fact-status', { ACTIVE: 'Active', PENDING: 'Waiting for email confirmation', DISABLED: 'Disabled' }[profile.status] ?? profile.status);
    text('fact-verified', profile.emailVerified ? 'Confirmed' : 'Not confirmed yet');
    document.getElementById('fact-verified').className = profile.emailVerified ? 'state-ok' : 'state-wait';
    text('fact-created', formatDate(profile.createdAt, { time: false }));
    text('fact-login', profile.lastLogin ? formatDate(profile.lastLogin) : 'First visit');
    if (!form.contains(document.activeElement)) {
        form.fullName.value = profile.fullName;
        form.email.value = profile.email;
        form.currentPassword.value = '';
        passwordGroup.hidden = true;
    }
    pending.hidden = !profile.pendingEmail;
    text('pending-email-address', profile.pendingEmail ?? '');
    // The name in the navigation follows at the next page load; update it now too.
    for (const name of document.querySelectorAll('.nav-who strong')) {
        name.textContent = profile.fullName;
    }
}

function text(id, value) {
    document.getElementById(id).textContent = value;
}

form.email.addEventListener('input', () => {
    passwordGroup.hidden = form.email.value.trim().toLowerCase() === user?.email;
});

form.addEventListener('submit', async (event) => {
    event.preventDefault();
    clearErrors(form);
    hideAlert(alertBox);
    if (!checkRequired(form, { fullName: 'Enter your full name.', email: 'Enter your email address.' })) {
        return;
    }
    const email = form.email.value.trim();
    const emailChanged = email.toLowerCase() !== user.email;
    if (emailChanged && !EMAIL_PATTERN.test(email)) {
        fieldError(form, 'email', 'Enter a valid email address, for example name@example.com.');
        return;
    }
    if (emailChanged && !form.currentPassword.value) {
        fieldError(form, 'currentPassword', 'Enter your current password to change the email address.');
        form.currentPassword.focus();
        return;
    }
    const submit = form.querySelector('[type="submit"]');
    try {
        const result = await busy(submit, 'Saving', () => updateProfile({
            fullName: form.fullName.value.trim(),
            email: emailChanged ? email : null,
            currentPassword: emailChanged ? form.currentPassword.value : null,
        }));
        form.currentPassword.value = '';
        document.activeElement?.blur();
        show(result.user);
        form.email.value = result.user.email;
        passwordGroup.hidden = true;
        showAlert(alertBox, 'success', result.message);
    } catch (error) {
        form.currentPassword.value = '';
        showError(form, alertBox, error);
    }
});

document.getElementById('pending-cancel').addEventListener('click', async (event) => {
    try {
        show(await busy(event.currentTarget, 'Cancelling', cancelEmailChange));
        showAlert(alertBox, 'info', 'The email change was cancelled. Your address stays the same.');
    } catch (error) {
        showAlert(alertBox, 'danger', error.message);
    }
});

document.getElementById('picture-choose').addEventListener('click', () => pictureInput.click());

pictureInput.addEventListener('change', async () => {
    const file = pictureInput.files[0];
    pictureInput.value = '';
    if (!file) {
        return;
    }
    hideAlert(alertBox);
    if (!['image/png', 'image/jpeg'].includes(file.type)) {
        showAlert(alertBox, 'danger', 'Only PNG and JPEG pictures can be used.');
        return;
    }
    if (file.size > 5 * 1024 * 1024) {
        showAlert(alertBox, 'danger', 'The picture is larger than 5 MB. Choose a smaller image.');
        return;
    }
    try {
        show(await busy(document.getElementById('picture-choose'), 'Uploading', () => uploadProfilePicture(file)));
        showAlert(alertBox, 'success', 'Your profile picture has been updated.');
    } catch (error) {
        showAlert(alertBox, 'danger', error.message);
    }
});

removeButton.addEventListener('click', async () => {
    hideAlert(alertBox);
    try {
        show(await busy(removeButton, 'Removing', removeProfilePicture));
        showAlert(alertBox, 'success', 'Your profile picture has been removed.');
    } catch (error) {
        showAlert(alertBox, 'danger', error.message);
    }
});
