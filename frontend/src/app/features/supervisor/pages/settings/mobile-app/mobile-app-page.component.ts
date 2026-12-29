import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { TranslocoModule } from '@jsverse/transloco';
import { AuthService } from '../../../../../core/services/auth.service';
import { MobileAppSettingsComponent } from '../../../../tenants/mobile-app-settings/mobile-app-settings.component';

/** Tenant ADMIN settings of the agent mobile app (FE-219). The tenant comes from the JWT. */
@Component({
  selector: 'app-mobile-app-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [TranslocoModule, MobileAppSettingsComponent],
  template: `
    <div class="mobile-page">
      <h1>{{ 'mobileApp.title' | transloco }}</h1>
      @if (tenantId(); as id) {
        <app-mobile-app-settings [tenantId]="id" [showDisabledNotice]="true" [showTitle]="false" />
      } @else {
        <p role="alert">{{ 'mobileApp.errors.load' | transloco }}</p>
      }
    </div>
  `,
  styles: `
    .mobile-page {
      box-sizing: border-box;
      max-width: 720px;
      margin: 0 auto;
      padding: var(--space-8);
    }

    h1 {
      margin: 0 0 var(--space-4);
      font-size: 1.5rem;
      font-weight: 600;
      color: var(--text-strong);
    }
  `,
})
export class MobileAppPageComponent {
  protected readonly tenantId = inject(AuthService).currentTenantId;
}
