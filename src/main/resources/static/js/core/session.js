/**
 * Who is signed in, asked once per page load and shared by every script of the page.
 * Nothing is stored in the browser: the answer comes from the server session every time.
 */
import { fetchSession } from './api.js';

let pending = null;

/** Resolves to the signed-in account (UserResponse) or null; null too when the server cannot be reached. */
export function currentUser() {
    pending ??= fetchSession().then((session) => (session?.authenticated ? session.user : null), () => null);
    return pending;
}

/** Initials for the avatar placeholder: "Ana Silva" → "AS". */
export function initials(name) {
    const parts = String(name ?? '').trim().split(/\s+/).filter(Boolean);
    const letters = parts.length > 1 ? parts[0][0] + parts[parts.length - 1][0] : (parts[0] ?? '?').slice(0, 2);
    return letters.toUpperCase();
}

/** Only addresses of this site are accepted as "next" after signing in (never another website). */
export function safeNext(value, fallback = 'dashboard.html') {
    if (!value || typeof value !== 'string') {
        return fallback;
    }
    const page = value.replace(/^\/+/, '');
    if (/^[a-z][a-z0-9+.-]*:/i.test(page) || page.startsWith('\\') || /^(login|register)\.html/.test(page)) {
        return fallback;
    }
    try {
        const url = new URL(page, window.location.href);
        return url.origin === window.location.origin ? url.pathname.replace(/^\//, '') + url.search + url.hash : fallback;
    } catch {
        return fallback;
    }
}
