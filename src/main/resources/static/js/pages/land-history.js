/** Version history is a section of Land Analysis. Old links (land-history.html#land=12&version=3) lead there. */
const old = new URLSearchParams(window.location.hash.slice(1));
const next = new URLSearchParams({ section: 'history' });
for (const key of ['land', 'version']) {
    if (old.get(key)) {
        next.set(key, old.get(key));
    }
}
window.location.replace(old.get('land') ? `land.html#${next}` : 'land.html');
