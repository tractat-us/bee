// `Ask`: one field with its own Send, for a person to ask or tell a session something. It is
// Chat's input half without the list, for a surface that shows what came of it some other way,
// such as a Board a session files each question onto.
//
// Sending dispatches the A2UI action named by `action` (`ask` unless it names another) with
// context `{id, text}`. It writes no data: the record is the whole message, so a session waiting
// with bee_wait_action hears it as it hears a Button's click, and files it however it likes.
//
// Why not A2UI's TextField and a Button: TextField has no key handling or submit action, so
// Enter can't send; its schema requires a `label` the renderer then skips when empty; and in a
// Row the two components draw at different heights. Here the field and Send are one element, in
// one row, at one height.
//
// What a person types stays on their page until they send it, as in Chat: the field is this
// element's own, bound to nothing.
import { A2uiLitElement } from '@a2ui/lit';
import { DynamicBooleanSchema, DynamicStringSchema, TextApi } from '@a2ui/web_core/v1_0';
import { html, nothing } from 'lit';
import { MAX_MESSAGE_LENGTH, newMessageId } from './chat.js';

/** The action an Ask sends when its `action` names none. */
export const ASK_ACTION = 'ask';

/**
 * Ask's properties, none of them required: `placeholder` and `label` (shown above the field only
 * when given), `action`, the name its record carries, and `multiline`, for a field where
 * Shift-Enter or Option-Enter starts a new line. Enter always sends.
 */
export const AskApi = {
  name: 'Ask',
  schema: TextApi.schema
    .omit({ text: true, variant: true })
    .extend({
      placeholder: DynamicStringSchema.describe('Shown in the empty field.').optional(),
      label: DynamicStringSchema.describe('A label above the field; none when omitted.').optional(),
      action: DynamicStringSchema.describe(`The action a send records, with context {id, text}; "${ASK_ACTION}" when omitted.`).optional(),
      multiline: DynamicBooleanSchema.describe('Shift-Enter or Option-Enter starts a new line; Enter sends.').optional(),
    })
    .strict(),
};

/** The action name `action` gives, or [ASK_ACTION] for one that is missing or blank. */
export function askAction(action) {
  return typeof action === 'string' && action.trim() ? action.trim() : ASK_ACTION;
}

/** What Enter does in an Ask: `send`, `newline` (Shift or Option, in a multiline field), or `none`. */
export function enterKey(event, multiline) {
  if (event.key !== 'Enter' || event.isComposing) return 'none';
  if (multiline && (event.shiftKey || event.altKey)) return 'newline';
  return 'send';
}

// The page's colours (index.html's tokens), with fallbacks, styled inline as Chat is, and at
// Chat's sizes, so an Ask and a Chat look alike on one board.
const INK = 'var(--ink,#1f2328)';
const MUTED = 'var(--muted,#656d76)';
const LINE = 'var(--line,#d8d6d0)';
const CARD = 'var(--card,#fff)';
const ACCENT = 'var(--accent,#b7791f)';

// `align-items:stretch` gives Send the field's height, however many lines the field holds.
const ROW = 'display:flex;align-items:stretch;gap:0.5rem;margin:0';
const LABEL = `display:block;margin:0 0 0.35rem;font-weight:600;color:${MUTED}`;
const FIELD = `box-sizing:border-box;flex:1;min-width:0;min-height:2.75rem;padding:0.5rem 0.75rem;border:1px solid ${LINE};`
  + `border-radius:8px;background:${CARD};color:${INK};font:inherit;font-size:1rem;line-height:1.4`;
const MULTILINE = 'resize:vertical;field-sizing:content;max-height:12rem';
const SEND = `box-sizing:border-box;min-height:2.75rem;padding:0.5rem 1rem;border:1px solid ${ACCENT};border-radius:8px;`
  + `background:${CARD};color:${INK};font:inherit;font-weight:600;cursor:pointer`;

/**
 * `<bee-ask>`: an optional label, then the field and Send in one row. Enter sends; a blank field
 * sends nothing, and Send is off while it's blank. After a send the field empties and keeps focus.
 */
export class AskElement extends A2uiLitElement {
  constructor() {
    super();
    this.blank = true;
  }

  /** Light DOM, as the basic catalog's elements render. */
  createRenderRoot() {
    return this;
  }

  /**
   * The whole width it's given, in a centred Row too, where a flex item otherwise shrinks to the
   * field's default size. It still shrinks to make room for a sibling in the Row.
   */
  connectedCallback() {
    super.connectedCallback();
    Object.assign(this.style, { display: 'block', width: '100%', minWidth: '0' });
  }

  render() {
    const props = this.controller?.props;
    if (!props) return nothing;
    const label = typeof props.label === 'string' ? props.label.trim() : '';
    const placeholder = typeof props.placeholder === 'string' ? props.placeholder : '';
    const name = label || placeholder.trim() || 'Ask';
    const field = props.multiline === true
      ? html`<textarea name="text" rows="1" aria-label=${name} placeholder=${placeholder} autocomplete="off"
          maxlength=${MAX_MESSAGE_LENGTH} style="${FIELD};${MULTILINE}" @input=${this.typed} @keydown=${this.keyed}></textarea>`
      : html`<input type="text" name="text" aria-label=${name} placeholder=${placeholder} autocomplete="off"
          maxlength=${MAX_MESSAGE_LENGTH} style=${FIELD} @input=${this.typed} @keydown=${this.keyed}>`;
    return html`<form class="bee-ask" style="color:${INK};margin:0" @submit=${this.submitted}>
      ${label ? html`<span class="label" style=${LABEL}>${label}</span>` : nothing}
      <div class="row" style=${ROW}>
        ${field}
        <button type="submit" style=${SEND} ?disabled=${this.blank}>Send</button>
      </div>
    </form>`;
  }

  typed(event) {
    const blank = event.currentTarget.value.trim() === '';
    if (blank !== this.blank) {
      this.blank = blank;
      this.requestUpdate();
    }
  }

  /** Enter sends; in a multiline field, Shift-Enter or Option-Enter puts a new line at the caret. */
  keyed(event) {
    const field = event.currentTarget;
    switch (enterKey(event, this.controller?.props?.multiline === true)) {
      case 'send':
        event.preventDefault();
        this.send(field);
        break;
      case 'newline':
        // Shift-Enter inserts one by itself in a textarea, Option-Enter not everywhere: insert it here.
        event.preventDefault();
        field.setRangeText('\n', field.selectionStart, field.selectionEnd, 'end');
        field.dispatchEvent(new Event('input', { bubbles: true }));
        break;
      default:
        break;
    }
  }

  submitted(event) {
    event.preventDefault();
    this.send(event.currentTarget.elements.text);
  }

  /** Sends the field's text as the Ask's action, unless it's blank, then empties the field. */
  send(field) {
    const text = field.value.trim().slice(0, MAX_MESSAGE_LENGTH);
    if (!text) return;
    const name = askAction(this.controller?.props?.action);
    this.context?.dispatchAction({ event: { name, context: { id: newMessageId(), text } } });
    field.value = '';
    field.focus();
    this.blank = true;
    this.requestUpdate();
  }
}
AskElement.tagName = 'bee-ask';

/** The catalog entry: Ask's API with its element, as the basic catalog's entries are built. */
export const Ask = { ...AskApi, tagName: AskElement.tagName, element: AskElement };
