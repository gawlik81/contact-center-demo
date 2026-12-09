import { ChangeDetectionStrategy, Component } from '@angular/core';
import { TranslocoModule } from '@jsverse/transloco';

/** Placeholder routed page; the configuration form is built by FE-193. */
@Component({
  selector: 'app-voicebot-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [TranslocoModule],
  template: `
    <section class="voicebot-page">
      <h1 class="voicebot-page__title">{{ 'nav.settingsAiVoicebot' | transloco }}</h1>
    </section>
  `,
  styles: `
    .voicebot-page {
      padding: var(--space-6, 24px);
    }
    .voicebot-page__title {
      margin: 0;
      color: var(--text-1);
      font-size: 1.25rem;
      font-weight: 600;
    }
  `,
})
export class VoicebotPageComponent {}
