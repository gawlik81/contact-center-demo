import {
  ChangeDetectionStrategy,
  ChangeDetectorRef,
  Component,
  DestroyRef,
  ElementRef,
  OnInit,
  ViewChild,
  computed,
  inject,
  signal,
} from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { TranslocoModule, TranslocoService } from '@jsverse/transloco';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { EMPTY, catchError, of } from 'rxjs';
import {
  SocialIntegration,
  SocialPlatform,
  WebhookSecretsRequest,
  WhatsAppConnectRequest,
} from '../../models/social-integration.model';
import { SocialIntegrationService } from '../../services/social-integration.service';
import { NotificationService } from '../../../../core/services/notification.service';
import { AuthService } from '../../../../core/services/auth.service';

interface PlatformCard {
  platform: SocialPlatform;
  label: string;
  descriptionKey: string;
  svgPath: string;
  color: string;
}

const PLATFORM_CARDS: PlatformCard[] = [
  {
    platform: 'FACEBOOK',
    label: 'Facebook',
    descriptionKey: 'integrations.social.facebookDescription',
    svgPath:
      'M24 12.073c0-6.627-5.373-12-12-12s-12 5.373-12 12c0 5.99 4.388 10.954 10.125 11.854v-8.385H7.078v-3.47h3.047V9.43c0-3.007 1.792-4.669 4.533-4.669 1.312 0 2.686.235 2.686.235v2.953H15.83c-1.491 0-1.956.925-1.956 1.874v2.25h3.328l-.532 3.47h-2.796v8.385C19.612 23.027 24 18.062 24 12.073z',
    color: '#1877F2',
  },
  {
    platform: 'INSTAGRAM',
    label: 'Instagram',
    descriptionKey: 'integrations.social.instagramDescription',
    svgPath:
      'M12 2.163c3.204 0 3.584.012 4.85.07 3.252.148 4.771 1.691 4.919 4.919.058 1.265.069 1.645.069 4.849 0 3.205-.012 3.584-.069 4.849-.149 3.225-1.664 4.771-4.919 4.919-1.266.058-1.644.07-4.85.07-3.204 0-3.584-.012-4.849-.07-3.26-.149-4.771-1.699-4.919-4.92-.058-1.265-.07-1.644-.07-4.849 0-3.204.013-3.583.07-4.849.149-3.227 1.664-4.771 4.919-4.919 1.266-.057 1.645-.069 4.849-.069zM12 0C8.741 0 8.333.014 7.053.072 2.695.272.273 2.69.073 7.052.014 8.333 0 8.741 0 12c0 3.259.014 3.668.072 4.948.2 4.358 2.618 6.78 6.98 6.98C8.333 23.986 8.741 24 12 24c3.259 0 3.668-.014 4.948-.072 4.354-.2 6.782-2.618 6.979-6.98.059-1.28.073-1.689.073-4.948 0-3.259-.014-3.667-.072-4.947-.196-4.354-2.617-6.78-6.979-6.98C15.668.014 15.259 0 12 0zm0 5.838a6.162 6.162 0 100 12.324 6.162 6.162 0 000-12.324zM12 16a4 4 0 110-8 4 4 0 010 8zm6.406-11.845a1.44 1.44 0 100 2.881 1.44 1.44 0 000-2.881z',
    color: '#E1306C',
  },
  {
    platform: 'WHATSAPP',
    label: 'WhatsApp',
    descriptionKey: 'integrations.social.whatsappDescription',
    svgPath:
      'M17.472 14.382c-.297-.149-1.758-.867-2.03-.967-.273-.099-.471-.148-.67.15-.197.297-.767.966-.94 1.164-.173.199-.347.223-.644.075-.297-.15-1.255-.463-2.39-1.475-.883-.788-1.48-1.761-1.653-2.059-.173-.297-.018-.458.13-.606.134-.133.298-.347.446-.52.149-.174.198-.298.298-.497.099-.198.05-.371-.025-.52-.075-.149-.669-1.612-.916-2.207-.242-.579-.487-.5-.669-.51-.173-.008-.371-.01-.57-.01-.198 0-.52.074-.792.372-.272.297-1.04 1.016-1.04 2.479 0 1.462 1.065 2.875 1.213 3.074.149.198 2.096 3.2 5.077 4.487.709.306 1.262.489 1.694.625.712.227 1.36.195 1.871.118.571-.085 1.758-.719 2.006-1.413.248-.694.248-1.289.173-1.413-.074-.124-.272-.198-.57-.347m-5.421 7.403h-.004a9.87 9.87 0 01-5.031-1.378l-.361-.214-3.741.982.998-3.648-.235-.374a9.86 9.86 0 01-1.51-5.26c.001-5.45 4.436-9.884 9.888-9.884 2.64 0 5.122 1.03 6.988 2.898a9.825 9.825 0 012.893 6.994c-.003 5.45-4.437 9.884-9.885 9.884m8.413-18.297A11.815 11.815 0 0012.05 0C5.495 0 .16 5.335.157 11.892c0 2.096.547 4.142 1.588 5.945L.057 24l6.305-1.654a11.882 11.882 0 005.683 1.448h.005c6.554 0 11.89-5.335 11.893-11.893a11.821 11.821 0 00-3.48-8.413z',
    color: '#25D366',
  },
];

@Component({
  imports: [TranslocoModule, NgTemplateOutlet],
  selector: 'app-social-integrations',
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './social-integrations.component.html',
  styleUrl: './social-integrations.component.scss',
})
export class SocialIntegrationsComponent implements OnInit {
  @ViewChild('disconnectDialogRef') private disconnectDialogRef!: ElementRef<HTMLDialogElement>;
  @ViewChild('whatsappConnectDialogRef')
  private whatsappConnectDialogRef!: ElementRef<HTMLDialogElement>;
  @ViewChild('secretsDialogRef') private secretsDialogRef!: ElementRef<HTMLDialogElement>;

  private readonly integrationService = inject(SocialIntegrationService);
  private readonly notifications = inject(NotificationService);
  private readonly transloco = inject(TranslocoService);
  private readonly auth = inject(AuthService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly cdr = inject(ChangeDetectorRef);
  private secretsTrigger: HTMLElement | null = null;
  private copiedTimer: ReturnType<typeof setTimeout> | null = null;

  readonly loading = signal(false);
  readonly connectingPlatform = signal<SocialPlatform | null>(null);
  readonly disconnecting = signal(false);
  readonly pendingDisconnect = signal<SocialIntegration | null>(null);

  readonly connectingWhatsapp = signal(false);
  readonly whatsappFormSubmitted = signal(false);
  readonly whatsappPhoneNumberId = signal('');
  readonly whatsappAccessToken = signal('');
  readonly whatsappAccessTokenVisible = signal(false);
  readonly whatsappDisplayName = signal('');
  readonly whatsappBusinessAccountId = signal('');
  readonly whatsappAppSecret = signal('');
  readonly whatsappAppSecretVisible = signal(false);
  readonly whatsappVerifyToken = signal('');
  readonly whatsappVerifyTokenVisible = signal(false);

  /** Webhook secrets dialog (BE-299). Only ADMIN may open it (the endpoint is ADMIN-only). */
  readonly isAdmin = computed(() => this.auth.currentRole() === 'ADMIN');
  readonly secretsIntegration = signal<SocialIntegration | null>(null);
  readonly savingSecrets = signal(false);
  readonly appSecretInput = signal('');
  readonly appSecretVisible = signal(false);
  readonly clearAppSecret = signal(false);
  readonly verifyTokenInput = signal('');
  readonly verifyTokenVisible = signal(false);
  readonly clearVerifyToken = signal(false);
  readonly urlCopied = signal(false);

  /** Matches the backend's @Size(max = 512) on appSecret / verifyToken. */
  readonly maxSecretLength = 512;

  /** Matches the backend's @Size(max = 255) on WhatsAppConnectRequest fields (accessToken excluded, no backend limit). */
  readonly maxFieldLength = 255;

  readonly integrations = signal<SocialIntegration[]>([]);

  readonly platformCards = PLATFORM_CARDS;

  readonly integrationMap = computed(() => {
    const map = new Map<SocialPlatform, SocialIntegration>();
    for (const integration of this.integrations()) {
      map.set(integration.platform, integration);
    }
    return map;
  });

  readonly whatsappFormValid = computed(() => {
    const phoneNumberId = this.whatsappPhoneNumberId().trim();
    const displayName = this.whatsappDisplayName().trim();
    const businessAccountId = this.whatsappBusinessAccountId().trim();
    const maxLen = this.maxFieldLength;
    return (
      phoneNumberId.length > 0 &&
      phoneNumberId.length <= maxLen &&
      this.whatsappAccessToken().trim().length > 0 &&
      displayName.length > 0 &&
      displayName.length <= maxLen &&
      businessAccountId.length <= maxLen &&
      this.whatsappAppSecret().trim().length <= this.maxSecretLength &&
      this.whatsappVerifyToken().trim().length <= this.maxSecretLength
    );
  });

  /** Body to send: null = unchanged (empty input), '' = explicit clear, otherwise the new value. */
  readonly secretsRequest = computed<WebhookSecretsRequest>(() => ({
    appSecret: this.clearAppSecret() ? '' : this.appSecretInput().trim() || null,
    verifyToken: this.clearVerifyToken() ? '' : this.verifyTokenInput().trim() || null,
  }));

  readonly secretsHasChanges = computed(() => {
    const req = this.secretsRequest();
    return req.appSecret !== null || req.verifyToken !== null;
  });

  readonly secretsWebhookUrl = computed(() => {
    const integration = this.secretsIntegration();
    return integration ? this.webhookUrlFor(integration) : '';
  });

  readonly secretsPlatformLabel = computed(() => {
    const integration = this.secretsIntegration();
    return integration ? this.platformLabel(integration.platform) : '';
  });

  /** Over-long input is reported visibly (no silent maxlength truncation of pasted values). */
  readonly secretsTooLong = computed(
    () =>
      this.appSecretInput().trim().length > this.maxSecretLength ||
      this.verifyTokenInput().trim().length > this.maxSecretLength,
  );

  ngOnInit(): void {
    this.destroyRef.onDestroy(() => {
      if (this.copiedTimer) clearTimeout(this.copiedTimer);
    });
    this.loadIntegrations();
  }

  loadIntegrations(): void {
    this.loading.set(true);
    this.integrationService
      .getIntegrations()
      .pipe(
        catchError(() => {
          this.notifications.error(this.transloco.translate('integrations.social.errorLoad'));
          return of([]);
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((list) => {
        this.integrations.set(list);
        this.loading.set(false);
      });
  }

  connectPlatform(platform: SocialPlatform): void {
    this.connectingPlatform.set(platform);
    this.integrationService
      .initiateOAuth(platform)
      .pipe(
        catchError(() => {
          this.notifications.error(this.transloco.translate('integrations.social.errorConnect'));
          this.connectingPlatform.set(null);
          return of(null);
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((res) => {
        if (res) {
          window.location.href = res.authorizationUrl;
        } else {
          this.connectingPlatform.set(null);
        }
      });
  }

  openDisconnectDialog(integration: SocialIntegration): void {
    this.pendingDisconnect.set(integration);
    this.disconnectDialogRef.nativeElement.showModal();
  }

  closeDisconnectDialog(): void {
    this.disconnectDialogRef.nativeElement.close();
    this.pendingDisconnect.set(null);
  }

  confirmDisconnect(): void {
    const integration = this.pendingDisconnect();
    if (!integration) return;

    this.disconnecting.set(true);
    this.integrationService
      .deleteIntegration(integration.integrationId)
      .pipe(
        catchError(() => {
          this.notifications.error(this.transloco.translate('integrations.social.errorDisconnect'));
          this.disconnecting.set(false);
          return EMPTY;
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe(() => {
        this.notifications.success(
          this.transloco.translate('integrations.social.successDisconnect'),
        );
        this.disconnectDialogRef.nativeElement.close();
        this.pendingDisconnect.set(null);
        this.disconnecting.set(false);
        this.loadIntegrations();
      });
  }

  openWhatsappConnectDialog(): void {
    this.whatsappPhoneNumberId.set('');
    this.whatsappAccessToken.set('');
    this.whatsappAccessTokenVisible.set(false);
    this.whatsappDisplayName.set('');
    this.whatsappBusinessAccountId.set('');
    this.whatsappAppSecret.set('');
    this.whatsappAppSecretVisible.set(false);
    this.whatsappVerifyToken.set('');
    this.whatsappVerifyTokenVisible.set(false);
    this.whatsappFormSubmitted.set(false);
    this.whatsappConnectDialogRef.nativeElement.showModal();
  }

  closeWhatsappConnectDialog(): void {
    if (this.connectingWhatsapp()) return;
    this.whatsappConnectDialogRef.nativeElement.close();
  }

  /**
   * Handles the native `cancel` event fired when the dialog is closed via the
   * Escape key. Without this, Escape bypasses the `connectingWhatsapp()` guard
   * that the "Anuluj" button respects, letting the dialog close mid-request.
   */
  onWhatsappDialogCancel(event: Event): void {
    if (this.connectingWhatsapp()) {
      event.preventDefault();
    }
  }

  toggleWhatsappAccessTokenVisibility(): void {
    this.whatsappAccessTokenVisible.update((visible) => !visible);
  }

  onWhatsappFormSubmit(event: Event): void {
    event.preventDefault();
    this.submitWhatsappConnect();
  }

  toggleWhatsappAppSecretVisibility(): void {
    this.whatsappAppSecretVisible.update((visible) => !visible);
  }

  toggleWhatsappVerifyTokenVisibility(): void {
    this.whatsappVerifyTokenVisible.update((visible) => !visible);
  }

  /** Fallback webhook URL, e.g. https://host/api/webhooks/facebook (no trailing slash). */
  webhookUrl(platform: SocialPlatform): string {
    return `${window.location.origin}/api/webhooks/${platform.toLowerCase()}`;
  }

  /** Prefers the URL reported by the backend; falls back to the one built from the origin. */
  webhookUrlFor(integration: SocialIntegration): string {
    return integration.webhookUrl?.trim() || this.webhookUrl(integration.platform);
  }

  platformLabel(platform: SocialPlatform): string {
    return PLATFORM_CARDS.find((c) => c.platform === platform)?.label ?? platform;
  }

  openSecretsDialog(integration: SocialIntegration): void {
    if (!this.isAdmin()) return;
    this.secretsIntegration.set(integration);
    this.appSecretInput.set('');
    this.appSecretVisible.set(false);
    this.clearAppSecret.set(false);
    this.verifyTokenInput.set('');
    this.verifyTokenVisible.set(false);
    this.clearVerifyToken.set(false);
    this.urlCopied.set(false);
    this.secretsTrigger = document.activeElement as HTMLElement | null;
    // Render the dialog body before showModal(): the browser picks the initial focus target and
    // resolves aria-labelledby at that moment, so the content must already be in the DOM.
    this.cdr.detectChanges();
    const dialog = this.secretsDialogRef.nativeElement;
    dialog.showModal();
    dialog.querySelector<HTMLInputElement>('#secrets-app-secret')?.focus();
  }

  closeSecretsDialog(): void {
    if (this.savingSecrets()) return;
    this.secretsDialogRef.nativeElement.close();
  }

  onSecretsDialogCancel(event: Event): void {
    if (this.savingSecrets()) {
      event.preventDefault();
    }
  }

  /** Clearing a stored value supersedes any text typed in the field. */
  setClearAppSecret(checked: boolean): void {
    this.clearAppSecret.set(checked);
    if (checked) this.appSecretInput.set('');
  }

  setClearVerifyToken(checked: boolean): void {
    this.clearVerifyToken.set(checked);
    if (checked) this.verifyTokenInput.set('');
  }

  onSecretsSubmit(event: Event): void {
    event.preventDefault();
    const integration = this.secretsIntegration();
    if (
      !integration ||
      !this.secretsHasChanges() ||
      this.secretsTooLong() ||
      this.savingSecrets()
    ) {
      return;
    }

    this.savingSecrets.set(true);
    this.integrationService
      .updateWebhookSecrets(integration.integrationId, this.secretsRequest())
      .pipe(
        catchError(() => {
          this.notifications.error(this.transloco.translate('integrations.social.errorSecrets'));
          this.savingSecrets.set(false);
          return EMPTY;
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((updated) => {
        this.integrations.update((list) =>
          list.map((i) => (i.integrationId === updated.integrationId ? updated : i)),
        );
        this.notifications.success(this.transloco.translate('integrations.social.successSecrets'));
        this.savingSecrets.set(false);
        // Drop typed secrets from memory as soon as they are persisted.
        this.appSecretInput.set('');
        this.verifyTokenInput.set('');
        this.secretsDialogRef.nativeElement.close();
      });
  }

  /** Wipes typed secrets whenever the dialog closes (Save, Cancel or Escape). */
  onSecretsDialogClosed(): void {
    this.secretsIntegration.set(null);
    this.secretsTrigger?.focus();
    this.secretsTrigger = null;
    this.appSecretInput.set('');
    this.verifyTokenInput.set('');
    this.appSecretVisible.set(false);
    this.verifyTokenVisible.set(false);
  }

  onWhatsappDialogClosed(): void {
    this.whatsappAccessToken.set('');
    this.whatsappAppSecret.set('');
    this.whatsappVerifyToken.set('');
  }

  copyWebhookUrl(url: string): void {
    if (!navigator.clipboard) {
      this.notifications.error(this.transloco.translate('integrations.social.urlCopyFailed'));
      return;
    }
    navigator.clipboard.writeText(url).then(
      () => {
        this.urlCopied.set(true);
        if (this.copiedTimer) clearTimeout(this.copiedTimer);
        this.copiedTimer = setTimeout(() => this.urlCopied.set(false), 2000);
      },
      () => this.notifications.error(this.transloco.translate('integrations.social.urlCopyFailed')),
    );
  }

  private submitWhatsappConnect(): void {
    this.whatsappFormSubmitted.set(true);
    if (!this.whatsappFormValid() || this.connectingWhatsapp()) return;

    const request: WhatsAppConnectRequest = {
      phoneNumberId: this.whatsappPhoneNumberId().trim(),
      accessToken: this.whatsappAccessToken().trim(),
      displayName: this.whatsappDisplayName().trim(),
      businessAccountId: this.whatsappBusinessAccountId().trim() || undefined,
      appSecret: this.whatsappAppSecret().trim() || undefined,
      verifyToken: this.whatsappVerifyToken().trim() || undefined,
    };

    this.connectingWhatsapp.set(true);
    this.integrationService
      .connectWhatsApp(request)
      .pipe(
        catchError(() => {
          this.notifications.error(this.transloco.translate('integrations.social.errorConnect'));
          this.connectingWhatsapp.set(false);
          return EMPTY;
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe(() => {
        this.notifications.success(this.transloco.translate('integrations.social.successConnect'));
        this.connectingWhatsapp.set(false);
        this.whatsappConnectDialogRef.nativeElement.close();
        this.loadIntegrations();
      });
  }

  getWebhookStatusLabel(status: string): string {
    return this.transloco.translate(`integrations.social.webhookStatus.${status}`);
  }

  formatDate(iso: string | null): string {
    if (!iso) return '—';
    const locale = this.transloco.getActiveLang();
    return new Date(iso).toLocaleDateString(locale, {
      day: '2-digit',
      month: '2-digit',
      year: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
    });
  }
}
