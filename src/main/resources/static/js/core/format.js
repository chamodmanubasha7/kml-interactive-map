/** Number formats shared by the pages, so one value reads the same everywhere. */

export const M2_PER_ACRE = 4046.8564224;
export const M2_PER_PERCH = M2_PER_ACRE / 160;

const LOCALE = 'en-US';

/** A number with a fixed number of decimals. */
export function decimal(value, digits = 2) {
    return Number(value).toLocaleString(LOCALE, { minimumFractionDigits: digits, maximumFractionDigits: digits });
}

export const integer = (value) => Number(value).toLocaleString(LOCALE);

/** "1 file", "3 files". */
export const plural = (n, one, many = `${one}s`) => `${integer(n)} ${n === 1 ? one : many}`;

/** A land area in acres, with the unit. Small plots keep more decimals. */
export function formatAcres(m2) {
    const acres = m2 / M2_PER_ACRE;
    return `${decimal(acres, acres > 0 && acres < 0.1 ? 4 : 2)} acres`;
}

export const formatHectares = (m2) => `${decimal(m2 / 10_000, m2 > 0 && m2 < 1000 ? 4 : 2)} ha`;

/** A length: metres, or kilometres from 10 km. */
export function formatMetres(m) {
    if (m >= 10_000) {
        return `${(m / 1000).toLocaleString(LOCALE, { maximumFractionDigits: 2 })} km`;
    }
    return `${m.toLocaleString(LOCALE, { maximumFractionDigits: m < 100 ? 2 : 1 })} m`;
}

const DATE_TIME = new Intl.DateTimeFormat('en-GB', { dateStyle: 'medium', timeStyle: 'short' });
const DAY = new Intl.DateTimeFormat('en-GB', { dateStyle: 'medium' });

export function formatDate(value, { time = true } = {}) {
    const date = new Date(value);
    return Number.isNaN(date.getTime()) ? '' : (time ? DATE_TIME : DAY).format(date);
}

/** Latitude and longitude for people, always in this order. */
export const formatLatLng = (lat, lng, digits = 6) => `${Number(lat).toFixed(digits)}, ${Number(lng).toFixed(digits)}`;

/** The name of a land record, or a plain stand-in for a polygon without one. */
export const landName = (land) => land.name ?? `Unnamed polygon ${land.featureIndex + 1}`;
