/** Things drawn over the map that are not data: a coordinate grid and a density map of the lands. */

/** Lines of latitude and longitude at a round distance, with their values at the edge. */
export function gridLayer(map) {
    const L = window.L;
    const group = L.layerGroup();
    const STEPS = [30, 20, 10, 5, 2, 1, 0.5, 0.2, 0.1, 0.05, 0.02, 0.01, 0.005, 0.002, 0.001, 0.0005, 0.0002, 0.0001];
    if (!map.getPane('gridPane')) {
        map.createPane('gridPane').style.zIndex = '430';
        map.getPane('gridPane').style.pointerEvents = 'none';
    }
    const draw = () => {
        group.clearLayers();
        const b = map.getBounds();
        const span = Math.min(b.getNorth() - b.getSouth(), b.getEast() - b.getWest());
        const step = STEPS.find((s) => span / s >= 3) ?? STEPS.at(-1);
        const digits = Math.max(0, Math.ceil(-Math.log10(step)));
        const line = (points, text, anchor) => {
            L.polyline(points, { pane: 'gridPane', color: '#1d1d1f', weight: 2.5, opacity: 0.35, interactive: false }).addTo(group);
            L.polyline(points, { pane: 'gridPane', color: '#ffffff', weight: 1, opacity: 0.85, interactive: false }).addTo(group);
            const label = document.createElement('span');
            label.textContent = text;
            L.marker(anchor, { pane: 'gridPane', interactive: false, keyboard: false, icon: L.divIcon({ className: 'grid-label', html: label, iconSize: null }) }).addTo(group);
        };
        const south = Math.max(-85, b.getSouth());
        const north = Math.min(85, b.getNorth());
        // The labels stand where the panels of the page do not cover them.
        const free = getComputedStyle(map.getContainer().parentElement);
        const px = (name) => parseFloat(free.getPropertyValue(name)) || 0;
        const size = map.getSize();
        const labelLng = map.containerPointToLatLng([size.x - px('--right') - 118, 0]).lng;
        const labelLat = map.containerPointToLatLng([0, size.y - Math.min(px('--bottom'), size.y * 0.5) - 96]).lat;
        for (let v = Math.ceil(south / step) * step; v <= north; v += step) {
            line([[v, b.getWest()], [v, b.getEast()]], `${Math.abs(v).toFixed(digits)}° ${v < 0 ? 'S' : 'N'}`, [v, labelLng]);
        }
        for (let v = Math.ceil(b.getWest() / step) * step; v <= b.getEast(); v += step) {
            const w = ((v + 540) % 360) - 180;
            line([[south, v], [north, v]], `${Math.abs(w).toFixed(digits)}° ${w < 0 ? 'W' : 'E'}`, [labelLat, v]);
        }
    };
    group.on('add', () => { draw(); map.on('moveend resize', draw); });
    group.on('remove', () => map.off('moveend resize', draw));
    return group;
}

/** Where the lands are close together: soft discs around their centres, darker where they overlap. */
export function heatLayer(map, points) {
    const L = window.L;
    const Heat = L.Layer.extend({
        onAdd() {
            this._canvas = L.DomUtil.create('canvas', 'heat-layer', map.getPane('overlayPane'));
            this._draw();
        },
        onRemove() {
            this._canvas.remove();
        },
        getEvents() {
            return { moveend: this._draw, resize: this._draw, zoomstart: () => { this._canvas.style.visibility = 'hidden'; } };
        },
        _draw() {
            const size = map.getSize();
            const canvas = this._canvas;
            canvas.width = size.x;
            canvas.height = size.y;
            canvas.style.visibility = '';
            L.DomUtil.setPosition(canvas, map.containerPointToLayerPoint([0, 0]));
            const g = canvas.getContext('2d', { willReadFrequently: true });
            const r = 46;
            const seen = points().map((p) => map.latLngToContainerPoint(p)).filter((p) => p.x > -r && p.y > -r && p.x < size.x + r && p.y < size.y + r);
            if (!seen.length || !size.x || !size.y) {
                return;
            }
            for (const p of seen) {
                const fade = g.createRadialGradient(p.x, p.y, 0, p.x, p.y, r);
                fade.addColorStop(0, 'rgba(0,0,0,0.3)');
                fade.addColorStop(1, 'rgba(0,0,0,0)');
                g.fillStyle = fade;
                g.fillRect(p.x - r, p.y - r, 2 * r, 2 * r);
            }
            // One hue from pale to dark: the more lands, the stronger.
            const image = g.getImageData(0, 0, size.x, size.y);
            const d = image.data;
            for (let i = 0; i < d.length; i += 4) {
                const t = Math.min(1, d[i + 3] / 230);
                if (t > 0) {
                    d[i] = 255 - 128 * t;
                    d[i + 1] = 214 - 175 * t;
                    d[i + 2] = 120 - 110 * t;
                    d[i + 3] = Math.min(215, 40 + 260 * t) * Math.min(1, t * 8);
                }
            }
            g.putImageData(image, 0, 0);
        },
    });
    return new Heat();
}
