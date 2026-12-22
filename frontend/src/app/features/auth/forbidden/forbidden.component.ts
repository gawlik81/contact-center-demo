import { Component, ChangeDetectionStrategy, inject } from '@angular/core';
import { Router } from '@angular/router';
import { TranslocoModule } from '@jsverse/transloco';
import { AuthService } from '../../../core/services/auth.service';

@Component({
  selector: 'app-forbidden',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [TranslocoModule],
  template: `
    <div class="forbidden-container">
      <div class="forbidden-card">
        <div class="icon" aria-hidden="true">403</div>
        <h1>{{ 'auth.forbidden.title' | transloco }}</h1>
        <p>{{ 'auth.forbidden.message' | transloco }}</p>
        <div class="actions">
          <button (click)="goBack()">{{ 'auth.forbidden.back' | transloco }}</button>
          <button class="secondary" (click)="logout()">
            {{ 'auth.forbidden.logout' | transloco }}
          </button>
        </div>
      </div>
    </div>
  `,
  styles: `
    .forbidden-container {
      display: flex;
      align-items: center;
      justify-content: center;
      min-height: 100vh;
      background: var(--bg-app);
    }
    .forbidden-card {
      background: var(--bg-surface);
      padding: 3rem 2rem;
      border-radius: var(--radius-lg);
      box-shadow: var(--shadow-lg);
      text-align: center;
      max-width: 420px;
    }
    .icon {
      font-size: 4rem;
      font-weight: 700;
      color: var(--danger-text);
      margin-bottom: 0.5rem;
    }
    h1 {
      margin: 0 0 0.5rem;
      font-size: 1.5rem;
      color: var(--text-strong);
    }
    p {
      color: var(--text-muted);
      margin-bottom: 2rem;
    }
    .actions {
      display: flex;
      gap: 0.75rem;
      justify-content: center;
    }
    button {
      box-sizing: border-box;
      min-height: var(--size-control);
      padding: 0 var(--space-4);
      border: none;
      border-radius: var(--radius-sm);
      font-size: 13px;
      font-weight: 500;
      line-height: 18px;
      cursor: pointer;
      background: var(--accent);
      color: var(--on-accent);
    }
    button:hover {
      background: var(--on-accent-soft);
    }
    button.secondary {
      background: var(--surface-muted);
      color: var(--text-strong);
    }
    button.secondary:hover {
      background: var(--border-dashed);
    }
  `,
})
export class ForbiddenComponent {
  private readonly router = inject(Router);
  private readonly authService = inject(AuthService);

  goBack(): void {
    const role = this.authService.getUserRole();
    if (role) {
      this.router.navigate([this.authService.getRoleDefaultRoute(role)]);
    } else {
      this.router.navigate(['/auth/login']);
    }
  }

  logout(): void {
    this.authService.logout();
  }
}
