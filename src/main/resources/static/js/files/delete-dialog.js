/** "Delete this file?": names the file, says what else goes with it, and starts on Cancel. */
import { plural } from '../core/format.js';
import { describeError, displayFileName, el } from '../core/ui.js';

/** @returns ask(meta, landCount, trigger, remove): remove() must return a promise */
export function createDeleteDialog(dialog) {
    const modal = window.bootstrap.Modal.getOrCreateInstance(dialog);
    const text = dialog.querySelector('#delete-text');
    const confirm = dialog.querySelector('#delete-confirm');
    const cancel = dialog.querySelector('#delete-cancel');
    let job = null;

    dialog.addEventListener('shown.bs.modal', () => cancel.focus());
    dialog.addEventListener('hidden.bs.modal', () => {
        const back = job?.trigger;
        job = null;
        // The row may be gone: then the page's heading or list takes the focus.
        (back?.isConnected ? back : document.getElementById('main'))?.focus({ preventScroll: true });
    });
    dialog.addEventListener('hide.bs.modal', (event) => job?.busy && event.preventDefault());
    confirm.addEventListener('click', async () => {
        if (!job || job.busy) {
            return;
        }
        job.busy = true;
        confirm.disabled = true;
        confirm.textContent = 'Deleting…';
        try {
            await job.remove();
            job.busy = false;
            modal.hide();
        } catch (error) {
            job.busy = false;
            const problem = el('p', 'notice is-error mt-3 mb-0', `The file was not deleted. ${describeError(error)}`);
            problem.setAttribute('role', 'alert');
            text.querySelector('.is-error')?.remove();
            text.append(problem);
        } finally {
            confirm.disabled = false;
            confirm.textContent = 'Delete file';
        }
    });

    return function ask(meta, landCount, trigger, remove) {
        job = { trigger, remove, busy: false };
        const name = el('strong', '', displayFileName(meta.originalFileName));
        const first = el('p');
        first.append(name, ' will be deleted from the server.');
        const lands = landCount > 0
            ? `Its ${plural(landCount, 'land record')} will be deleted too, with the edited boundaries, land details and version history.`
            : 'It has no land records.';
        text.replaceChildren(first, el('p', '', lands), el('p', 'mb-0', 'This cannot be undone. Download the file first if you need a copy.'));
        modal.show();
    };
}
