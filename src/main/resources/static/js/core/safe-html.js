/**
 * Shows HTML descriptions from KML files safely.
 *
 * KML descriptions often contain HTML (tables, links, images). Uploaded files
 * cannot be trusted, so the HTML is never inserted as it is: it is read with
 * DOMParser (which runs no scripts and loads nothing) and copied element by
 * element into new elements, keeping only harmless tags and attributes.
 * Scripts, styles, event handlers, forms, frames and javascript: links are
 * dropped; links open in a new tab; images only load over https.
 */

const ALLOWED_TAGS = new Set(['a', 'b', 'strong', 'i', 'em', 'u', 'br', 'p', 'div', 'span', 'ul', 'ol', 'li',
    'table', 'thead', 'tbody', 'tfoot', 'tr', 'td', 'th', 'caption', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6',
    'img', 'hr', 'small', 'sub', 'sup', 'font', 'center', 'pre', 'code', 'blockquote', 'dl', 'dt', 'dd']);
/** Elements whose content is dropped together with them. */
const DROPPED_WITH_CONTENT = new Set(['script', 'style', 'template', 'iframe', 'object', 'embed', 'noscript',
    'svg', 'math', 'head', 'title', 'form', 'select', 'textarea', 'button', 'frameset', 'frame', 'audio', 'video']);
const ALLOWED_ATTRIBUTES = new Set(['colspan', 'rowspan', 'alt', 'title', 'width', 'height', 'align']);
const MAX_NODES = 5000;

function safeUrl(value, allowed) {
    try {
        const url = new URL(value, 'https://invalid.invalid/');
        return allowed.includes(url.protocol) && url.hostname !== 'invalid.invalid' ? url.href : null;
    } catch {
        return null;
    }
}

/** A DocumentFragment with the safe part of `html`. */
export function safeHtmlFragment(html) {
    const source = new DOMParser().parseFromString(String(html), 'text/html');
    const fragment = document.createDocumentFragment();
    let budget = MAX_NODES;

    const copyChildren = (from, to) => {
        for (const node of from.childNodes) {
            if (budget-- <= 0) {
                return;
            }
            if (node.nodeType === Node.TEXT_NODE) {
                to.append(document.createTextNode(node.textContent));
            } else if (node.nodeType === Node.ELEMENT_NODE) {
                const tag = node.localName;
                if (DROPPED_WITH_CONTENT.has(tag)) {
                    continue;
                }
                if (!ALLOWED_TAGS.has(tag)) {
                    copyChildren(node, to); // unknown tag: keep its text
                    continue;
                }
                const copy = document.createElement(tag === 'font' || tag === 'center' ? 'span' : tag);
                for (const attribute of node.attributes) {
                    if (ALLOWED_ATTRIBUTES.has(attribute.name)) {
                        copy.setAttribute(attribute.name, attribute.value.slice(0, 200));
                    }
                }
                if (tag === 'a') {
                    const href = safeUrl(node.getAttribute('href') ?? '', ['http:', 'https:', 'mailto:']);
                    if (href) {
                        copy.setAttribute('href', href);
                        copy.setAttribute('target', '_blank');
                        copy.setAttribute('rel', 'noopener noreferrer nofollow');
                    }
                } else if (tag === 'img') {
                    const src = safeUrl(node.getAttribute('src') ?? '', ['https:']);
                    if (!src) {
                        continue; // images over http or from local files are not loaded
                    }
                    copy.setAttribute('src', src);
                    copy.setAttribute('loading', 'lazy');
                    copy.setAttribute('referrerpolicy', 'no-referrer');
                }
                copyChildren(node, copy);
                to.append(copy);
            }
        }
    };
    copyChildren(source.body, fragment);
    return fragment;
}
