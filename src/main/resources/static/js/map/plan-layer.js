/** A scanned plan laid over the map: an image that may be turned and skewed, placed by three of its corners. */

let PlanLayer = null;

function define(L) {
    return L.Layer.extend({
        /** corners: top left, top right, bottom right, bottom left as [latitude, longitude]. */
        initialize(url, corners, options = {}) {
            L.setOptions(this, { opacity: 0.6, pane: 'planPane', ...options });
            this._url = url;
            this._corners = corners;
        },
        onAdd(map) {
            if (!map.getPane('planPane')) {
                map.createPane('planPane').style.zIndex = '410';
                map.getPane('planPane').style.pointerEvents = 'none';
            }
            const img = document.createElement('img');
            this._image = img;
            img.alt = '';
            img.className = `leaflet-image-layer plan-image${map._zoomAnimated ? ' leaflet-zoom-animated' : ''}`;
            img.style.opacity = this.options.opacity;
            img.style.transformOrigin = '0 0';
            img.style.visibility = 'hidden';
            img.addEventListener('load', () => { img.style.visibility = ''; this._reset(); this.fire('load'); });
            img.addEventListener('error', () => this.fire('error'));
            img.src = this._url;
            this.getPane().append(img);
        },
        onRemove() {
            this._image.remove();
            this._image = null;
        },
        getEvents() {
            return { zoom: this._reset, viewreset: this._reset, zoomend: this._reset, ...(this._map?._zoomAnimated ? { zoomanim: this._animate } : {}) };
        },
        setOpacity(opacity) {
            this.options.opacity = opacity;
            if (this._image) {
                this._image.style.opacity = opacity;
            }
            return this;
        },
        setCorners(corners) {
            this._corners = corners;
            return this._image ? this._reset() : this;
        },
        getBounds() {
            return L.latLngBounds(this._corners);
        },
        _place(toPoint) {
            const img = this._image;
            if (!img?.naturalWidth) {
                return;
            }
            const [a, b, , d] = this._corners.map(toPoint);
            const [w, h] = [img.naturalWidth, img.naturalHeight];
            img.style.width = `${w}px`;
            img.style.height = `${h}px`;
            img.style.maxWidth = 'none';
            img.style.transform = `matrix(${(b.x - a.x) / w},${(b.y - a.y) / w},${(d.x - a.x) / h},${(d.y - a.y) / h},${a.x},${a.y})`;
        },
        _reset() {
            this._place((c) => this._map.latLngToLayerPoint(c));
            return this;
        },
        _animate(event) {
            this._place((c) => this._map._latLngToNewLayerPoint(L.latLng(c), event.zoom, event.center));
        },
    });
}

export function planLayer(url, corners, options) {
    PlanLayer ??= define(window.L);
    return new PlanLayer(url, corners, options);
}
