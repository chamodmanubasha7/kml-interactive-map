/**
 * The base maps and the imagery providers behind them: only configuration,
 * no map code. To change a provider, change it here (or choose another one
 * with IMAGERY_PROVIDER in .env); map-view.js builds the layers from this.
 *
 * Each base map is one or more tile layers drawn on top of each other:
 *   { url, options }  Leaflet tile layer options: maxNativeZoom (the provider's
 *                     last level; beyond it the tiles are enlarged), attribution
 *                     (HTML: the provider's required credit line), tileSize ...
 * `probe` is one tile of a keyed provider, fetched once to read the answer's status
 * (a refused key). `metadata: 'esri'` marks Esri World Imagery, whose capture date, resolution
 * and deepest available level are looked up for the map centre.
 *
 * Satellite imagery is a mosaic of photographs taken on different dates: it is
 * never live, and its date and sharpness differ from place to place.
 */

const link = (href, text) => `<a href="${href}" target="_blank" rel="noopener noreferrer">${text}</a>`;

const OSM = `&copy; ${link('https://www.openstreetmap.org/copyright', 'OpenStreetMap')} contributors`;
const ESRI_SERVER = 'https://server.arcgisonline.com/ArcGIS/rest/services';
const ESRI_KEYED = 'https://ibasemaps-api.arcgis.com/arcgis/rest/services';
const ESRI_POWERED = `Powered by ${link('https://www.esri.com/', 'Esri')}`;

/** The Esri metadata service: capture date, resolution and levels of the imagery at a point. */
export const ESRI_IMAGERY_SERVICE = `${ESRI_SERVER}/World_Imagery/MapServer`;

/** Place names, borders and roads for the "Hybrid" map (transparent tiles over the imagery). */
const ESRI_LABELS = Object.freeze([
    {
        url: `${ESRI_SERVER}/Reference/World_Transportation/MapServer/tile/{z}/{y}/{x}`,
        options: { maxNativeZoom: 19, attribution: 'Roads: Esri, HERE, Garmin, &copy; OpenStreetMap contributors' },
    },
    {
        url: `${ESRI_SERVER}/Reference/World_Boundaries_and_Places/MapServer/tile/{z}/{y}/{x}`,
        options: { maxNativeZoom: 19, attribution: 'Labels: Esri, HERE, Garmin, &copy; OpenStreetMap contributors' },
    },
]);

/**
 * The satellite imagery providers. Each returns { name, source, imagery, hybrid }
 * for the provider settings the server sends (GET /api/settings → imagery).
 */
const PROVIDERS = {
    esri(settings) {
        const token = settings?.apiKey ? `?token=${encodeURIComponent(settings.apiKey)}` : '';
        const imagery = {
            url: `${token ? ESRI_KEYED : ESRI_SERVER}/World_Imagery/MapServer/tile/{z}/{y}/{x}${token}`,
            options: {
                // Most of the world has imagery to level 18 or 19; some cities to 23. The deepest level
                // at the map centre is read from Esri's metadata, so no "Map data not yet available" tiles appear.
                maxNativeZoom: 19,
                attribution: `${ESRI_POWERED} | Imagery: Esri, Vantor, Earthstar Geographics, and the GIS User Community`,
            },
        };
        // With a key, one tile is fetched first to tell a refused key from a network problem.
        const probe = token ? `${ESRI_KEYED}/World_Imagery/MapServer/tile/0/0/0${token}` : null;
        return { name: 'Esri World Imagery', source: 'esri', imagery: [imagery], hybrid: [imagery, ...ESRI_LABELS], metadata: 'esri', probe };
    },
    maptiler(settings) {
        const key = encodeURIComponent(settings?.apiKey ?? '');
        const credit = `${link('https://www.maptiler.com/copyright/', '&copy; MapTiler')} ${OSM}`;
        const layer = (map) => ({
            url: `https://api.maptiler.com/maps/${map}/256/{z}/{x}/{y}.jpg?key=${key}`,
            options: { maxNativeZoom: 20, attribution: credit },
        });
        // MapTiler answers a refused key with an error picture (HTTP 403) that the browser shows as a tile,
        // so one tile is fetched first to read the status.
        const probe = `https://api.maptiler.com/maps/satellite/256/0/0/0.jpg?key=${key}`;
        return { name: 'MapTiler Satellite', source: 'maptiler', imagery: [layer('satellite')], hybrid: [layer('hybrid')], metadata: null, probe };
    },
    custom(settings) {
        const credit = document.createElement('span');
        credit.textContent = String(settings?.attribution ?? ''); // plain text from the server: escaped
        const imagery = {
            url: String(settings?.url ?? ''),
            options: { maxNativeZoom: Number(settings?.maxNativeZoom) || 19, attribution: credit.innerHTML },
        };
        return { name: 'Satellite imagery', source: 'custom', imagery: [imagery], hybrid: [imagery, ...ESRI_LABELS], metadata: null, probe: null };
    },
};

/** The provider for the server's settings; Esri World Imagery when they are missing or unusable. */
export function imageryProvider(settings) {
    const build = PROVIDERS[settings?.provider];
    if (!build || (settings.provider === 'custom' && !String(settings.url ?? '').startsWith('https://'))
        || (settings.provider === 'maptiler' && !settings.apiKey)) {
        return PROVIDERS.esri(null);
    }
    return build(settings);
}

/**
 * The base maps for one imagery provider. `group: 'main'` maps are the four
 * big choices of the map style panel; the others are listed under "More maps".
 */
export function buildBaseMaps(provider) {
    return Object.freeze([
        {
            id: 'satellite', group: 'main', name: 'Satellite', icon: 'bi-globe-americas',
            description: `Satellite and aerial imagery (${provider.name})`,
            imagery: true, metadata: provider.metadata, probe: provider.probe, layers: provider.imagery,
        },
        {
            id: 'street', group: 'main', name: 'Street', icon: 'bi-map',
            description: 'OpenStreetMap Standard',
            imagery: false, layers: [{
                url: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
                options: { maxNativeZoom: 19, attribution: OSM },
            }],
        },
        {
            id: 'hybrid', group: 'main', name: 'Hybrid', icon: 'bi-layers-half',
            description: 'Satellite imagery with roads and place names',
            imagery: true, metadata: provider.metadata, probe: provider.probe, layers: provider.hybrid,
        },
        {
            id: 'terrain', group: 'main', name: 'Terrain', icon: 'bi-triangle',
            description: 'OpenTopoMap: relief, contour lines and paths',
            imagery: false, layers: [{
                url: 'https://{s}.tile.opentopomap.org/{z}/{x}/{y}.png',
                options: {
                    subdomains: 'abc',
                    maxNativeZoom: 17,
                    attribution: `Map data: ${OSM}, ${link('https://viewfinderpanoramas.org/', 'SRTM')} | Map style: &copy; `
                        + `${link('https://opentopomap.org/', 'OpenTopoMap')} (${link('https://creativecommons.org/licenses/by-sa/3.0/', 'CC-BY-SA')})`,
                },
            }],
        },
        {
            id: 'humanitarian', group: 'more', name: 'Humanitarian', icon: 'bi-heart-pulse',
            description: 'OpenStreetMap Humanitarian style',
            imagery: false, layers: [{
                url: 'https://{s}.tile.openstreetmap.fr/hot/{z}/{x}/{y}.png',
                options: {
                    subdomains: 'abc',
                    maxNativeZoom: 19,
                    attribution: `${OSM}, style by ${link('https://www.hotosm.org/', 'Humanitarian OpenStreetMap Team')}, `
                        + `hosted by ${link('https://openstreetmap.fr/', 'OpenStreetMap France')}`,
                },
            }],
        },
        {
            id: 'dark', group: 'more', name: 'Dark', icon: 'bi-moon-stars',
            description: 'OpenStreetMap Standard with inverted colours',
            imagery: false, layers: [{
                url: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
                // The standard tiles, shown with inverted colours by CSS (.app-tiles-dark).
                options: { maxNativeZoom: 19, attribution: OSM, className: 'app-tiles-dark' },
            }],
        },
    ]);
}
