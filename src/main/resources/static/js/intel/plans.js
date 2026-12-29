/** Survey plans and old maps laid over the land by matching places, and the other documents of the land. */
import { busy, choices, confirmAction, failure, field, loading, notice, openForm } from '../core/forms.js';
import { formatDate, formatMetres } from '../core/format.js';
import { deleteDocument, deletePlan, documentUrl, fetchDocuments, fetchOverlays, fitPlan, pageUrl, savePlan, setPlanOpacity, uploadDocument } from '../core/platform.js';
import { describeError, displayFileName, el, formatSize, icon, iconButton } from '../core/ui.js';
import { planLayer } from '../map/plan-layer.js';
import { cancelDrawing } from '../map/draw.js';
import { rows, section, title } from './parts.js';

const KINDS = { SURVEY_PLAN: 'Survey plan', HISTORICAL_MAP: 'Historical map', PHOTO: 'Photograph', DOCUMENT: 'Other document' };
const METHODS = { SIMILARITY: 'moved, turned and scaled', AFFINE: 'moved, turned, scaled and skewed' };
const WARNING = 'Estimated alignment. A plan placed by matching points is not an official cadastral boundary.';
let stop = null;

export function close() {
    stop?.();
    stop = null;
}

export function open(box, ctx) {
    const result = el('div');
    box.append(title('Plans and documents', 'Lay a scanned survey plan or an old map over the land, and keep its papers together.'), result);
    load();

    async function load() {
        close();
        ctx.layer.clearLayers();
        result.replaceChildren(loading('Loading the documents'));
        try {
            const [documents, overlays] = await Promise.all([fetchDocuments(ctx.id), fetchOverlays(ctx.id)]);
            if (ctx.isOpen()) {
                show(documents, overlays);
            }
        } catch (error) {
            if (ctx.isOpen()) {
                result.replaceChildren(failure('The documents could not be loaded.', error, load));
            }
        }
    }

    function show(documents, overlays) {
        result.replaceChildren();
        if (ctx.rights.canEdit) {
            result.append(ctx.button('Add a plan or document', 'btn-primary', 'bi-upload', () => add()));
        }
        if (overlays.length) {
            result.append(section(['On the map', 'user'], notice(WARNING, 'is-warning'), ...overlays.map((o) => overlayCard(o, documents.find((d) => d.id === o.documentId)))));
        }
        const placeable = documents.filter((d) => d.kind === 'SURVEY_PLAN' || d.kind === 'HISTORICAL_MAP');
        const others = documents.filter((d) => !placeable.includes(d) && !d.inspectionId);
        result.append(section(['Plans and old maps', 'user'], placeable.length ? cards(placeable) : el('p', '', 'None yet. PDF, JPEG and PNG files can be added.')));
        result.append(section(['Other documents', 'user'], others.length ? cards(others) : el('p', '', 'None yet.')));
    }

    function cards(documents) {
        const list = el('div', 'doc-list');
        list.append(...documents.map((d) => {
            const card = el('article', 'doc');
            const picture = el('img');
            picture.src = pageUrl(d.id, 1, true);
            picture.alt = '';
            picture.loading = 'lazy';
            picture.addEventListener('error', () => picture.replaceWith(icon('bi-file-earmark')));
            const words = el('div');
            const name = el('a', 'doc-name', displayFileName(d.originalName));
            name.href = documentUrl(d.id);
            name.setAttribute('download', d.originalName);
            words.append(name, el('small', '', `${KINDS[d.kind]}, ${formatSize(d.sizeBytes)}${d.pageCount > 1 ? `, ${d.pageCount} pages` : ''}, ${formatDate(d.createdAt, { time: false })}, ${d.uploadedByName}`));
            const actions = el('div', 'button-row');
            if (ctx.rights.canEdit && (d.kind === 'SURVEY_PLAN' || d.kind === 'HISTORICAL_MAP')) {
                actions.append(ctx.button('Place on the map', 'btn-secondary btn-sm', null, () => choosePage(d)));
            }
            if (ctx.rights.canEdit) {
                actions.append(iconButton('bi-trash', `Delete ${d.originalName}`, () => confirmAction({ title: 'Delete this document?', text: `${displayFileName(d.originalName)} and its place on the map are removed for everyone.`, action: 'Delete document',
                    onConfirm: async () => { await deleteDocument(d.id); load(); } }), { danger: true }));
            }
            words.append(actions);
            card.append(picture, words);
            return card;
        }));
        return list;
    }

    async function add() {
        const saved = await openForm({
            title: 'Add a plan or document', submit: 'Upload',
            fields: [{ name: 'file', label: 'File', type: 'file', required: true, accept: '.pdf,.jpg,.jpeg,.png,application/pdf,image/jpeg,image/png', hint: 'PDF, JPEG or PNG. The file is stored unchanged.' },
                { name: 'kind', label: 'What is it?', type: 'select', options: Object.entries(KINDS) }],
            onSubmit: ({ file, kind }) => uploadDocument(ctx.id, { file: file[0], kind }),
        });
        if (saved && ctx.isOpen()) {
            load();
        }
    }

    function overlayCard(o, document) {
        const layer = planLayer(pageUrl(o.documentId, o.pageNo), o.transform.corners, { opacity: o.opacity }).addTo(ctx.map);
        ctx.layer.addLayer(layer);
        layer.on('error', () => ctx.toast({ type: 'warning', title: 'The picture of a plan did not load', message: o.title, key: `plan-${o.id}` }));
        const card = el('div', 'plan-card');
        const slider = field({ name: 'opacity', label: 'Opacity', type: 'range', value: o.opacity, min: 0, max: 1, step: 0.05 });
        slider.input.value = o.opacity;
        slider.input.addEventListener('input', () => layer.setOpacity(Number(slider.input.value)));
        slider.input.addEventListener('change', () => ctx.rights.canEdit && setPlanOpacity(o.id, Number(slider.input.value))
            .catch((error) => ctx.toast({ type: 'error', title: 'The opacity was not saved', message: describeError(error), key: 'opacity', replace: true })));
        const actions = el('div', 'button-row');
        actions.append(ctx.button('Show', 'btn-secondary btn-sm', null, () => { ctx.lowerSheet(); ctx.fit(layer.getBounds()); }),
            choices('Plan on the map', [['on', 'On'], ['off', 'Off']], 'on', (v) => (v === 'on' ? ctx.layer.addLayer(layer) : ctx.layer.removeLayer(layer))));
        if (ctx.rights.canEdit && document) {
            actions.append(ctx.button('Adjust', 'btn-secondary btn-sm', null, () => place(document, o.pageNo, o)),
                iconButton('bi-trash', `Remove ${o.title} from the map`, () => confirmAction({ title: 'Remove the plan from the map?', text: 'The document itself is kept. Its matching points are lost.', action: 'Remove from map',
                    onConfirm: async () => { await deletePlan(o.id); load(); } }), { danger: true }));
        }
        card.append(el('h4', '', o.title), slider, actions, rows([
            ['Placed with', `${o.controlPoints.length} matching points, ${METHODS[o.method]}`],
            ['Average difference', o.rmsErrorM === null ? 'Not known: it takes 4 points to check' : formatMetres(o.rmsErrorM)],
            ['Placed by', `${o.createdByName}, ${formatDate(o.updatedAt, { time: false })}`]]));
        return card;
    }

    async function choosePage(d) {
        let page = 1;
        if (d.pageCount > 1) {
            const answer = await openForm({ title: 'Which page holds the plan?', submit: 'Continue', fields: [{ name: 'page', label: `Page, 1 to ${d.pageCount}`, type: 'number', min: 1, max: d.pageCount, value: 1, required: true }], onSubmit: (v) => v });
            if (!answer) {
                return;
            }
            page = Number(answer.page);
        }
        const overlays = await fetchOverlays(ctx.id).catch(() => []);
        place(d, page, overlays.find((o) => o.documentId === d.id && o.pageNo === page) ?? null);
    }

    /** Matching places on the plan (a small map of its own) and on the main map. */
    function place(d, page, existing) {
        close();
        ctx.layer.clearLayers();
        const L = window.L;
        const url = pageUrl(d.id, page);
        const points = (existing?.controlPoints ?? []).map((p) => ({ ...p }));
        let waiting = null;  // a place marked on the plan that still needs its partner on the map
        let fitted = null;
        let preview = null;
        let paper = null;
        let ended = false;
        let asked = 0;
        const marks = L.layerGroup().addTo(ctx.layer);
        const canvas = el('div', 'plan-canvas');
        const step = el('p', 'plan-step');
        step.setAttribute('role', 'status');
        const list = el('div');
        const name = field({ name: 'title', label: 'Name', value: existing?.title ?? displayFileName(d.originalName).replace(/\.[a-z]+$/i, ''), maxlength: 200 });
        const opacity = field({ name: 'opacity', label: 'Opacity', type: 'range', min: 0, max: 1, step: 0.05 });
        opacity.input.value = existing?.opacity ?? 0.6;
        opacity.input.addEventListener('input', () => preview?.setOpacity(Number(opacity.input.value)));
        const save = ctx.button('Save this position', 'btn-primary', null, () => busy(save, async () => {
            await savePlan(d.id, page, { title: name.input.value.trim(), opacity: Number(opacity.input.value), controlPoints: points });
            ctx.toast({ type: 'success', title: 'Plan placed on the map', message: 'Its alignment is an estimate.', key: 'plan-saved', replace: true });
            load();
        }, { title: 'The position was not saved' }));
        const rough = ctx.button('Place it roughly first', 'btn-secondary btn-sm', null, placeRoughly);
        const cancel = ctx.button('Cancel', 'btn-secondary', null, load);
        const foot = el('div', 'button-row');
        foot.append(save, cancel);
        result.replaceChildren(section('Match the plan to the map', el('p', '', 'Click a place on the plan that you can also find on the map, such as a boundary corner or a road junction. Then click the same place on the map. Two points move, turn and scale the plan; more points also show how well it fits.')),
            canvas, step, rough, list, opacity, name, foot, notice(WARNING, 'is-warning'));

        paper = L.map(canvas, { crs: L.CRS.Simple, attributionControl: false, minZoom: -6, maxZoom: 3, zoomSnap: 0.25 });
        let size = null;
        const pins = L.layerGroup().addTo(paper);
        const image = new Image();
        image.onload = () => {
            if (ended) {
                return;
            }
            size = [image.naturalWidth, image.naturalHeight];
            L.imageOverlay(url, [[0, 0], [size[1], size[0]]]).addTo(paper);
            paper.fitBounds([[0, 0], [size[1], size[0]]], { animate: false });
            render();
        };
        image.onerror = () => { step.textContent = 'The picture of the plan could not be loaded.'; };
        image.src = url;

        const share = (at) => ({ x: Math.max(0, Math.min(1, at.lng / size[0])), y: Math.max(0, Math.min(1, 1 - at.lat / size[1])) });
        const pin = (n) => L.divIcon({ className: 'plan-pin', html: `<span>${n}</span>`, iconSize: [26, 26] });
        paper.on('click', (event) => {
            const at = event.latlng;
            if (!size || at.lng < 0 || at.lat < 0 || at.lng > size[0] || at.lat > size[1]) {
                return;
            }
            waiting = share(at);
            ctx.lowerSheet();
            render();
        });
        const onMap = (event) => {
            if (waiting) {
                const at = event.latlng.wrap();
                points.push({ ...waiting, latitude: at.lat, longitude: at.lng });
                waiting = null;
                ctx.raiseSheet();
                refit();
            }
        };
        ctx.map.on('click', onMap);
        stop = () => {
            ended = true;
            ctx.map.off('click', onMap);
            ctx.map.getContainer().classList.remove('is-measuring');
            paper.remove();
            preview?.remove();
            cancelDrawing();
        };

        /** Two opposite corners over the land, keeping the shape of the paper: a start to drag into place. */
        function placeRoughly() {
            const b = ctx.detail.measurements.bounds;
            const map = ctx.map;
            const nw = map.project([b.north, b.west], 20);
            const se = map.project([b.south, b.east], 20);
            const middle = nw.add(se).divideBy(2);
            const scale = Math.max((se.x - nw.x) / size[0], (se.y - nw.y) / size[1]) * 1.3;
            const half = L.point(size[0] * scale / 2, size[1] * scale / 2);
            points.length = 0;
            for (const [x, y, corner] of [[0, 0, middle.subtract(half)], [1, 1, middle.add(half)]]) {
                const at = map.unproject(corner, 20);
                points.push({ x, y, latitude: at.lat, longitude: at.lng });
            }
            waiting = null;
            refit();
        }

        async function refit() {
            const mine = ++asked;
            render();
            if (points.length < 2) {
                fitted = null;
                preview?.remove();
                preview = null;
                render();
                return;
            }
            try {
                const answer = await fitPlan(d.id, page, points);
                if (ended || mine !== asked) {
                    return;
                }
                fitted = answer;
                if (preview) {
                    preview.setCorners(answer.placement.corners);
                } else {
                    preview = planLayer(url, answer.placement.corners, { opacity: Number(opacity.input.value) }).addTo(ctx.map);
                }
                render();
            } catch (error) {
                if (!ended && mine === asked) {
                    fitted = null;
                    render(describeError(error));
                }
            }
        }

        function render(problem = null) {
            ctx.map.getContainer().classList.toggle('is-measuring', Boolean(waiting));
            step.textContent = problem ?? (waiting ? `Now click the same place on the map. It becomes point ${points.length + 1}.`
                : points.length < 2 ? `Click a place on the plan${points.length ? '. One more point is needed' : ''}.` : fitted?.rmsError != null
                    ? `Average difference ${formatMetres(fitted.rmsError)}. Drag a point to improve it, or add another.` : 'Drag a point to correct it. With 4 points you see how well the plan fits.');
            step.classList.toggle('is-problem', Boolean(problem));
            save.disabled = !fitted;
            rough.hidden = points.length > 0 || !size;
            pins.clearLayers();
            marks.clearLayers();
            [...points, ...(waiting ? [waiting] : [])].forEach((p, i) => {
                const onPaper = L.marker([(1 - p.y) * size[1], p.x * size[0]], { icon: pin(i + 1), draggable: true, title: `Point ${i + 1} on the plan` }).addTo(pins);
                onPaper.on('dragend', () => { Object.assign(p, share(onPaper.getLatLng())); refit(); });
                if (p.latitude !== undefined) {
                    const there = L.marker([p.latitude, p.longitude], { icon: pin(i + 1), draggable: true, title: `Point ${i + 1} on the map` }).addTo(marks);
                    there.on('dragend', () => { const at = there.getLatLng().wrap(); p.latitude = at.lat; p.longitude = at.lng; refit(); });
                }
            });
            list.replaceChildren(...points.map((p, i) => {
                const row = el('div', 'point-pair');
                const off = fitted?.errors?.[i];
                row.append(el('strong', '', `Point ${i + 1}`), el('span', '', fitted?.rmsError != null && Number.isFinite(off) ? `${formatMetres(off)} off` : ''),
                    iconButton('bi-x-lg', `Remove point ${i + 1}`, () => { points.splice(i, 1); refit(); }));
                return row;
            }));
        }
        if (points.length) {
            image.addEventListener('load', refit, { once: true });
        }
    }
}
