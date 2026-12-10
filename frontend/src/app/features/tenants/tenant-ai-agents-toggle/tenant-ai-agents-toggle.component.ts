import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { TranslocoModule } from '@jsverse/transloco';

let nextId = 0;

/** Platform entitlement "AI agents" switch, shared by the tenant add and edit modals. */
@Component({
  selector: 'app-tenant-ai-agents-toggle',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, TranslocoModule],
  templateUrl: './tenant-ai-agents-toggle.component.html',
  styleUrl: './tenant-ai-agents-toggle.component.scss',
})
export class TenantAiAgentsToggleComponent {
  readonly control = input.required<FormControl<boolean | null>>();

  readonly inputId = `tenant-ai-agents-${nextId++}`;
}
