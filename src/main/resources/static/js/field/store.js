/**
 * What the field page keeps on the device (IndexedDB): the names and boundaries of the lands, and inspections that
 * were not sent yet. This is a waiting room, not the database: a record is removed here once the server has it.
 */
const NAME = 'kml-map-field';
const STORES = ['lands', 'queue', 'drafts'];

function open() {
    return new Promise((resolve, reject) => {
        const request = window.indexedDB.open(NAME, 1);
        request.onupgradeneeded = () => STORES.forEach((s) => request.result.createObjectStore(s, { keyPath: 'key' }));
        request.onsuccess = () => resolve(request.result);
        request.onerror = () => reject(request.error);
        request.onblocked = () => reject(new Error('Another tab blocks the storage of this page. Close it and try again.'));
    });
}

async function run(store, mode, work) {
    const db = await open();
    try {
        return await new Promise((resolve, reject) => {
            const tx = db.transaction(store, mode);
            const request = work(tx.objectStore(store));
            tx.oncomplete = () => resolve(request?.result);
            tx.onerror = () => reject(tx.error);
            tx.onabort = () => reject(tx.error ?? new Error('The browser did not store the record.'));
        });
    } finally {
        db.close();
    }
}

/** The lands of the account, for work without a connection. Only the last signed-in account is kept. */
export const keepLands = (user, lands) => run('lands', 'readwrite', (s) => { s.clear(); return s.put({ key: 'last', user, lands, at: new Date().toISOString() }); });
export const keptLands = () => run('lands', 'readonly', (s) => s.get('last'));
export const forgetLands = () => run('lands', 'readwrite', (s) => s.clear());

export const putRecord = (record) => run('queue', 'readwrite', (s) => s.put(record));
export const dropRecord = (key) => run('queue', 'readwrite', (s) => s.delete(key));
export const recordsOf = async (userId) => (await run('queue', 'readonly', (s) => s.getAll())).filter((r) => r.userId === userId).sort((a, b) => a.savedAt.localeCompare(b.savedAt));

export const putDraft = (userId, draft) => run('drafts', 'readwrite', (s) => s.put({ key: String(userId), ...draft }));
export const getDraft = (userId) => run('drafts', 'readonly', (s) => s.get(String(userId)));
export const dropDraft = (userId) => run('drafts', 'readwrite', (s) => s.delete(String(userId)));

/** After an account is deleted: nothing of it stays on the device. Records of other accounts are kept. */
export async function forgetAccount(userId) {
    await forgetLands();
    await dropDraft(userId);
    for (const record of await recordsOf(userId)) {
        await dropRecord(record.key);
    }
}

/** Works too where crypto.randomUUID is missing (pages without HTTPS). */
export function newId() {
    if (window.crypto.randomUUID) {
        return window.crypto.randomUUID();
    }
    const b = window.crypto.getRandomValues(new Uint8Array(16));
    b[6] = (b[6] & 0x0f) | 0x40;
    b[8] = (b[8] & 0x3f) | 0x80;
    const hex = [...b].map((x) => x.toString(16).padStart(2, '0')).join('');
    return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}
