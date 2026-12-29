/** Questions about the land, answered from what is stored, always with the sources. */
import { busy, field, notice, origin } from '../core/forms.js';
import { fetchAssistant, askQuestion } from '../core/platform.js';
import { describeError, el } from '../core/ui.js';
import { notes, section, title } from './parts.js';

const EXAMPLES = ['How large is this land?', 'Which lands share a boundary with it?', 'What is the nearest major road?', 'How steep is the ground?', 'Is there water or a protected area nearby?', 'What changed since the upload?'];
const ORIGIN = { uploaded: 'user', entered: 'user', calculated: 'calculated', external: 'external' };

export async function open(box, ctx) {
    const answers = el('div', 'answers');
    const form = el('form', 'form-stack');
    const text = field({ name: 'question', label: 'Your question', type: 'textarea', rows: 2, maxlength: 500, required: true });
    const slot = el('div');
    const send = el('button', 'btn btn-primary', 'Ask');
    send.type = 'submit';
    form.append(text, slot, send);
    const chips = el('div', 'chips');
    chips.append(...EXAMPLES.map((q) => {
        const b = el('button', 'chip', q);
        b.type = 'button';
        b.addEventListener('click', () => { text.input.value = q; form.requestSubmit(); });
        return b;
    }));
    const about = el('div');
    box.append(title('Ask about this land', 'Answers come only from the information stored with this land.'), form, chips, answers, about);
    let ai = null;
    form.addEventListener('submit', (event) => {
        event.preventDefault();
        const question = text.input.value.trim();
        busy(send, async () => {
            const card = el('article', 'answer');
            card.append(el('h3', '', question));
            try {
                const a = await askQuestion(ctx.id, question, Boolean(ai?.input.checked));
                card.append(origin(a.generated ? 'ai' : 'calculated', a.generated ? null : 'found in the stored data'), el('p', 'answer-text', a.text));
                const list = el('ol', 'answer-sources');
                a.sources.forEach((s) => {
                    const li = el('li');
                    li.value = s.number;
                    li.append(el('span', '', s.text), origin(ORIGIN[String(s.origin).toLowerCase()] ?? 'external', s.source));
                    list.append(li);
                });
                card.append(list, el('small', '', a.notice));
                text.input.value = '';
            } catch (error) {
                card.append(notice(describeError(error), 'is-error'));
            }
            answers.prepend(card);
        });
    });
    try {
        const status = await fetchAssistant();
        if (!ctx.isOpen()) {
            return;
        }
        if (status.ai) {
            ai = field({ name: 'ai', label: `Let AI write the answer (${status.provider})`, type: 'switch', value: false, hint: 'The question and the stored facts of this land are sent to this provider.' });
            slot.append(ai);
        } else {
            about.append(section('About the answers', el('p', '', 'The site searches the stored facts for the topic of your question. Written AI answers are switched off: the administrator of this server can turn them on with an API key.')));
        }
    } catch (error) {
        console.warn('The state of the assistant could not be read.', error);
    }
    about.append(notes(['Look up roads, terrain and nature first: only what is stored can be found.', 'Owners, prices, official boundaries and planning rules are never guessed.']));
}
