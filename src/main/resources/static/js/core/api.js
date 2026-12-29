/**
 * Talking to the server's JSON API.
 *
 * Every request has a time limit, and every failure becomes an ApiError whose
 * message can be shown to the user:
 *   - code NETWORK_ERROR: the server could not be reached at all;
 *   - code TIMEOUT: the server did not answer in time;
 *   - otherwise the error code and message sent by the server (ApiError.java).
 */

const DEFAULT_TIMEOUT_MS = 20_000;

/**
 * The CSRF token: the server puts it in the cookie XSRF-TOKEN (readable by this site's scripts only) and
 * expects it back in the X-XSRF-TOKEN header of every request that changes data. Read fresh for every
 * request, because the server replaces it at sign-in. (The session cookie itself is HTTP-only: no script
 * can read it, and nothing about the sign-in is stored in localStorage.)
 */
function csrfToken() {
    const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]*)/);
    return match ? decodeURIComponent(match[1]) : '';
}

/** Headers every changing request needs: the CSRF token and the "sent by this site" marker. */
function changeHeaders() {
    return { 'X-Requested-With': 'XMLHttpRequest', 'X-XSRF-TOKEN': csrfToken() };
}

/** The sign-in page, returning to the current page afterwards. */
export function loginUrl(next = window.location.pathname + window.location.search + window.location.hash) {
    const page = next.replace(/^\//, '');
    return `login.html?next=${encodeURIComponent(page)}`;
}

let keepPage = false;

/** For pages with unsaved work: an ended session is reported to the caller instead of leaving the page. */
export function keepPageWhenSessionEnds() {
    keepPage = true;
}

/** On pages that need an account, an ended session leads to the sign-in page. */
function onSessionEnded(status, code) {
    if (!keepPage && status === 401 && code === 'NOT_AUTHENTICATED' && document.body?.dataset.auth === 'required') {
        window.location.assign(loginUrl());
    }
}

export class ApiError extends Error {
    constructor(message, { status = 0, code = 'UNKNOWN', details = null, cause } = {}) {
        super(message, cause === undefined ? undefined : { cause });
        this.name = 'ApiError';
        this.status = status;
        this.code = code;
        this.details = details;
    }
}

/**
 * Sends a request and lets `handle(response)` read the answer. The time limit
 * covers both: waiting for the server and reading what it sends.
 */
async function call(url, options, handle) {
    const { method = 'GET', headers = {}, body, timeoutMs = DEFAULT_TIMEOUT_MS, signal, cache = 'no-store' } = options;
    const seconds = Math.round(timeoutMs / 1000);
    const controller = new AbortController();
    const timeoutReason = new DOMException(`No answer within ${seconds} seconds`, 'TimeoutError');
    const timer = setTimeout(() => controller.abort(timeoutReason), timeoutMs);
    const forwardAbort = () => controller.abort(signal.reason);
    if (signal) {
        if (signal.aborted) {
            forwardAbort();
        } else {
            signal.addEventListener('abort', forwardAbort, { once: true });
        }
    }

    const requestHeaders = { Accept: 'application/json', ...headers };
    if (method !== 'GET' && method !== 'HEAD') {
        // The server refuses changes without these headers. Other websites cannot
        // send them to this server, which protects against cross-site requests.
        Object.assign(requestHeaders, changeHeaders());
    }

    try {
        const response = await fetch(url, {
            method,
            headers: requestHeaders,
            body,
            signal: controller.signal,
            cache,
            credentials: 'same-origin',
        });
        return await handle(response);
    } catch (error) {
        if (error instanceof ApiError) {
            throw error;
        }
        if (controller.signal.reason === timeoutReason) {
            throw new ApiError(`The server did not answer within ${seconds} seconds.`, { code: 'TIMEOUT', cause: error });
        }
        if (signal?.aborted) {
            throw error; // cancelled on purpose by the caller (AbortError)
        }
        throw new ApiError('The server could not be reached. Check your connection and try again.',
            { code: 'NETWORK_ERROR', cause: error });
    } finally {
        clearTimeout(timer);
        signal?.removeEventListener('abort', forwardAbort);
    }
}

/** Reads a JSON answer; null when the answer has no JSON body (for example 204 No Content). */
async function readJson(response) {
    const type = response.headers.get('Content-Type') ?? '';
    if (!type.includes('json')) {
        return null;
    }
    return parseJson(await response.text(), response.status);
}

function parseJson(text, status) {
    if (text === '') {
        return null;
    }
    try {
        return JSON.parse(text);
    } catch (error) {
        throw new ApiError('The server sent an answer that could not be read.',
            { status, code: 'BAD_RESPONSE', cause: error });
    }
}

function errorFrom(response, body) {
    onSessionEnded(response.status, body?.error);
    return new ApiError(body?.message ?? `The server answered with HTTP status ${response.status}.`, {
        status: response.status,
        code: body?.error ?? `HTTP_${response.status}`,
        details: body?.details ?? null,
    });
}

/** Sends a request and returns the JSON answer; throws ApiError for any failure. */
export function requestJson(url, options = {}) {
    return call(url, options, async (response) => {
        const body = await readJson(response);
        if (!response.ok) {
            throw errorFrom(response, body);
        }
        return body;
    });
}

/**
 * GET api/health. The server answers 200 when everything works and 503 when a
 * part (the database) is down; both answers describe each part.
 */
export function fetchHealth(options = {}) {
    return call('api/health', { timeoutMs: 10_000, ...options }, async (response) => {
        const body = await readJson(response);
        if ((response.status === 200 || response.status === 503) && typeof body?.status === 'string') {
            return body;
        }
        throw errorFrom(response, body);
    });
}

/** GET api/settings: the upload limits (largest file size, allowed file types). */
export function fetchSettings(options = {}) {
    return requestJson('api/settings', { timeoutMs: 10_000, ...options });
}

/** Without any upload progress for this long, the upload is given up. */
const UPLOAD_STALL_TIMEOUT_MS = 60_000;
/** Once the file has been sent, the time the server may take to check it. */
const UPLOAD_ANSWER_TIMEOUT_MS = 180_000;

/**
 * POST api/kml-files: uploads one KML file and returns the server's summary of
 * the saved file. XMLHttpRequest is used instead of fetch() because only it
 * reports upload progress.
 *
 * onProgress receives { phase: 'uploading', loaded, total } while the file is
 * sent, then { phase: 'processing' } while the server checks it.
 * Rejects with an ApiError, or with the signal's reason (an AbortError) when
 * the caller cancels.
 */
export function uploadKml(file, { onProgress = () => {}, signal } = {}) {
    return new Promise((resolve, reject) => {
        if (signal?.aborted) {
            reject(signal.reason);
            return;
        }
        const xhr = new XMLHttpRequest();
        let timer = 0;
        let timeoutMessage = null;
        const limitTime = (ms, message) => {
            clearTimeout(timer);
            timer = setTimeout(() => {
                timeoutMessage = message;
                xhr.abort();
            }, ms);
        };
        const cancel = () => xhr.abort();
        const settle = () => {
            clearTimeout(timer);
            signal?.removeEventListener('abort', cancel);
        };

        xhr.upload.addEventListener('progress', (event) => {
            limitTime(UPLOAD_STALL_TIMEOUT_MS, 'The upload stopped: no data could be sent for 60 seconds.');
            onProgress({ phase: 'uploading', loaded: event.loaded, total: event.lengthComputable ? event.total : 0 });
        });
        xhr.upload.addEventListener('load', () => {
            limitTime(UPLOAD_ANSWER_TIMEOUT_MS, 'The file was sent, but the server did not answer within 3 minutes.');
            onProgress({ phase: 'processing' });
        });
        xhr.addEventListener('load', () => {
            settle();
            try {
                const type = xhr.getResponseHeader('Content-Type') ?? '';
                const body = type.includes('json') ? parseJson(xhr.responseText, xhr.status) : null;
                if (xhr.status >= 200 && xhr.status < 300 && body) {
                    resolve(body);
                } else {
                    reject(errorFrom(xhr, body));
                }
            } catch (error) {
                reject(error);
            }
        });
        xhr.addEventListener('error', () => {
            settle();
            reject(new ApiError('The connection to the server was lost during the upload. '
                + 'Check that the application is running, then try again.', { code: 'NETWORK_ERROR' }));
        });
        xhr.addEventListener('abort', () => {
            settle();
            reject(timeoutMessage ? new ApiError(timeoutMessage, { code: 'TIMEOUT' }) : signal?.reason
                ?? new DOMException('The upload was cancelled.', 'AbortError'));
        });
        signal?.addEventListener('abort', cancel, { once: true });

        const form = new FormData();
        form.append('file', file, file.name);
        xhr.open('POST', 'api/kml-files');
        xhr.setRequestHeader('Accept', 'application/json');
        for (const [name, value] of Object.entries(changeHeaders())) { // see call() above
            xhr.setRequestHeader(name, value);
        }
        limitTime(UPLOAD_STALL_TIMEOUT_MS, 'The upload could not start: no data could be sent for 60 seconds.');
        xhr.send(form);
    });
}

// ---- Saved files ---------------------------------------------------------------------------

const filePath = (id) => `api/kml-files/${encodeURIComponent(id)}`;

/** GET api/kml-files: every saved file (oldest first) with its counts, area and visibility. */
export function fetchFiles(options = {}) {
    return requestJson('api/kml-files', options);
}

/** GET api/stats: totals over all saved files, counted by the database. */
export function fetchStats(options = {}) {
    return requestJson('api/stats', { timeoutMs: 10_000, ...options });
}

/** PATCH api/kml-files/{id}: saves whether the file is shown on the map. */
export function saveVisibility(id, visible, options = {}) {
    return requestJson(filePath(id), {
        ...options,
        method: 'PATCH',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ visible }),
    });
}

/** DELETE api/kml-files/{id}: deletes the file, its record and its placemarks. */
export function deleteFile(id, options = {}) {
    return requestJson(filePath(id), { ...options, method: 'DELETE' });
}

/** GET api/features/search: placemarks of all files whose name or description contains the text. */
export function searchFeatures(text, { limit = 20, ...options } = {}) {
    const query = new URLSearchParams({ q: text, limit: String(limit) });
    return requestJson(`api/features/search?${query}`, { timeoutMs: 10_000, ...options });
}

/** The address that downloads the original file. */
export function downloadUrl(id) {
    return `${filePath(id)}/download`;
}

/**
 * GET api/kml-files/{id}/content: the original KML file as bytes (the page
 * decodes them itself, following the encoding the file declares). The
 * browser may keep the file: a file's content never changes. With `edits`
 * (the file's editRevision, above 0 once a land of it was edited) the file
 * with the saved edits written into it; every save changes the revision.
 */
export function fetchKmlContent(id, { signal, timeoutMs = 120_000, edits = 0 } = {}) {
    const query = edits > 0 ? `?edits=${encodeURIComponent(edits)}` : '';
    return call(`${filePath(id)}/content${query}`, { signal, timeoutMs, cache: 'default', headers: { Accept: 'application/vnd.google-earth.kml+xml, application/xml;q=0.9, */*;q=0.1' } },
        async (response) => {
            if (!response.ok) {
                throw errorFrom(response, await readJson(response));
            }
            return response.arrayBuffer();
        });
}

// ---- Land information ----------------------------------------------------------------------

const landPath = (id) => `api/lands/${encodeURIComponent(id)}`;

/** GET api/lands: every analysed land polygon (name, area, file). */
export function fetchLands(options = {}) {
    return requestJson('api/lands', options);
}

/** GET api/lands/{id}: KML information and calculated measurements of one land polygon. */
export function fetchLand(id, options = {}) {
    return requestJson(landPath(id), options);
}

/** GET api/lands/{id}/boundary: every boundary point with the distance and bearing to the next. */
export function fetchBoundary(id, options = {}) {
    return requestJson(`${landPath(id)}/boundary`, { timeoutMs: 60_000, ...options });
}

/** GET api/lands/{id}/surroundings: the stored OpenStreetMap features (the server asks no one else). */
export function fetchSurroundings(id, radius, options = {}) {
    return requestJson(`${landPath(id)}/surroundings?radius=${radius}`, options);
}

/** POST api/lands/{id}/surroundings: looks the features up in OpenStreetMap when they are not stored yet. */
export function lookUpSurroundings(id, radius, { refresh = false, ...options } = {}) {
    return requestJson(`${landPath(id)}/surroundings?radius=${radius}&refresh=${refresh}`,
        { method: 'POST', timeoutMs: 150_000, ...options });
}

// ---- Land editing (details, boundary, versions) --------------------------------------------

const sendJson = (method, body) => ({ method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });

/** GET api/lands/{id}/geometry: the current boundary as GeoJSON, with its version. */
export function fetchLandGeometry(id, options = {}) {
    return requestJson(`${landPath(id)}/geometry`, { timeoutMs: 60_000, ...options });
}

/** POST api/lands/{id}/validate-geometry: the server's own check and measurements; nothing is saved. */
export function validateLandGeometry(id, geometry, options = {}) {
    return requestJson(`${landPath(id)}/validate-geometry`, { ...sendJson('POST', { geometry }), timeoutMs: 30_000, ...options });
}

/** PUT api/lands/{id}: the details entered by the user (a new version). */
export function saveLandDetails(id, { baseVersion, details, changeDescription }) {
    return requestJson(landPath(id), { ...sendJson('PUT', { baseVersion, details, changeDescription }), timeoutMs: 60_000 });
}

/** PUT api/lands/{id}/geometry: a new boundary, with the details when given, saved as one version. */
export function saveLandGeometry(id, { baseVersion, geometry, details = null, changeDescription }) {
    return requestJson(`${landPath(id)}/geometry`, { ...sendJson('PUT', { baseVersion, geometry, details, changeDescription }), timeoutMs: 60_000 });
}

/** GET api/lands/{id}/history: every saved version, newest first. */
export function fetchLandHistory(id, options = {}) {
    return requestJson(`${landPath(id)}/history`, options);
}

/** GET api/lands/{id}/history/{version}: one version with its details and boundaries. */
export function fetchLandVersion(id, version, options = {}) {
    return requestJson(`${landPath(id)}/history/${encodeURIComponent(version)}`, { timeoutMs: 60_000, ...options });
}

/** POST api/lands/{id}/restore/{version}: a new version with the details and boundary of an earlier one. */
export function restoreLandVersion(id, version, { baseVersion, changeDescription = null } = {}) {
    return requestJson(`${landPath(id)}/restore/${encodeURIComponent(version)}`,
        { ...sendJson('POST', { baseVersion, changeDescription }), timeoutMs: 60_000 });
}

/** The address of a land export: boundary.csv, land.geojson, report.pdf (with an optional query). */
export function landFileUrl(id, file) {
    return `${landPath(id)}/${file}`;
}

/** Downloads a file made by the server and saves it under `name` (errors are reported, not opened as a page). */
export function downloadBlob(url, name, options = {}) {
    return call(url, { timeoutMs: 120_000, headers: { Accept: '*/*' }, ...options }, async (response) => {
        if (!response.ok) {
            throw errorFrom(response, await readJson(response));
        }
        const blob = await response.blob();
        const link = document.createElement('a');
        link.href = URL.createObjectURL(blob);
        link.download = name;
        document.body.append(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(link.href), 60_000);
    });
}

// ---- Account -------------------------------------------------------------------------------

const json = (method, body) => ({
    method,
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
});

/** GET api/auth/session: { authenticated, user } (never an error for visitors who are not signed in).
 * The address is built from this file's own, because the error page is shown at any depth, such as /a/b/c. */
export function fetchSession(options = {}) {
    return requestJson(new URL('../../api/auth/session', import.meta.url).href, { timeoutMs: 10_000, ...options });
}

export const register = (form) => requestJson('api/auth/register', { ...json('POST', form), timeoutMs: 60_000 });
export const login = (form) => requestJson('api/auth/login', json('POST', form));
export const logout = () => requestJson('api/auth/logout', { method: 'POST' });
export const verifyEmail = (token) => requestJson('api/auth/verify-email', { ...json('POST', { token }), timeoutMs: 60_000 });
export const resendVerification = (email) => requestJson('api/auth/resend-verification', { ...json('POST', { email }), timeoutMs: 60_000 });
export const forgotPassword = (email) => requestJson('api/auth/forgot-password', { ...json('POST', { email }), timeoutMs: 60_000 });
export const validateResetToken = (token) => requestJson('api/auth/reset-password/validate', json('POST', { token }));
export const resetPassword = (form) => requestJson('api/auth/reset-password', { ...json('POST', form), timeoutMs: 60_000 });

export const fetchProfile = () => requestJson('api/users/me');
export const updateProfile = (form) => requestJson('api/users/me', { ...json('PUT', form), timeoutMs: 60_000 });
export const cancelEmailChange = () => requestJson('api/users/me/email-change', { method: 'DELETE' });
export const changePassword = (form) => requestJson('api/users/me/change-password', { ...json('PUT', form), timeoutMs: 60_000 });
export const signOutOthers = (currentPassword) => requestJson('api/users/me/sign-out-others', json('POST', { currentPassword }));
export const deleteAccount = (form) => requestJson('api/users/me', { ...json('DELETE', form), timeoutMs: 60_000 });
export const removeProfilePicture = () => requestJson('api/users/me/profile-picture', { method: 'DELETE' });

/** POST api/users/me/profile-picture (multipart field "file"). */
export function uploadProfilePicture(file) {
    const form = new FormData();
    form.append('file', file, file.name);
    return requestJson('api/users/me/profile-picture', { method: 'POST', body: form, timeoutMs: 60_000 });
}

/** The shape of every land record, for previews and the dashboard map (thinned out: never measure from it). */
export const fetchOutlines = (options = {}) => requestJson('api/lands/outlines', options);

/** Recent uploads and saved land changes, newest first. */
export const fetchActivity = (limit = 12, options = {}) => requestJson(`api/activity?limit=${limit}`, options);
