/** Requests of the land intelligence pages. Every permission is checked again by the server. */
import { requestJson } from './api.js';

const send = (method, url, body, timeoutMs = 30_000) => requestJson(url, {
    method, timeoutMs, ...(body === undefined ? {} : { headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) }),
});
const post = (url, body, timeoutMs) => send('POST', url, body, timeoutMs);
const put = (url, body, timeoutMs) => send('PUT', url, body, timeoutMs);
const remove = (url) => send('DELETE', url);
const get = (url, timeoutMs = 30_000) => requestJson(url, { timeoutMs });
const land = (id) => `api/lands/${encodeURIComponent(id)}`;
const project = (id) => `api/projects/${encodeURIComponent(id)}`;

/** Address parameters without the empty ones. */
export function query(values) {
    const params = new URLSearchParams();
    for (const [name, value] of Object.entries(values)) {
        if (value !== null && value !== undefined && value !== '' && value !== false) {
            params.set(name, String(value));
        }
    }
    return params.toString();
}

function form(values) {
    const data = new FormData();
    for (const [name, value] of Object.entries(values)) {
        if (value !== null && value !== undefined) {
            data.append(name, value);
        }
    }
    return data;
}

// ---- Portfolio, bookmarks, searches ---------------------------------------------------------------
export const fetchPortfolio = () => get('api/portfolio');
export const fetchPortfolioLands = (filters = {}, options = {}) => requestJson(`api/portfolio/lands?${query(filters)}`, { timeoutMs: 30_000, ...options });
export const fetchIssues = () => get('api/portfolio/issues', 120_000);
export const setBookmark = (id, on) => send(on ? 'PUT' : 'DELETE', `${land(id)}/bookmark`);
export const fetchSearches = () => get('api/portfolio/searches');
export const saveSearch = (name, filters) => post('api/portfolio/searches', { name, filters });
export const deleteSearch = (id) => remove(`api/portfolio/searches/${id}`);

/** All lands the account may see (own and shared), up to {@code max}. */
export async function fetchAllLands(filters = {}, max = 2000) {
    const lands = [];
    for (let page = 0; lands.length < max; page += 1) {
        const answer = await fetchPortfolioLands({ sort: 'name', ...filters, page, size: 200 });
        lands.push(...answer.lands);
        if (lands.length >= answer.total || answer.lands.length === 0) {
            break;
        }
    }
    return lands;
}

// ---- Analysis of one land ---------------------------------------------------------------------------
export const fetchRights = (id) => get(`${land(id)}/rights`);
export const fetchNeighbours = (id, radius, tolerance) => get(`${land(id)}/neighbours?radius=${radius}&tolerance=${tolerance}`, 60_000);
export const fetchAccess = (id, radius) => get(`${land(id)}/access?radius=${radius}`, 60_000);
export const fetchTerrain = (id) => get(`${land(id)}/terrain`);
export const analyseTerrain = (id) => post(`${land(id)}/terrain`, undefined, 120_000);
export const fetchProfile = (id, line) => post(`${land(id)}/terrain/profile`, { line }, 60_000);
export const fetchEnvironment = (id) => get(`${land(id)}/environment`);
export const lookUpEnvironment = (id) => post(`${land(id)}/environment`, undefined, 150_000);
export const runOperation = (request) => post('api/geometry/operations', request, 60_000);
export const saveAsFile = (request) => post('api/geometry/files', request, 60_000);
export const fetchTimeline = (id) => get(`${land(id)}/timeline`);

// ---- Documents, plans, inspections ------------------------------------------------------------------
export const fetchDocuments = (id) => get(`${land(id)}/documents`);
export const uploadDocument = (id, { file, kind, inspectionId = null, clientId = null }) =>
    requestJson(`${land(id)}/documents`, { method: 'POST', timeoutMs: 180_000, body: form({ file, kind, inspectionId, clientId }) });
export const deleteDocument = (id) => remove(`api/documents/${id}`);
export const documentUrl = (id) => `api/documents/${id}/original`;
export const pageUrl = (id, page = 1, small = false) => `api/documents/${id}/pages/${page}${small ? '?small=true' : ''}`;
export const fetchOverlays = (id) => get(`${land(id)}/overlays`);
export const fitPlan = (documentId, page, controlPoints) => post(`api/documents/${documentId}/pages/${page}/fit`, { controlPoints });
export const savePlan = (documentId, page, request) => put(`api/documents/${documentId}/pages/${page}/overlay`, request);
export const setPlanOpacity = (id, opacity) => send('PATCH', `api/overlays/${id}`, { opacity });
export const deletePlan = (id) => remove(`api/overlays/${id}`);
export const fetchInspections = (id) => get(`${land(id)}/inspections`);
export const saveInspection = (id, inspection) => post(`${land(id)}/inspections`, inspection);
export const deleteInspection = (id, inspectionId) => remove(`${land(id)}/inspections/${inspectionId}`);

// ---- Import and export --------------------------------------------------------------------------------
export const importFile = (file, { epsg = null, closeTracks = false, trial = false } = {}) =>
    requestJson('api/imports', { method: 'POST', timeoutMs: 180_000, body: form({ file, epsg, closeTracks, trial }) });
export const fetchImports = () => get('api/imports');
export const importSourceUrl = (fileId) => `api/imports/${encodeURIComponent(fileId)}/source`;
export const fetchExports = () => get('api/exports');

// ---- Working together -----------------------------------------------------------------------------------
export const fetchProjects = () => get('api/projects');
export const fetchProject = (id) => get(project(id));
export const createProject = (request) => post('api/projects', request);
export const updateProject = (id, request) => put(project(id), request);
export const deleteProject = (id) => remove(project(id));
export const addLands = (id, landIds) => post(`${project(id)}/lands`, { landIds });
export const removeLand = (id, landId) => remove(`${project(id)}/lands/${landId}`);
export const assignLand = (id, landId, userId) => put(`${project(id)}/lands/${landId}/assignee`, { userId });
export const setRole = (id, userId, role) => put(`${project(id)}/members/${userId}`, { role });
export const removeMember = (id, userId) => remove(`${project(id)}/members/${userId}`);
export const invite = (id, email, role) => post(`${project(id)}/invitations`, { email, role }, 60_000);
export const withdrawInvitation = (id, invitationId) => remove(`${project(id)}/invitations/${invitationId}`);
export const acceptInvitation = (token) => post('api/invitations/accept', { token });
export const fetchComments = (id) => get(`${land(id)}/comments`);
export const addComment = (id, comment) => post(`${land(id)}/comments`, comment);
export const deleteComment = (id, commentId) => remove(`${land(id)}/comments/${commentId}`);
export const fetchLinks = (id) => get(`${land(id)}/links`);
export const createLink = (id, label, days) => post(`${land(id)}/links`, { label, days });
export const withdrawLink = (id, linkId) => remove(`${land(id)}/links/${linkId}`);
export const openSharedLink = (token) => post('api/links/open', { token });
export const fetchLandProposals = (id) => get(`${land(id)}/proposals`);
export const proposeBoundary = (id, proposal) => post(`${land(id)}/proposals`, proposal, 60_000);
export const fetchProposals = () => get('api/proposals');
export const decideProposal = (id, approve, note) => post(`api/proposals/${id}/decision`, { approve, note }, 60_000);
export const fetchNotifications = () => get('api/notifications');
export const readNotifications = () => post('api/notifications/read');

// ---- Map workspace ----------------------------------------------------------------------------------------
export const fetchMapLayers = () => get('api/map/layers');
export const fetchImageryArchive = () => get('api/map/imagery-archive', 30_000);
export const fetchViews = () => get('api/map/views');
export const saveView = (view) => post('api/map/views', view);
export const deleteView = (id) => remove(`api/map/views/${id}`);
export const fetchAnnotations = () => get('api/map/annotations');
export const saveAnnotation = (annotation) => (annotation.id ? put(`api/map/annotations/${annotation.id}`, annotation) : post('api/map/annotations', annotation));
export const deleteAnnotation = (id) => remove(`api/map/annotations/${id}`);

// ---- Questions -----------------------------------------------------------------------------------------------
export const fetchAssistant = () => get('api/assistant');
export const askQuestion = (id, question, ai) => post(`${land(id)}/questions`, { question, ai }, 120_000);
