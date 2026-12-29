/** Files made by the server: the button shows that it is being prepared, and errors are reported. */
import { downloadBlob } from './api.js';
import { describeError, el, showToast } from './ui.js';

export async function saveFile(url, name, trigger = null) {
    const before = trigger ? [...trigger.childNodes] : [];
    if (trigger) {
        const spinner = el('span', 'spinner-border spinner-border-sm');
        spinner.setAttribute('aria-hidden', 'true');
        trigger.disabled = true;
        trigger.setAttribute('aria-busy', 'true');
        trigger.replaceChildren(spinner, 'Preparing…');
    }
    try {
        await downloadBlob(url, name);
    } catch (error) {
        showToast({ type: 'error', title: 'The download could not be created', message: describeError(error), key: `download:${name}`,
            replace: true, action: { label: 'Try again', onClick: () => saveFile(url, name, trigger) } });
    } finally {
        if (trigger) {
            trigger.disabled = false;
            trigger.removeAttribute('aria-busy');
            trigger.replaceChildren(...before);
        }
    }
}
