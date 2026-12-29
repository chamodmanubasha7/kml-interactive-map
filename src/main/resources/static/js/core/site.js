/**
 * Behaviour shared by every page: the navigation (signed-in or visitor links, phone menu, profile menu)
 * and tooltips. Without JavaScript the navigation is a plain list of links.
 */
import { logout } from './api.js';
import { currentUser, initials } from './session.js';
import { initTooltips } from './tooltip.js';

const nav = document.querySelector('.nav-bar');
const page = document.body.dataset.page;
// Error pages use absolute links, the other pages relative ones.
const base = document.querySelector('.nav-logo')?.getAttribute('href') === '/' ? '/' : '';

initTooltips();
document.addEventListener('visibilitychange', () => document.documentElement.classList.toggle('is-away', document.hidden));
if (nav) {
    markCurrentPage(nav);
    setUpGlide(nav.querySelector('.nav-main'));
    setUpFlyout(nav.querySelector('#nav-more'), nav.querySelector('#nav-more > button'), nav.querySelector('#nav-workspace'));
    setUpPhoneMenu();
    setUpHeroBar();
    showAccount();
}

function markCurrentPage(root) {
    for (const link of root.querySelectorAll('[data-page]')) {
        if (link.dataset.page === page) {
            link.setAttribute('aria-current', 'page');
            link.closest('.nav-more')?.classList.add('is-here');
        }
    }
}

/** The soft marker behind the links rests on the current page and follows the pointer or the keyboard. */
function setUpGlide(list) {
    if (!list) {
        return;
    }
    list.querySelectorAll('li').forEach((item, i) => item.style.setProperty('--i', i));
    const glide = document.createElement('li');
    glide.className = 'nav-glide';
    glide.setAttribute('role', 'presentation');
    glide.setAttribute('aria-hidden', 'true');
    list.append(glide);
    const move = (link) => {
        glide.style.opacity = link ? '1' : '0';
        if (link) {
            glide.style.translate = `${link.offsetLeft + (link.offsetParent === list ? 0 : link.parentElement.offsetLeft)}px`;
            glide.style.width = `${link.offsetWidth}px`;
        }
    };
    const hold = (target) => target.closest('.nav-main > li')?.querySelector(':scope > .nav-link');
    const rest = () => move(list.querySelector(':scope > li > [aria-current="page"], .is-here > .nav-link'));
    list.addEventListener('pointerover', (event) => event.pointerType === 'mouse' && hold(event.target) && move(hold(event.target)));
    list.addEventListener('pointerleave', rest);
    list.addEventListener('focusin', (event) => move(hold(event.target)));
    list.addEventListener('focusout', rest);
    window.addEventListener('resize', rest, { passive: true });
    rest();
    document.fonts?.ready.then(rest);
}

/** On the homepage the bar is transparent over the opening image and solid once the page is scrolled. */
function setUpHeroBar() {
    const marker = document.querySelector('[data-nav-marker]');
    if (!marker || !('IntersectionObserver' in window)) {
        nav.classList.add('is-solid');
        return;
    }
    new IntersectionObserver(([entry]) => nav.classList.toggle('is-solid', !entry.isIntersecting)).observe(marker);
}

/** One button on phones. The open menu keeps the keyboard focus, and Escape closes it. */
function setUpPhoneMenu() {
    const toggle = nav.querySelector('.nav-toggle');
    const menu = nav.querySelector('.nav-menu');
    const icon = toggle.querySelector('.bi');
    const others = () => [...document.body.children].filter((child) => child !== nav && child.tagName !== 'SCRIPT');
    const setOpen = (open, returnFocus = false) => {
        if (open === nav.classList.contains('is-open')) {
            return;
        }
        nav.classList.toggle('is-open', open);
        toggle.setAttribute('aria-expanded', String(open));
        toggle.setAttribute('aria-label', open ? 'Close menu' : 'Open menu');
        icon.className = `bi ${open ? 'bi-x-lg' : 'bi-list'}`;
        document.documentElement.style.overflow = open ? 'hidden' : '';
        others().forEach((child) => { child.inert = open; });
        if (open) {
            menu.querySelector('a:not([hidden] *), button:not([hidden] *)')?.focus();
        } else if (returnFocus) {
            toggle.focus();
        }
    };
    toggle.addEventListener('click', () => setOpen(!nav.classList.contains('is-open')));
    nav.addEventListener('keydown', (event) => {
        if (!nav.classList.contains('is-open')) {
            return;
        }
        if (event.key === 'Escape') {
            setOpen(false, true);
        } else if (event.key === 'Tab') {
            const items = [...nav.querySelectorAll('a, button')].filter((item) => item.checkVisibility?.() ?? item.offsetParent);
            const edge = event.shiftKey ? items[0] : items[items.length - 1];
            if (document.activeElement === edge) {
                event.preventDefault();
                (event.shiftKey ? items[items.length - 1] : items[0]).focus();
            }
        }
    });
    menu.addEventListener('click', (event) => event.target.closest('a') && setOpen(false));
    window.matchMedia('(min-width: 1000px)').addEventListener('change', (query) => query.matches && setOpen(false));
}

// The field page can be opened without a connection; the account is known once the connection is back.
document.addEventListener('account:back', (event) => !nav.querySelector('#nav-profile-menu') && showAccount(event.detail));

async function showAccount(known = null) {
    const user = known ?? await currentUser();
    for (const list of nav.querySelectorAll('[data-for]')) {
        list.hidden = (list.dataset.for === 'user') !== Boolean(user);
    }
    if (user) {
        renderProfileMenu(user);
        renderBell();
        document.dispatchEvent(new CustomEvent('account:ready', { detail: user }));
    }
}

function renderProfileMenu(user) {
    const slot = nav.querySelector('#nav-profile');
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'nav-link nav-profile';
    button.setAttribute('aria-expanded', 'false');
    button.setAttribute('aria-controls', 'nav-profile-menu');
    const label = document.createElement('span');
    label.className = 'visually-hidden';
    label.textContent = `Profile menu, ${user.fullName}`;
    const arrow = document.createElement('i');
    arrow.className = 'bi bi-chevron-down';
    arrow.setAttribute('aria-hidden', 'true');
    button.append(avatar(user), label, arrow);

    const menu = document.createElement('div');
    menu.className = 'nav-flyout';
    menu.id = 'nav-profile-menu';
    menu.hidden = true;
    const who = document.createElement('div');
    who.className = 'nav-who';
    const name = document.createElement('strong');
    name.textContent = user.fullName;
    const email = document.createElement('small');
    email.textContent = user.email;
    who.append(name, email);
    menu.append(who);
    for (const [href, text, id] of [['profile.html', 'Profile', 'profile'], ['settings.html', 'Settings', 'settings'],
    ]) {
        const a = document.createElement('a');
        a.href = `${base}${href}`;
        a.textContent = text;
        a.dataset.page = id;
        menu.append(a);
    }
    const out = document.createElement('button');
    out.type = 'button';
    out.textContent = 'Log out';
    out.addEventListener('click', async () => {
        out.disabled = true;
        out.textContent = 'Logging out…';
        try {
            await logout();
            try {
                window.sessionStorage.clear(); // the remembered map position belongs to this account
            } catch { /* storage is switched off: nothing was remembered */ }
            // The names and boundaries kept for field work belong to this account; records not sent yet stay.
            await import('../field/store.js').then((store) => store.forgetLands()).catch(() => {});
            window.location.assign(`${base}login.html?signedOut=1`);
        } catch (error) {
            out.disabled = false;
            out.textContent = `Not logged out: ${error.message} Try again`;
        }
    });
    menu.append(out);
    markCurrentPage(menu);
    slot.replaceChildren(button, menu);

    [...menu.children].forEach((child, i) => child.style.setProperty('--i', i + 6));
    setUpFlyout(slot, button, menu);
}

/** A button that opens a small panel under itself: closed by Escape, by a click elsewhere or by leaving it with Tab. */
function setUpFlyout(slot, button, menu, onOpen = () => {}) {
    const setOpen = (open) => {
        menu.hidden = !open;
        button.setAttribute('aria-expanded', String(open));
        if (open) {
            onOpen();
        }
    };
    button.addEventListener('click', () => setOpen(menu.hidden));
    slot.addEventListener('focusout', (event) => event.relatedTarget && !slot.contains(event.relatedTarget) && setOpen(false));
    document.addEventListener('pointerdown', (event) => !slot.contains(event.target) && setOpen(false));
    slot.addEventListener('keydown', (event) => {
        if (event.key === 'Escape' && !menu.hidden && button.offsetParent) {
            event.stopPropagation();
            setOpen(false);
            button.focus();
        }
    });
}

/** What other people did in shared projects: a bell with the number of new messages. */
async function renderBell() {
    const slot = nav.querySelector('#nav-bell');
    if (!slot) {
        return;
    }
    const { fetchNotifications, readNotifications } = await import('./platform.js');
    let messages;
    try {
        messages = await fetchNotifications();
    } catch (error) {
        console.warn('The notifications could not be loaded.', error);
        return;
    }
    const make = (tag, className, text = '') => Object.assign(document.createElement(tag), { className, textContent: text });
    const button = make('button', 'nav-link nav-bell');
    button.type = 'button';
    button.setAttribute('aria-expanded', 'false');
    button.setAttribute('aria-controls', 'nav-messages');
    const glyph = make('i', 'bi bi-bell');
    glyph.setAttribute('aria-hidden', 'true');
    const label = make('span', 'visually-hidden');
    const badge = make('span', 'nav-badge');
    badge.setAttribute('aria-hidden', 'true');
    button.append(glyph, label, badge);
    const menu = make('div', 'nav-flyout nav-messages');
    menu.id = 'nav-messages';
    menu.hidden = true;
    const all = make('a', 'nav-all', '');
    all.href = `${base}projects.html#notifications`;
    const draw = () => {
        label.textContent = messages.unread ? `Notifications, ${messages.unread} new` : 'Notifications';
        all.textContent = messages.unread ? `All notifications (${messages.unread} new)` : 'All notifications';
        badge.textContent = messages.unread > 9 ? '9+' : String(messages.unread);
        badge.hidden = !messages.unread;
        menu.replaceChildren(...messages.items.slice(0, 6).map((n) => {
            // Links are made by the server; anything that is not one of our pages stays plain text.
            const ours = /^[a-z-]+\.html(#[\w=&-]*)?$/.test(n.link ?? '');
            const row = make(ours ? 'a' : 'p', n.readAt ? '' : 'is-new', n.message);
            if (ours) {
                row.href = `${base}${n.link}`;
            }
            return row;
        }), ...(messages.items.length ? [] : [make('p', '', 'Nothing yet. Invitations, comments and decisions appear here.')]), all);
    };
    draw();
    slot.replaceChildren(button, menu);
    setUpFlyout(slot, button, menu, () => {
        if (messages.unread) { // seen now; the marks stay until the panel is opened again
            readNotifications().then(() => { messages = { unread: 0, items: messages.items.map((n) => ({ ...n, readAt: n.readAt ?? 'now' })) }; badge.hidden = true; label.textContent = 'Notifications'; })
                .catch((error) => console.warn('The notifications were not marked as read.', error));
        }
    });
    document.addEventListener('notifications:read', () => { messages = { unread: 0, items: messages.items.map((n) => ({ ...n, readAt: n.readAt ?? 'now' })) }; draw(); });
}

/** The profile picture, or the initials when there is none. */
function avatar(user) {
    const span = document.createElement('span');
    span.className = 'avatar';
    span.setAttribute('aria-hidden', 'true');
    if (user.profilePictureUrl) {
        const img = document.createElement('img');
        img.src = user.profilePictureUrl;
        img.alt = '';
        span.append(img);
    } else {
        span.textContent = initials(user.fullName);
    }
    return span;
}
