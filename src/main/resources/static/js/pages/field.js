/**
 * Field inspections, made for a phone in one hand. Every inspection is first kept on the device and then sent; it
 * leaves the device only after the server has confirmed it, with all its photographs. A record that is sent twice
 * (a weak connection) is stored once, because each has its own number.
 * Address: field.html#land=12
 */
import { ApiError, fetchLandGeometry, fetchOutlines, fetchSession, fetchSettings, keepPageWhenSessionEnds, loginUrl } from '../core/api.js';
import { busy, choices, confirmAction, field, notice } from '../core/forms.js';
import { formatDate, formatLatLng, plural } from '../core/format.js';
import { fetchAllLands, fetchRights, saveInspection, uploadDocument } from '../core/platform.js';
import { currentUser } from '../core/session.js';
import { button, describeError, el, formatSize, iconButton, installGlobalErrorReporting, showToast } from '../core/ui.js';
import { dropDraft, dropRecord, getDraft, keepLands, keptLands, newId, putDraft, putRecord, recordsOf } from '../field/store.js';
import { createMiniMap } from '../map/mini-map.js';

installGlobalErrorReporting();
keepPageWhenSessionEnds(); // unsent work stays on the page

const byId = (id) => document.getElementById(id);
const MAX_PHOTO = 40 * 1024 * 1024;
let user = null;          // { id, fullName }
let signedIn = false;     // the server knows this session
let lands = [];           // [{ id, name, coordinates (MultiPolygon) }]
let inputs = null;
let condition = '';
let observations = [];    // { text, latitude, longitude, accuracy, altitude, at }
let photos = [];          // { clientId, name, blob }
let mini = null;
let landLayer = null;
let pins = null;
let sending = false;
let drafting = 0;

buildForm();
start();

async function start() {
    byId('state').replaceChildren(notice('Loading your lands…'));
    const [session, kept] = await Promise.all([currentUser(), keptLands().catch(() => null)]);
    signedIn = Boolean(session);
    if (session) {
        user = { id: session.id, fullName: session.fullName };
        try {
            lands = await loadLands();
            await keepLands(user, lands).catch((error) => console.warn('The lands were not kept on the device.', error));
        } catch (error) {
            console.warn('The lands could not be loaded.', error);
            lands = kept?.user.id === user.id ? kept.lands : [];
            if (!lands.length) {
                byId('state').replaceChildren(notice(`Your lands could not be loaded. ${describeError(error)}`, 'is-error'));
                return;
            }
        }
    } else if (kept) {
        ({ user, lands } = kept);
    } else {
        const n = notice('Log in once with a connection. After that this page also works without one. ', 'is-warning');
        n.append(link(loginUrl(), 'Log in'));
        byId('state').replaceChildren(n);
        return;
    }
    if (!lands.length) {
        const n = notice('You have no land you may edit yet. ');
        n.append(link('files.html', 'Upload a file'));
        byId('state').replaceChildren(n);
        return;
    }
    const wanted = Number(new URLSearchParams(window.location.hash.slice(1)).get('land'));
    inputs.land.replaceChildren(...lands.map((l) => new Option(l.name, l.id)));
    inputs.land.value = lands.some((l) => l.id === wanted) ? wanted : lands[0].id;
    byId('form').hidden = false;
    const settings = signedIn ? await fetchSettings().catch(() => null) : null;
    mini = createMiniMap(byId('field-map'), { provider: settings?.imagery });
    pins = window.L.layerGroup().addTo(mini.map);
    await takeDraft(wanted);
    showLand();
    showState();
    await showWaiting();
    keepPage();
    send();
}

function link(href, text) {
    const a = el('a', '', text);
    a.href = href;
    return a;
}

/** Lands the account may edit, with the boundaries for the map without a connection. */
async function loadLands() {
    const [all, outlines] = await Promise.all([fetchAllLands(), fetchOutlines()]);
    const shapes = new Map(outlines.map((o) => [o.id, o.coordinates]));
    const out = [];
    const shared = [];
    for (const l of all) {
        (l.own ? out : shared).push({ id: l.id, name: l.name ?? `Unnamed polygon (${l.reference})`, coordinates: shapes.get(l.id) ?? null });
    }
    await Promise.all(shared.slice(0, 50).map(async (l) => {
        const [rights, { geometry }] = await Promise.all([fetchRights(l.id), fetchLandGeometry(l.id)]);
        if (rights.canEdit) {
            out.push({ ...l, name: `${l.name}, shared`, coordinates: geometry.type === 'Polygon' ? [geometry.coordinates] : geometry.coordinates });
        }
    }));
    return out;
}

// ---- The form -------------------------------------------------------------------------------------------------

function buildForm() {
    const land = field({ name: 'land', label: 'Land', type: 'select' });
    const title = field({ name: 'title', label: 'Title', required: true, maxlength: 150, placeholder: 'For example: Fence on the north side', autocomplete: 'off' });
    const at = field({ name: 'at', label: 'Date and time', type: 'datetime-local', required: true });
    const notes = field({ name: 'notes', label: 'Notes (optional)', type: 'textarea', rows: 5, maxlength: 5000 });
    const state = el('div', 'field');
    const label = el('span', 'form-label d-block', 'Condition of the land (optional)');
    const segments = choices('Condition of the land', [['', 'Not noted'], ['GOOD', 'Good'], ['FAIR', 'Fair'], ['POOR', 'Poor']], '', (v) => { condition = v; draft(); });
    state.append(label, segments);
    byId('fields').append(land, title, at, state, notes);
    inputs = { land: land.input, title: title.input, at: at.input, notes: notes.input, condition: segments };
    inputs.at.value = local(new Date());
    inputs.land.addEventListener('change', () => { history.replaceState(null, '', `#land=${inputs.land.value}`); showLand(); });
    byId('form').addEventListener('input', draft);
    byId('form').addEventListener('submit', save);
    byId('add-observation').addEventListener('click', () => { observations.push({ text: '' }); showObservations(); byId('observations').lastElementChild.querySelector('textarea').focus(); });
    for (const id of ['camera', 'gallery']) {
        byId(id).addEventListener('change', (event) => { addPhotos([...event.target.files]); event.target.value = ''; });
    }
    byId('send-all').addEventListener('click', (event) => busy(event.currentTarget, () => send(true)));
    window.addEventListener('online', reconnect);
    window.addEventListener('offline', showState);
}

/** Back online: only the account whose records these are may send them. */
async function reconnect() {
    if (!user) {
        return;
    }
    const session = await fetchSession().catch(() => null);
    signedIn = Boolean(session?.authenticated && session.user.id === user.id);
    showState();
    if (signedIn) {
        document.dispatchEvent(new CustomEvent('account:back', { detail: session.user }));
        send();
    }
}

/** A date in the form of a datetime-local input, in the time of the device. */
function local(date) {
    return new Date(date.getTime() - date.getTimezoneOffset() * 60_000).toISOString().slice(0, 16);
}

function showLand() {
    landLayer?.remove();
    const land = lands.find((l) => l.id === Number(inputs.land.value));
    if (!land?.coordinates || !mini) {
        return;
    }
    const rings = window.L.GeoJSON.coordsToLatLngs(land.coordinates, 2);
    landLayer = window.L.featureGroup([window.L.polygon(rings, { color: '#1d1d1f', weight: 5, opacity: 0.7, fill: false }), window.L.polygon(rings, { color: '#ffffff', weight: 2.5, fillOpacity: 0.06 })]).addTo(mini.map);
    mini.map.invalidateSize();
    mini.map.fitBounds(landLayer.getBounds(), { padding: [24, 24], maxZoom: 18, animate: false });
}

function showObservations() {
    pins?.clearLayers();
    byId('observations').replaceChildren(...observations.map((o, i) => {
        const li = el('li');
        const text = el('textarea', 'form-control');
        text.rows = 2;
        text.maxLength = 1000;
        text.value = o.text;
        text.placeholder = 'What do you see here?';
        text.setAttribute('aria-label', `Observation ${i + 1}`);
        text.addEventListener('input', () => { o.text = text.value; });
        const row = el('div', 'button-row');
        const place = o.latitude !== undefined;
        row.append(button(place ? 'Measure again' : 'Add my position', 'btn btn-secondary btn-sm', 'bi-crosshair', (event) => busy(event.currentTarget, () => locate(o), { title: 'Your position is not known' })));
        if (place) {
            row.append(el('small', '', `${formatLatLng(o.latitude, o.longitude, 5)}, within ${Math.round(o.accuracy)} m`));
            if (pins) {
                const at = [o.latitude, o.longitude];
                window.L.circle(at, { radius: o.accuracy, color: '#b8741a', weight: 1, fillOpacity: 0.1, interactive: false }).addTo(pins);
                window.L.circleMarker(at, { radius: 7, color: '#ffffff', weight: 2, fillColor: '#b8741a', fillOpacity: 1 }).bindTooltip(`Observation ${i + 1}`).addTo(pins);
            }
        }
        row.append(iconButton('bi-trash', `Remove observation ${i + 1}`, () => { observations.splice(i, 1); showObservations(); draft(); }, { danger: true }));
        li.append(text, row);
        return li;
    }));
}

/** The best position of up to 12 seconds: a phone gets more accurate while it listens. */
function locate(o) {
    return new Promise((resolve, reject) => {
        if (!window.isSecureContext || !navigator.geolocation) {
            reject(new Error('The browser gives positions only to pages opened with https.'));
            return;
        }
        let best = null;
        let watch = null;
        const done = (error) => {
            clearTimeout(timer);
            navigator.geolocation.clearWatch(watch);
            if (!best) {
                reject(new Error(error?.code === 1 ? 'Allow this site to use your position in the settings of the browser.' : 'The device found no position. Try again under open sky.'));
                return;
            }
            Object.assign(o, { latitude: best.coords.latitude, longitude: best.coords.longitude, accuracy: best.coords.accuracy, altitude: best.coords.altitude ?? null, at: new Date(best.timestamp).toISOString() });
            resolve();
            queueMicrotask(() => { showObservations(); draft(); });
        };
        const timer = setTimeout(done, 12_000);
        watch = navigator.geolocation.watchPosition((p) => {
            best = !best || p.coords.accuracy < best.coords.accuracy ? p : best;
            if (best.coords.accuracy <= 8) {
                done();
            }
        }, (error) => (error.code === 1 || error.code === 2) && !best && done(error), { enableHighAccuracy: true, maximumAge: 0, timeout: 11_000 });
    });
}

function addPhotos(files) {
    for (const f of files) {
        if (!['image/jpeg', 'image/png'].includes(f.type) || f.size > MAX_PHOTO) {
            showToast({ type: 'warning', title: `${f.name} was not added`, message: f.size > MAX_PHOTO ? 'A photograph may have up to 40 MB.' : 'Use a JPEG or PNG picture.' });
        } else {
            photos.push({ clientId: newId(), name: f.name || 'photo.jpg', blob: f });
        }
    }
    showPhotos();
    draft();
}

function showPhotos() {
    byId('photos').querySelectorAll('img').forEach((i) => URL.revokeObjectURL(i.src));
    byId('photos').replaceChildren(...photos.map((p, i) => {
        const box = el('div', 'photo');
        const img = el('img');
        img.src = URL.createObjectURL(p.blob);
        img.alt = p.name;
        box.append(img, iconButton('bi-x-lg', `Remove ${p.name}`, () => { photos.splice(i, 1); showPhotos(); draft(); }));
        return box;
    }));
}

// ---- Draft: a reload or a closed tab does not lose the form ----------------------------------------------------------

function draft() {
    clearTimeout(drafting);
    drafting = setTimeout(() => putDraft(user.id, { land: Number(inputs.land.value), title: inputs.title.value, at: inputs.at.value, notes: inputs.notes.value, condition, observations, photos })
        .catch((error) => console.warn('The draft was not kept.', error)), 500);
}

async function takeDraft(wanted) {
    const d = await getDraft(user.id).catch(() => null);
    if (!d || !(d.title || d.notes || d.observations.length || d.photos.length)) {
        return;
    }
    if (!wanted && lands.some((l) => l.id === d.land)) {
        inputs.land.value = d.land;
    }
    inputs.title.value = d.title;
    inputs.at.value = d.at;
    inputs.notes.value = d.notes;
    condition = d.condition;
    inputs.condition.set(condition);
    ({ observations, photos } = d);
    showObservations();
    showPhotos();
    byId('announcer').textContent = 'Your unfinished inspection was restored.';
}

function clearForm() {
    clearTimeout(drafting);
    inputs.title.value = '';
    inputs.notes.value = '';
    inputs.at.value = local(new Date());
    condition = '';
    inputs.condition.set('');
    observations = [];
    photos = [];
    showObservations();
    showPhotos();
    return dropDraft(user.id).catch(() => {});
}

// ---- Saving and sending ------------------------------------------------------------------------------------------------

async function save(event) {
    event.preventDefault();
    for (const [input, text] of [[inputs.title, 'Give the inspection a title.'], [inputs.at, 'Enter the date and time.']]) {
        input.setCustomValidity(input.value.trim() ? '' : text);
        input.addEventListener('input', () => input.setCustomValidity(''), { once: true });
        if (!input.reportValidity()) {
            return;
        }
    }
    await busy(byId('save'), async () => {
        const land = lands.find((l) => l.id === Number(inputs.land.value));
        const key = newId();
        const seen = observations.map((o) => ({ ...o, text: o.text.trim() })).filter((o) => o.text || o.latitude !== undefined).map((o) => ({ ...o, text: o.text || 'Position' }));
        await putRecord({
            key, userId: user.id, savedAt: new Date().toISOString(), landId: land.id, landName: land.name, serverId: null, problem: null, photos: [...photos],
            inspection: { clientId: key, inspectedAt: new Date(inputs.at.value).toISOString(), title: inputs.title.value.trim(), condition: condition || null, notes: inputs.notes.value.trim() || null, observations: seen, recordedOffline: !navigator.onLine || !signedIn },
        });
        await clearForm();
        await showWaiting();
    }, { title: 'The inspection could not be kept on this device' });
    window.scrollTo({ top: 0 });
    await send(true);
}

/** Sends what waits, one record after the other. What fails stays on the device with the reason. */
async function send(tell = false) {
    if (sending || !user) {
        return;
    }
    const records = await recordsOf(user.id);
    if (!records.length) {
        return;
    }
    if (!navigator.onLine || !signedIn) {
        if (tell) {
            showToast({ type: 'info', title: 'Kept on this device', message: 'It is sent when this page is open, you are logged in and there is a connection.', key: 'send', replace: true });
        }
        return;
    }
    sending = true;
    let sent = 0;
    try {
        for (const r of records) {
            try {
                if (!r.serverId) {
                    r.serverId = (await saveInspection(r.landId, r.inspection)).id;
                    r.problem = null;
                    await putRecord(r);
                }
                while (r.photos.length) {
                    const p = r.photos[0];
                    await uploadDocument(r.landId, { file: new File([p.blob], p.name, { type: p.blob.type }), kind: 'PHOTO', inspectionId: r.serverId, clientId: p.clientId });
                    r.photos.shift();
                    await putRecord(r);
                    await showWaiting();
                }
                await dropRecord(r.key);
                sent += 1;
            } catch (error) {
                r.problem = describeError(error);
                await putRecord(r);
                if (error instanceof ApiError && error.status === 401) {
                    signedIn = false;
                    showState();
                    break;
                }
                if (!(error instanceof ApiError) || !error.status || error.status >= 500) {
                    break; // no connection or no server: the others would fail too
                }
            }
        }
    } finally {
        sending = false;
    }
    await showWaiting();
    if (sent) {
        showToast({ type: 'success', title: sent === 1 ? 'Inspection sent' : `${sent} inspections sent`, message: 'The server has saved everything.', key: 'send', replace: true,
            action: { label: 'Open it', onClick: () => { window.location.href = `intel.html#land=${records[0].landId}&tool=inspections`; } } });
    }
}

async function showWaiting() {
    const records = await recordsOf(user.id);
    byId('waiting').hidden = !records.length;
    byId('waiting-list').replaceChildren(...records.map((r) => {
        const li = el('li');
        const words = el('div');
        const size = r.photos.reduce((sum, p) => sum + p.blob.size, 0);
        words.append(el('strong', '', r.inspection.title), el('small', '', `${r.landName}, ${formatDate(r.inspection.inspectedAt)}${r.photos.length ? `, ${plural(r.photos.length, 'photo')} to send (${formatSize(size)})` : ''}`));
        if (r.problem) {
            words.append(el('small', 'is-problem', r.problem));
        }
        li.append(words, iconButton('bi-trash', `Delete ${r.inspection.title} from this device`, () => confirmAction({ title: 'Delete this record from the device?', text: r.serverId ? 'The inspection itself is already on the server. The photographs that were not sent are lost.' : 'It was never sent. It cannot be brought back.',
            action: 'Delete', onConfirm: async () => { await dropRecord(r.key); await showWaiting(); } }), { danger: true }));
        return li;
    }));
}

// ---- Without a connection ------------------------------------------------------------------------------------------------

function showState(complete = null) {
    const parts = [];
    if (!navigator.onLine) {
        parts.push(notice(`No connection. Inspections are kept on this device for ${user.fullName} and sent later; the map shows only the boundary.`, 'is-warning'));
    } else if (!signedIn) {
        const n = notice('Log in to send what is kept on this device. ', 'is-warning');
        n.append(link(loginUrl(), 'Log in'));
        parts.push(n);
    }
    if (!window.isSecureContext) {
        parts.push(notice('This address does not use https, so the browser offers no position and no work without a connection.', 'is-warning'));
    } else if (complete === false) {
        parts.push(notice('This page could not be kept on the device completely. It needs a connection.', 'is-warning'));
    } else if (complete && navigator.onLine) {
        parts.push(notice('Ready for work without a connection: this page and the boundaries of your lands are on this device.'));
    }
    byId('state').replaceChildren(...parts);
}

/** Asks the service worker to keep this page and everything it loaded. */
async function keepPage() {
    if (!('serviceWorker' in navigator) || !window.isSecureContext || !navigator.onLine || !signedIn) {
        return;
    }
    try {
        navigator.serviceWorker.addEventListener('message', (event) => event.data?.type === 'kept' && showState(event.data.complete));
        await navigator.serviceWorker.register('/field-worker.js', { scope: '/field' });
        const worker = (await navigator.serviceWorker.ready).active;
        const loaded = performance.getEntriesByType('resource').map((r) => r.name).filter((n) => n.startsWith(window.location.origin));
        worker.postMessage({ type: 'keep', urls: [...new Set([`${window.location.origin}/field.html`, ...loaded])] });
    } catch (error) {
        console.warn('The page was not kept for work without a connection.', error);
        showState(false);
    }
}
