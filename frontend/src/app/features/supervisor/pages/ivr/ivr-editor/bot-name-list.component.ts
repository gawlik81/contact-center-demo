import {
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  input,
  linkedSignal,
  output,
  viewChild,
} from '@angular/core';
import { TranslocoModule } from '@jsverse/transloco';
import {
  BOT_MAX_NAMES,
  BotListKind,
  BotNameError,
  botNameError,
  isForbiddenInput,
} from './bot-variables';
import { VariableEntry } from './variable-dictionary';
import { VariableSuggestComponent } from './variable-suggest.component';

/** One of the two name lists of the VOICEBOT node: add, remove, preview of the resulting variable. */
@Component({
  selector: 'app-bot-name-list',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [TranslocoModule, VariableSuggestComponent],
  templateUrl: './bot-name-list.component.html',
  styleUrl: './bot-name-list.component.scss',
})
export class BotNameListComponent {
  readonly kind = input.required<BotListKind>();
  readonly nodeId = input.required<string>();
  readonly names = input.required<readonly string[]>();
  /** Offered in the input; any other name can still be typed. */
  readonly suggestions = input<readonly VariableEntry[]>([]);
  /** Typed but not added text; kept by the parent, so it survives a change of node. */
  readonly pending = input('');
  readonly namesChange = output<string[]>();
  readonly pendingChange = output<string>();

  private readonly field = viewChild.required<ElementRef<HTMLInputElement>>('field');

  readonly max = BOT_MAX_NAMES;
  readonly id = computed(() => `bot-${this.kind()}-${this.nodeId()}`);

  /** Shown again when the panel returns to a node with a refused name. */
  readonly error = linkedSignal<string, BotNameError | null>({
    source: this.nodeId,
    computation: () => {
      const name = this.pending().trim();
      return name ? botNameError(this.kind(), name, this.names()) : null;
    },
  });

  /** Stored names the backend no longer accepts. */
  readonly refused = computed(() =>
    this.kind() === 'input' ? this.names().filter(isForbiddenInput).join(', ') : '',
  );

  preview(name: string): string {
    return this.kind() === 'collected' ? '${bot_' + name + '}' : '{{ivr_' + name + '}}';
  }

  onDraft(value: string): void {
    this.pendingChange.emit(value);
    this.error.set(null);
  }

  /** Also runs on `change`, so a typed name is not lost when the user goes straight to "Save". */
  add(): void {
    const name = this.field().nativeElement.value.trim();
    if (!name) return;
    const error = botNameError(this.kind(), name, this.names());
    this.error.set(error);
    if (error) return;
    this.namesChange.emit([...this.names(), name]);
    this.pendingChange.emit('');
    this.field().nativeElement.value = '';
  }

  remove(index: number): void {
    this.namesChange.emit(this.names().filter((_, i) => i !== index));
    this.error.set(null);
    this.field().nativeElement.focus();
  }
}
