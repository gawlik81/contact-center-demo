import {
  afterRenderEffect,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  input,
  Renderer2,
  signal,
  viewChild,
} from '@angular/core';
import { TranslocoModule } from '@jsverse/transloco';
import {
  filterVariables,
  insertVariable,
  TemplateToken,
  templateToken,
  VariableEntry,
} from './variable-dictionary';

type Field = HTMLInputElement | HTMLTextAreaElement;

const MAX_HEIGHT = 260;
const GAP = 4;
let nextId = 0;

/**
 * Variable dictionary under the projected input or textarea. `template` suggests at a `$` token
 * anywhere in the text; `name` suggests for the whole value, free text stays allowed. Focus never
 * leaves the field; a pick is reported to the owner through the field's own `input` / `change`.
 */
@Component({
  selector: 'app-variable-suggest',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [TranslocoModule],
  templateUrl: './variable-suggest.component.html',
  styleUrl: './variable-suggest.component.scss',
})
export class VariableSuggestComponent {
  readonly entries = input.required<readonly VariableEntry[]>();
  readonly mode = input<'template' | 'name'>('template');

  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly menu = viewChild<ElementRef<HTMLElement>>('menu');

  readonly listId = `variable-suggest-${nextId++}`;

  private readonly requested = signal(false);
  private readonly token = signal<TemplateToken | null>(null);
  private readonly query = signal('');
  readonly active = signal(-1);
  private inserting = false;

  private readonly found = computed(() => filterVariables(this.entries(), this.query()));

  /** Without the names that would not fit into the `maxlength` of the field. */
  readonly matches = computed(() => {
    const found = this.found();
    const field = this.field();
    const token = this.token();
    if (!this.requested() || !field || field.maxLength < 0 || !token) return found;
    const caret = field.selectionStart ?? field.value.length;
    return found.filter(
      (e) =>
        insertVariable(field.value, caret, token, e.name, e.prefix).value.length <= field.maxLength,
    );
  });

  readonly tooLong = computed(() => this.found().length > 0 && this.matches().length === 0);

  readonly open = computed(() => {
    if (!this.requested() || this.found().length === 0) return false;
    // Nothing to offer when the typed name is already the only match
    const only = this.matches().length === 1 ? this.matches()[0].name : null;
    return !(this.mode() === 'name' && only !== null && only === this.query());
  });

  constructor() {
    const renderer = inject(Renderer2);
    const listeners = [
      renderer.listen(this.host, 'focusin', () => this.onEnter()),
      renderer.listen(this.host, 'click', (e: Event) => this.onClick(e)),
      renderer.listen(this.host, 'input', () => this.onInput()),
      renderer.listen(this.host, 'keyup', (e: KeyboardEvent) => this.onCaretKey(e)),
      renderer.listen(this.host, 'focusout', (e: FocusEvent) => this.onFocusOut(e)),
      // Capture: an Enter that picks must not reach the field's own handlers
      renderer.listen(this.host, 'keydown', (e: KeyboardEvent) => this.onKeydown(e), {
        capture: true,
      }),
    ];
    const reposition = (): void => this.position();
    window.addEventListener('scroll', reposition, true);
    window.addEventListener('resize', reposition);
    inject(DestroyRef).onDestroy(() => {
      listeners.forEach((unlisten) => unlisten());
      window.removeEventListener('scroll', reposition, true);
      window.removeEventListener('resize', reposition);
    });

    afterRenderEffect(() => {
      const menu = this.menu()?.nativeElement;
      const active = this.open() ? this.active() : -1;
      const field = this.field();
      this.matches();
      if (field) this.describe(field, active);
      if (!menu) return;
      // Top layer: neither the scrolling side panel nor a transformed ancestor can clip it
      if (!menu.matches('[data-shown]')) {
        menu.setAttribute('data-shown', '');
        menu.showPopover?.();
      }
      this.position();
      menu.querySelector('[aria-selected="true"]')?.scrollIntoView?.({ block: 'nearest' });
    });
  }

  display(entry: VariableEntry): string {
    const name = entry.name + (entry.prefix ? '…' : '');
    return this.mode() === 'template' ? '${' + name + '}' : name;
  }

  pick(entry: VariableEntry): void {
    const field = this.field();
    if (!field) return;
    const token = this.token();
    const caret = field.selectionStart ?? field.value.length;
    const next =
      this.mode() === 'template' && token
        ? insertVariable(field.value, caret, token, entry.name, entry.prefix)
        : { value: entry.name, caret: entry.name.length };
    this.close();
    this.inserting = true;
    field.value = next.value;
    field.focus();
    field.setSelectionRange(next.caret, next.caret);
    field.dispatchEvent(new Event('input', { bubbles: true }));
    if (this.mode() === 'name') field.dispatchEvent(new Event('change', { bubbles: true }));
    this.inserting = false;
  }

  private field(): Field | null {
    return this.host.querySelector<Field>('input, textarea');
  }

  private close(): void {
    this.requested.set(false);
    this.active.set(-1);
  }

  /** A name field offers the whole dictionary until the user types. */
  private onEnter(): void {
    if (this.mode() !== 'name' || this.inserting || this.requested()) return;
    this.token.set(null);
    this.query.set('');
    this.active.set(-1);
    this.requested.set(true);
  }

  private onClick(event: Event): void {
    if (event.target !== this.field()) return;
    if (this.mode() === 'name') this.onEnter();
    else if (this.requested()) this.readToken();
  }

  private onInput(): void {
    if (this.inserting) return;
    if (this.mode() === 'name') {
      this.query.set(this.field()?.value ?? '');
      this.active.set(-1);
      this.requested.set(true);
    } else {
      this.readToken();
    }
  }

  private onCaretKey(event: KeyboardEvent): void {
    const moved = ['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key);
    if (moved && this.mode() === 'template' && this.requested()) this.readToken();
  }

  private readToken(): void {
    const field = this.field();
    if (!field) return;
    const token = templateToken(field.value, field.selectionStart ?? field.value.length);
    this.token.set(token);
    this.query.set(token?.query ?? '');
    // A lone "$" may be a currency sign: Enter keeps its meaning until the user picks with arrows
    this.active.set(token?.braced ? 0 : -1);
    this.requested.set(token !== null);
  }

  private onFocusOut(event: FocusEvent): void {
    if (!this.host.contains(event.relatedTarget as Node | null)) this.close();
  }

  private onKeydown(event: KeyboardEvent): void {
    if (!this.open() || event.isComposing) return;
    const count = this.matches().length;
    const active = this.active();
    if (event.key === 'Escape') {
      this.close();
    } else if (event.key === 'ArrowDown' && count) {
      this.active.set((active + 1) % count);
    } else if (event.key === 'ArrowUp' && count) {
      this.active.set(active <= 0 ? count - 1 : active - 1);
    } else if (event.key === 'Enter' && this.matches()[active]) {
      this.pick(this.matches()[active]);
    } else {
      if (event.key === 'Tab') this.close();
      return;
    }
    event.preventDefault();
    event.stopPropagation();
  }

  private describe(field: Field, active: number): void {
    const open = this.open();
    const set = (name: string, value: string | null): void => {
      if (value === null) field.removeAttribute(name);
      else field.setAttribute(name, value);
    };
    // A textarea keeps its multiline role
    if (field instanceof HTMLInputElement) {
      set('role', 'combobox');
      set('aria-expanded', String(open));
    }
    set('autocomplete', 'off');
    set('aria-autocomplete', 'list');
    set('aria-controls', open ? this.listId : null);
    set('aria-activedescendant', open && active >= 0 ? `${this.listId}-${active}` : null);
  }

  /** Under the field, or above it when there is more room there. */
  private position(): void {
    const menu = this.menu()?.nativeElement;
    const field = this.field();
    if (!menu || !field) return;
    const rect = field.getBoundingClientRect();
    const below = window.innerHeight - rect.bottom - GAP * 2;
    const above = rect.top - GAP * 2;
    const up = below < Math.min(menu.scrollHeight, MAX_HEIGHT) && above > below;
    Object.assign(menu.style, {
      left: `${rect.left}px`,
      width: `${rect.width}px`,
      top: up ? 'auto' : `${rect.bottom + GAP}px`,
      bottom: up ? `${window.innerHeight - rect.top + GAP}px` : 'auto',
      maxHeight: `${Math.max(0, Math.min(MAX_HEIGHT, up ? above : below))}px`,
    });
  }
}
