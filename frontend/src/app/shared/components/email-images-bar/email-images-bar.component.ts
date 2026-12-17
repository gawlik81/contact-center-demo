import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { TranslocoModule } from '@jsverse/transloco';

let nextId = 0;

/**
 * Bar above an e-mail body that has remote images (FE-162): says whether they are blocked and
 * toggles them for this one message. Holds no state; the owner decides and never persists it.
 * One button for both directions, so keyboard focus stays where it was.
 */
@Component({
  selector: 'cc-email-images-bar',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [TranslocoModule],
  templateUrl: './email-images-bar.component.html',
  styleUrl: './email-images-bar.component.scss',
})
export class EmailImagesBarComponent {
  readonly shown = input.required<boolean>();
  /** Tells apart the buttons of several messages for screen reader users. */
  readonly sender = input.required<string>();

  readonly toggled = output<void>();

  protected readonly hintId = `email-images-hint-${nextId++}`;
}
