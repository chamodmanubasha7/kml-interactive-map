/**
 * Draws the features of one KML file with Leaflet.
 *
 * - Points are pin markers. Many points are grouped into numbered clusters
 *   (Leaflet.markercluster), which keeps large files fast.
 * - Lines and areas are drawn on one shared <canvas> instead of thousands of
 *   SVG elements. Polygon holes are kept.
 * - GeoJSON stores [longitude, latitude, altitude]; Leaflet's L.geoJSON turns
 *   that into its [latitude, longitude] order itself. The coordinates are
 *   never changed.
 * - Names appear as tooltips; a click selects the feature (onSelect).
 */
import { prefersReducedMotion } from '../core/motion.js';
import { boundaryColor, isColor } from './style-settings.js';

const FORCE_CLUSTER_ABOVE = 2000;   // points in one file: always clustered beyond this
const MAX_PERMANENT_LABELS = 500;   // more labels than this would cover the map
const BUILD_SLICE_MS = 12;
const FADE_MAX_SHAPES = 300;        // larger files appear at once: animating them would slow the map
const FADE_MS = 260;
const ENTER_MAX_PINS = 150;         // pins that drop in when a file is drawn

let sharedRenderer = null;

function canvasRenderer(L) {
    sharedRenderer ??= L.canvas({ padding: 0.5, tolerance: 6 });
    return sharedRenderer;
}

function nextSlice() {
    return new Promise((resolve) => setTimeout(resolve, 0));
}

function opacity(value, fallback) {
    const n = Number(value);
    return Number.isFinite(n) && n >= 0 && n <= 1 ? n : fallback;
}

/** Leaflet path options for a line, area or combined feature. */
export function pathStyle(feature, style) {
    const p = feature?.properties ?? {};
    const own = style.useKmlStyles;
    if (feature?.kind === 'LINE') {
        return {
            color: own && isColor(p.stroke) ? p.stroke : style.lineColor,
            weight: own && Number(p['stroke-width']) > 0 ? Math.max(1.5, Math.min(12, Number(p['stroke-width']))) : style.lineWidth,
            opacity: own ? opacity(p['stroke-opacity'], 0.95) : 0.95,
            lineCap: 'round',
            lineJoin: 'round',
        };
    }
    return {
        color: own && isColor(p.stroke) ? p.stroke : boundaryColor(style, style.onImagery),
        weight: own && Number(p['stroke-width']) > 0 ? Math.max(1, Math.min(12, Number(p['stroke-width']))) : 2.5,
        opacity: own ? opacity(p['stroke-opacity'], 1) : 1,
        fillColor: own && isColor(p.fill) ? p.fill : style.polygonFill,
        fillOpacity: own ? opacity(p['fill-opacity'], style.polygonOpacity) : style.polygonOpacity,
    };
}

function pointColor(feature, style) {
    const own = feature?.properties?.['icon-color'];
    return style.useKmlStyles && isColor(own) ? own : style.pointColor;
}

/** The pin marker: a coloured drop with a white dot, drawn with CSS. */
function pinIcon(L, color, size, selected = false) {
    const width = Math.round(26 * size);
    const height = Math.round(36 * size);
    const safeColor = isColor(color) ? color : '#d63939';
    return L.divIcon({
        className: `app-pin${selected ? ' is-selected' : ''}`,
        html: `<span class="app-pin-shape" style="--pin-color:${safeColor};--pin-scale:${Number(size) || 1}"></span>`,
        iconSize: [width, height],
        iconAnchor: [width / 2, height],
        tooltipAnchor: [0, -height * 0.85],
        popupAnchor: [0, -height * 0.9],
    });
}

/**
 * Builds the layers of one file. Returns an object with:
 *   group (add it to the map to show the file), bounds, layerOf(index),
 *   restyle(style), highlight(index) / clearHighlight(), destroy().
 *
 * @param {object[]} features  the result of parseKml()
 * @param {object} style       the current style settings
 * @param {(feature, layer, latlng) => void} onSelect
 */
export async function buildFileLayer(features, style, { onSelect, signal } = {}) {
    const L = window.L;
    const renderer = canvasRenderer(L);
    let currentStyle = style;
    const layers = new Map(); // feature index -> Leaflet layer
    const pointFeatures = features.filter((f) => f.geometry?.type === 'Point');
    const shapeFeatures = features.filter((f) => f.geometry && f.geometry.type !== 'Point');
    let highlighted = null;

    const shapes = L.geoJSON(null, {
        renderer,
        style: (feature) => pathStyle(feature, currentStyle),
        pointToLayer: (feature, latlng) => L.circleMarker(latlng, {
            renderer,
            radius: 6 * currentStyle.pointSize,
            color: '#ffffff',
            weight: 2,
            fillColor: pointColor(feature, currentStyle),
            fillOpacity: 1,
        }),
        onEachFeature: (feature, layer) => {
            layers.set(feature.index, layer);
        },
    });
    // Points inside combined features (circle markers) get the point style when restyled.
    const restyleShape = (layer) => {
        const feature = layer.feature;
        if (layer.eachLayer) {
            layer.eachLayer((part) => applyPathStyle(part, feature));
        } else {
            applyPathStyle(layer, feature);
        }
    };
    const applyPathStyle = (layer, feature) => {
        if (layer instanceof L.CircleMarker) {
            layer.setStyle({ fillColor: pointColor(feature, currentStyle), radius: 6 * currentStyle.pointSize });
            layer.setRadius(6 * currentStyle.pointSize);
        } else if (layer.setStyle) {
            layer.setStyle(pathStyle(feature, currentStyle));
        }
    };

    let deadline = performance.now() + BUILD_SLICE_MS;
    for (let i = 0; i < shapeFeatures.length; i += 1) {
        shapes.addData(shapeFeatures[i]);
        if (performance.now() > deadline) {
            await nextSlice();
            signal?.throwIfAborted();
            deadline = performance.now() + BUILD_SLICE_MS;
        }
    }

    const markers = [];
    for (const feature of pointFeatures) {
        const [lon, lat] = feature.geometry.coordinates;
        const marker = L.marker([lat, lon], {
            icon: pinIcon(L, pointColor(feature, currentStyle), currentStyle.pointSize),
            keyboard: true,
            title: '',
            alt: feature.name ?? 'Placemark',
            riseOnHover: true,
        });
        marker.feature = feature;
        layers.set(feature.index, marker);
        markers.push(marker);
    }

    const group = L.layerGroup([shapes]);
    const outline = L.layerGroup().addTo(group); // the outline of the selected shape
    let points = null;
    const clusterWanted = () => (currentStyle.cluster || markers.length > FORCE_CLUSTER_ABOVE)
        && typeof L.markerClusterGroup === 'function';
    let clustered = false;
    const buildPoints = () => {
        if (points) {
            group.removeLayer(points);
            points.off();
            points.clearLayers();
        }
        clustered = clusterWanted();
        points = clustered
            ? L.markerClusterGroup({
                chunkedLoading: true,
                showCoverageOnHover: false,
                maxClusterRadius: 50,
                disableClusteringAtZoom: 18,
                spiderfyOnMaxZoom: true,
            })
            : L.featureGroup();
        if (clustered) {
            points.addLayers(markers);
        } else {
            markers.forEach((marker) => points.addLayer(marker));
        }
        points.on('click', select);
        points.on('mouseover', showName);
        group.addLayer(points);
    };

    function select(event) {
        const layer = event.propagatedFrom ?? event.layer;
        const feature = layer?.feature ?? findFeature(layer);
        if (feature) {
            onSelect?.(feature, layers.get(feature.index) ?? layer, event.latlng);
        }
    }

    /** A part of a combined feature belongs to the group that carries the feature. */
    function findFeature(layer) {
        for (const [, candidate] of layers) {
            if (candidate === layer || (candidate.hasLayer && candidate.hasLayer(layer))) {
                return candidate.feature;
            }
        }
        return null;
    }

    /** Tooltips are created on first hover only, so large files do not create thousands of them. */
    function showName(event) {
        const layer = event.propagatedFrom ?? event.layer;
        const feature = layer?.feature;
        if (!feature || layer.getTooltip?.()) {
            return;
        }
        layer.bindTooltip(feature.name ?? 'Unnamed placemark', { direction: 'top', sticky: !(layer instanceof L.Marker) });
        layer.openTooltip(event.latlng);
    }

    shapes.on('click', select);
    shapes.on('mouseover', showName);
    buildPoints();

    const applyLabels = () => {
        const wanted = currentStyle.labels && layers.size <= MAX_PERMANENT_LABELS;
        for (const layer of layers.values()) {
            const feature = layer.feature;
            if (!feature?.name) {
                continue;
            }
            const tooltip = layer.getTooltip?.();
            if (wanted && !tooltip?.options.permanent) {
                layer.unbindTooltip();
                layer.bindTooltip(feature.name, { permanent: true, direction: 'top', className: 'app-label' });
            } else if (!wanted && tooltip?.options.permanent) {
                layer.unbindTooltip(); // hover tooltips come back on the next hover
            }
        }
    };
    applyLabels();

    const bounds = L.latLngBounds([]);
    if (shapes.getLayers().length > 0) {
        bounds.extend(shapes.getBounds());
    }
    for (const marker of markers) {
        bounds.extend(marker.getLatLng());
    }

    // ---- Appearance: shapes fade in, pins drop in (small files only, once per showing) ----
    let fadeFrame = 0;
    let fading = false;
    const stopFade = () => {
        if (!fading) {
            return;
        }
        fading = false;
        cancelAnimationFrame(fadeFrame);
        fadeFrame = 0;
        shapes.eachLayer(restyleShape); // the exact final style
    };
    const fadeShapes = () => {
        const parts = [];
        shapes.eachLayer((layer) => {
            const each = (part) => {
                if (part.setStyle && part.options) {
                    parts.push([part, part.options.opacity ?? 1, part.options.fillOpacity ?? 0]);
                }
            };
            if (layer.eachLayer) {
                layer.eachLayer(each);
            } else {
                each(layer);
            }
        });
        if (parts.length === 0 || parts.length > FADE_MAX_SHAPES) {
            return;
        }
        // Hidden before the next paint, so the shapes never flash at full strength first.
        for (const [part] of parts) {
            part.setStyle({ opacity: 0, fillOpacity: 0 });
        }
        fading = true;
        const start = performance.now();
        const step = (now) => {
            const t = Math.min(1, (now - start) / FADE_MS);
            if (t >= 1) {
                stopFade(); // restores the exact style
                return;
            }
            const k = 1 - (1 - t) ** 3;
            for (const [part, stroke, fill] of parts) {
                part.setStyle({ opacity: stroke * k, fillOpacity: fill * k });
            }
            fadeFrame = requestAnimationFrame(step);
        };
        fadeFrame = requestAnimationFrame(step);
    };
    const dropPins = () => {
        if (clustered || markers.length > ENTER_MAX_PINS) {
            return; // clusters have their own animation
        }
        markers.forEach((marker, index) => {
            const icon = marker.getElement?.();
            if (!icon) {
                return;
            }
            icon.style.setProperty('--pin-delay', `${Math.min(index * 18, 360)}ms`);
            icon.classList.add('is-entering');
            const done = () => icon.classList.remove('is-entering');
            icon.addEventListener('animationend', done, { once: true });
            setTimeout(done, 1200);
        });
    };

    return {
        group,
        bounds: bounds.isValid() ? bounds : null,
        /**
         * Call right after the group was added to the map: the file's shapes fade in and its pins
         * drop in. Only the style's opacity changes; the geometry is never touched. Skipped for
         * large files, with reduced motion and in background tabs.
         */
        animateIn() {
            if (prefersReducedMotion() || document.hidden) {
                return;
            }
            stopFade();
            fadeShapes();
            dropPins();
        },
        labelsLimited: currentStyle.labels && layers.size > MAX_PERMANENT_LABELS,
        layerOf: (index) => layers.get(index) ?? null,
        /** For markers in a cluster: opens the cluster so the marker can be seen, then calls done. */
        reveal(index, done) {
            const layer = layers.get(index);
            if (layer && clustered && points.hasLayer(layer)) {
                points.zoomToShowLayer(layer, done);
            } else {
                done();
            }
        },
        restyle(style) {
            stopFade();
            const reclusters = clusterWanted() !== ((style.cluster || markers.length > FORCE_CLUSTER_ABOVE)
                && typeof L.markerClusterGroup === 'function');
            currentStyle = style;
            shapes.eachLayer(restyleShape);
            for (const marker of markers) {
                marker.setIcon(pinIcon(L, pointColor(marker.feature, style), style.pointSize,
                    highlighted === marker));
            }
            if (reclusters) {
                buildPoints();
            } else if (clustered) {
                points.refreshClusters();
            }
            applyLabels();
            this.labelsLimited = style.labels && layers.size > MAX_PERMANENT_LABELS;
        },
        highlight(index) {
            stopFade();
            this.clearHighlight();
            const layer = layers.get(index);
            if (!layer) {
                return null;
            }
            highlighted = layer;
            if (layer instanceof L.Marker) {
                layer.setIcon(pinIcon(L, pointColor(layer.feature, currentStyle), currentStyle.pointSize, true));
                layer.setZIndexOffset(1000);
            } else {
                drawOutline(outline, layer.feature);
            }
            return layer;
        },
        clearHighlight() {
            const layer = highlighted;
            highlighted = null;
            if (!layer) {
                return;
            }
            if (layer instanceof L.Marker) {
                layer.setIcon(pinIcon(L, pointColor(layer.feature, currentStyle), currentStyle.pointSize));
                layer.setZIndexOffset(0);
            } else {
                outline.clearLayers();
            }
        },
        destroy() {
            cancelAnimationFrame(fadeFrame);
            fading = false;
            highlighted = null;
            group.clearLayers();
            shapes.off();
            shapes.clearLayers();
            points?.off();
            points?.clearLayers();
            layers.clear();
            markers.length = 0;
        },
    };
}

/** The selection look, clear on imagery and on street maps: a white line with a dark casing. */
function drawOutline(target, feature) {
    const L = window.L;
    target.clearLayers();
    const geometry = { type: 'Feature', properties: {}, geometry: feature.geometry };
    const add = (style, radius) => target.addLayer(L.geoJSON(geometry, {
        pane: 'selectionPane', // made by createLayerManager()
        interactive: false,
        style: { lineCap: 'round', lineJoin: 'round', opacity: 1, fill: false, ...style },
        pointToLayer: (_, latlng) => L.circleMarker(latlng, { pane: 'selectionPane', interactive: false, radius }),
    }));
    add({ color: '#1d1d1f', weight: 7, opacity: 0.85 }, 9);
    add({ color: '#ffffff', weight: 3.5 }, 9);
}
