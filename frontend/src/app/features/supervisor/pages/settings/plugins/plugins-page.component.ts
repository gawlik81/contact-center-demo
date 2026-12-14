import { TranslocoModule, TranslocoService } from '@jsverse/transloco';
import { NgClass } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  OnInit,
  ViewChild,
  computed,
  inject,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, of } from 'rxjs';
import { NotificationService } from '../../../../../core/services/notification.service';
import { ConfirmDialogComponent } from '../../../../../shared/components/confirm-dialog/confirm-dialog.component';
import { PluginAdminService } from '../../../../plugins/services/plugin-admin.service';
import {
  PluginHealthStatus,
  PluginVersionDto,
  TenantPluginInstallationDto,
} from '../../../../plugins/models/plugin.model';

const MAX_JAR_SIZE_BYTES = 50 * 1024 * 1024;

@Component({
  selector: 'app-plugins-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [TranslocoModule, NgClass, ConfirmDialogComponent],
  templateUrl: './plugins-page.component.html',
  styleUrl: './plugins-page.component.scss',
})
export class PluginsPageComponent implements OnInit {
  @ViewChild('installDialog') private installDialogRef!: ElementRef<HTMLDialogElement>;
  @ViewChild('configDialog') private configDialogRef!: ElementRef<HTMLDialogElement>;
  @ViewChild('fileInput') private fileInputRef!: ElementRef<HTMLInputElement>;

  private readonly pluginAdminService = inject(PluginAdminService);
  private readonly notifications = inject(NotificationService);
  private readonly transloco = inject(TranslocoService);
  private readonly destroyRef = inject(DestroyRef);

  // ---- Upload state ----

  readonly uploading = signal(false);
  readonly isDragOver = signal(false);
  readonly uploadResult = signal<PluginVersionDto | null>(null);
  readonly uploadClientError = signal<string | null>(null);

  /**
   * Przełącznik „Zastąp istniejącą wersję” (overwrite). Domyślnie wyłączony — nigdy nie
   * włączamy go automatycznie po konflikcie, decyzja należy do użytkownika.
   */
  readonly overwriteEnabled = signal(false);
  /** Ponowny upload tej samej wersji bez overwrite zwrócił 409 — pokazujemy podpowiedź inline. */
  readonly uploadConflict = signal(false);

  readonly uploadIsRejected = computed(() => this.uploadResult()?.status === 'REJECTED');
  readonly uploadIsInstallable = computed(() => {
    const status = this.uploadResult()?.status;
    return status === 'VALIDATED' || status === 'PENDING_REVIEW';
  });

  // ---- Installations list state ----

  readonly loading = signal(true);
  readonly loadError = signal(false);
  readonly installations = signal<TenantPluginInstallationDto[]>([]);

  /** Zbiór `pluginVersionId` już zainstalowanych przez tenanta — do odfiltrowania w katalogu. */
  readonly installedVersionIds = computed(
    () => new Set(this.installations().map((i) => i.pluginVersionId)),
  );

  // ---- Catalog state (BE-110) ----
  //
  // Skąd ta sekcja: upload, który przeszedł walidację, ale zapis do bazy zawiódł (np. wersja
  // już istniała w katalogu z wcześniejszej, częściowo nieudanej próby) nigdy nie zwraca
  // pluginVersionId — uploadResult() zostaje null, więc przycisk "Zainstaluj" sekcji uploadu
  // nigdy się nie pojawia. Katalog daje niezależną od historii uploadu ścieżkę instalacji.

  readonly catalogLoading = signal(true);
  readonly catalogError = signal(false);
  readonly catalog = signal<PluginVersionDto[]>([]);

  /** Wersje katalogu jeszcze nie zainstalowane przez tenanta. */
  readonly catalogToShow = computed(() => {
    const installedIds = this.installedVersionIds();
    return this.catalog().filter((v) => !installedIds.has(v.id));
  });

  // ---- Install dialog state ----
  //
  // Uogólnione na dwa źródła: świeży uploadResult() (sekcja uploadu) lub wersja wybrana
  // z catalogToShow() (sekcja katalogu) — installDialogTarget jest jedynym źródłem prawdy
  // dla samego dialogu, niezależnie skąd pochodzi.

  readonly installDialogTarget = signal<PluginVersionDto | null>(null);
  readonly grantedPermissions = signal<Set<string>>(new Set());
  readonly installing = signal(false);

  // ---- Delete catalog version confirm dialog state ----

  readonly targetDeleteCatalogVersion = signal<PluginVersionDto | null>(null);
  readonly deletingCatalogVersion = signal(false);

  readonly deleteCatalogVersionMessage = computed(() => {
    const version = this.targetDeleteCatalogVersion();
    if (!version) return '';
    return this.transloco.translate('supervisor.settings.plugins.confirmDeleteCatalog', {
      name: version.displayName,
      version: version.version,
    });
  });

  // ---- Uninstall confirm dialog state ----

  readonly targetUninstall = signal<TenantPluginInstallationDto | null>(null);
  readonly uninstalling = signal(false);

  readonly uninstallMessage = computed(() => {
    const installation = this.targetUninstall();
    if (!installation) return '';
    return this.transloco.translate('supervisor.settings.plugins.confirmUninstall', {
      name: installation.displayName,
    });
  });

  /** Per-installation pending action flag (enable/disable/rollback), keyed by installation id. */
  readonly pendingActionIds = signal<Set<string>>(new Set());

  // ---- Config dialog state (EPIC-28) ----
  //
  // Backend nie udostępnia GET dla konfiguracji (wartości szyfrowane AES-256-GCM, write-only
  // z założeń bezpieczeństwa) — formularz zawsze startuje z jednym pustym wierszem, nigdy nie
  // "wczytuje" poprzednio zapisanych wartości. Reprezentacja czystymi sygnałami (nie
  // ReactiveFormsModule) dla konsystencji z resztą komponentu, który nigdzie nie używa
  // reactive forms.

  readonly configDialogTarget = signal<TenantPluginInstallationDto | null>(null);
  readonly configRows = signal<
    { key: string; value: string; secret: boolean; showValue: boolean }[]
  >([]);
  readonly savingConfig = signal(false);
  /** true podczas ładowania istniejącej konfiguracji przed otwarciem dialogu */
  readonly configDialogLoading = signal(false);

  /** Klucze (po trim) wierszy z niepustym key — używane do walidacji duplikatów. */
  private readonly nonEmptyConfigKeys = computed(() =>
    this.configRows()
      .map((row) => row.key.trim())
      .filter((key) => key.length > 0),
  );

  readonly hasDuplicateConfigKeys = computed(() => {
    const keys = this.nonEmptyConfigKeys();
    return new Set(keys).size !== keys.length;
  });

  readonly canSaveConfig = computed(
    () => this.nonEmptyConfigKeys().length > 0 && !this.hasDuplicateConfigKeys(),
  );

  ngOnInit(): void {
    this.loadInstallations();
    this.loadCatalog();
  }

  // ---- Upload ----

  onDragOver(event: DragEvent): void {
    event.preventDefault();
    this.isDragOver.set(true);
  }

  onDragLeave(event: DragEvent): void {
    event.preventDefault();
    this.isDragOver.set(false);
  }

  onDrop(event: DragEvent): void {
    event.preventDefault();
    this.isDragOver.set(false);
    const file = event.dataTransfer?.files?.[0];
    if (file) this.handleFile(file);
  }

  onFileSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    if (file) this.handleFile(file);
    input.value = '';
  }

  openFilePicker(): void {
    this.fileInputRef.nativeElement.click();
  }

  onOverwriteToggle(event: Event): void {
    this.overwriteEnabled.set((event.target as HTMLInputElement).checked);
  }

  private handleFile(file: File): void {
    this.uploadClientError.set(null);
    this.uploadConflict.set(false);
    this.uploadResult.set(null);

    if (!file.name.toLowerCase().endsWith('.jar')) {
      this.uploadClientError.set(
        this.transloco.translate('supervisor.settings.plugins.errorInvalidExtension'),
      );
      return;
    }
    if (file.size > MAX_JAR_SIZE_BYTES) {
      this.uploadClientError.set(
        this.transloco.translate('supervisor.settings.plugins.errorTooLarge'),
      );
      return;
    }

    this.uploading.set(true);
    this.pluginAdminService
      .uploadJar(file, this.overwriteEnabled())
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (result) => {
          this.uploading.set(false);
          this.uploadResult.set(result);
          if (result.status === 'REJECTED') {
            this.notifications.error(
              this.transloco.translate('supervisor.settings.plugins.errorRejected'),
            );
          } else {
            this.notifications.success(
              this.transloco.translate('supervisor.settings.plugins.successUpload'),
            );
          }
        },
        error: (err: unknown) => {
          this.uploading.set(false);
          // 409 przy overwrite=false: pokazujemy inline podpowiedź o przełączniku (bez toastu,
          // żeby nie dublować komunikatu). Przy overwrite=true 409 to zwykły błąd — toast.
          if (this.isConflict(err) && !this.overwriteEnabled()) {
            this.uploadConflict.set(true);
            return;
          }
          this.notifications.error(
            this.transloco.translate('supervisor.settings.plugins.errorUpload'),
          );
        },
      });
  }

  private isConflict(err: unknown): boolean {
    return err instanceof HttpErrorResponse && err.status === 409;
  }

  clearUploadResult(): void {
    this.uploadResult.set(null);
    this.uploadClientError.set(null);
    this.uploadConflict.set(false);
  }

  // ---- Installations list ----

  loadInstallations(): void {
    this.loading.set(true);
    this.loadError.set(false);
    this.pluginAdminService
      .listInstallations()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (list) => {
          this.installations.set(list);
          this.loading.set(false);
        },
        error: () => {
          this.loadError.set(true);
          this.loading.set(false);
        },
      });
  }

  // ---- Catalog ----

  loadCatalog(): void {
    this.catalogLoading.set(true);
    this.catalogError.set(false);
    this.pluginAdminService
      .listCatalog()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (list) => {
          this.catalog.set(list);
          this.catalogLoading.set(false);
        },
        error: () => {
          this.catalogError.set(true);
          this.catalogLoading.set(false);
        },
      });
  }

  isCatalogVersionInstallable(version: PluginVersionDto): boolean {
    return version.status === 'VALIDATED' || version.status === 'PENDING_REVIEW';
  }

  healthBadgeClass(status: PluginHealthStatus): string {
    switch (status) {
      case 'HEALTHY':
        return 'pp-badge--healthy';
      case 'DEGRADED':
        return 'pp-badge--degraded';
      case 'DISABLED_BY_ADMIN':
        return 'pp-badge--disabled';
    }
  }

  /**
   * Znajduje starszą, wyłączoną instalację tego samego `pluginKey` — kandydata na `targetId`
   * do rollbacku. Zwraca `null` gdy nie istnieje (np. tylko jedna wersja zainstalowana).
   */
  rollbackTargetFor(installation: TenantPluginInstallationDto): TenantPluginInstallationDto | null {
    const candidates = this.installations().filter(
      (i) =>
        i.pluginKey === installation.pluginKey && i.id !== installation.id && i.enabled === false,
    );
    if (candidates.length === 0) return null;
    return candidates.reduce((oldest, current) =>
      new Date(current.installedAt) < new Date(oldest.installedAt) ? current : oldest,
    );
  }

  isPending(installationId: string): boolean {
    return this.pendingActionIds().has(installationId);
  }

  private setPending(installationId: string, pending: boolean): void {
    this.pendingActionIds.update((set) => {
      const next = new Set(set);
      if (pending) next.add(installationId);
      else next.delete(installationId);
      return next;
    });
  }

  toggleEnabled(installation: TenantPluginInstallationDto, event: Event): void {
    const checkbox = event.target instanceof HTMLInputElement ? event.target : null;
    if (this.isPending(installation.id)) {
      if (checkbox) checkbox.checked = installation.enabled;
      return;
    }
    this.setPending(installation.id, true);
    const action$ = installation.enabled
      ? this.pluginAdminService.disable(installation.id)
      : this.pluginAdminService.enable(installation.id);

    action$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.setPending(installation.id, false);
        this.installations.update((list) =>
          list.map((i) => (i.id === installation.id ? { ...i, enabled: !i.enabled } : i)),
        );
        this.notifications.success(
          this.transloco.translate(
            installation.enabled
              ? 'supervisor.settings.plugins.successDisabled'
              : 'supervisor.settings.plugins.successEnabled',
          ),
        );
      },
      error: () => {
        // The global HTTP interceptor already showed the (single) error toast.
        this.setPending(installation.id, false);
        // The native click already flipped the DOM state, but the model did not change, so the
        // [checked] binding will not re-render: restore the control to the real state by hand.
        if (checkbox) checkbox.checked = installation.enabled;
      },
    });
  }

  rollback(installation: TenantPluginInstallationDto): void {
    const target = this.rollbackTargetFor(installation);
    if (!target || this.isPending(installation.id)) return;

    this.setPending(installation.id, true);
    this.pluginAdminService
      .rollback(installation.id, target.id)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          this.setPending(installation.id, false);
          this.notifications.success(
            this.transloco.translate('supervisor.settings.plugins.successRollback'),
          );
          this.loadInstallations();
        },
        error: () => {
          // The global HTTP interceptor already showed the error toast.
          this.setPending(installation.id, false);
        },
      });
  }

  // ---- Install dialog ----

  openInstallDialog(version: PluginVersionDto): void {
    this.installDialogTarget.set(version);
    this.grantedPermissions.set(new Set());
    this.installDialogRef.nativeElement.showModal();
  }

  closeInstallDialog(): void {
    this.installDialogRef.nativeElement.close();
    this.installDialogTarget.set(null);
  }

  isPermissionGranted(permission: string): boolean {
    return this.grantedPermissions().has(permission);
  }

  togglePermission(permission: string): void {
    this.grantedPermissions.update((set) => {
      const next = new Set(set);
      if (next.has(permission)) next.delete(permission);
      else next.add(permission);
      return next;
    });
  }

  confirmInstall(): void {
    const version = this.installDialogTarget();
    if (!version || this.installing()) return;

    this.installing.set(true);
    this.pluginAdminService
      .install({
        pluginVersionId: version.id,
        grantedPermissions: Array.from(this.grantedPermissions()),
      })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          this.installing.set(false);
          this.closeInstallDialog();
          this.clearUploadResult();
          this.notifications.success(
            this.transloco.translate('supervisor.settings.plugins.successInstall'),
          );
          this.loadInstallations();
          this.loadCatalog();
        },
        error: () => {
          this.installing.set(false);
          this.notifications.error(
            this.transloco.translate('supervisor.settings.plugins.errorInstall'),
          );
        },
      });
  }

  // ---- Delete catalog version dialog ----

  openDeleteCatalogDialog(version: PluginVersionDto): void {
    this.targetDeleteCatalogVersion.set(version);
  }

  cancelDeleteCatalog(): void {
    this.targetDeleteCatalogVersion.set(null);
  }

  confirmDeleteCatalog(): void {
    const version = this.targetDeleteCatalogVersion();
    if (!version) return;

    this.deletingCatalogVersion.set(true);
    this.pluginAdminService
      .deleteFromCatalog(version.id)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          this.deletingCatalogVersion.set(false);
          this.targetDeleteCatalogVersion.set(null);
          this.catalog.update((list) => list.filter((v) => v.id !== version.id));
          this.notifications.success(
            this.transloco.translate('supervisor.settings.plugins.successDeleteCatalog'),
          );
        },
        error: () => {
          this.deletingCatalogVersion.set(false);
          this.notifications.error(
            this.transloco.translate('supervisor.settings.plugins.errorDeleteCatalog'),
          );
        },
      });
  }

  // ---- Uninstall confirm dialog ----

  openUninstallDialog(installation: TenantPluginInstallationDto): void {
    this.targetUninstall.set(installation);
  }

  cancelUninstall(): void {
    this.targetUninstall.set(null);
  }

  confirmUninstall(): void {
    const installation = this.targetUninstall();
    if (!installation) return;

    this.uninstalling.set(true);
    this.pluginAdminService
      .uninstall(installation.id)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          this.uninstalling.set(false);
          this.targetUninstall.set(null);
          this.installations.update((list) => list.filter((i) => i.id !== installation.id));
          this.notifications.success(
            this.transloco.translate('supervisor.settings.plugins.successUninstall'),
          );
        },
        error: () => {
          this.uninstalling.set(false);
          this.notifications.error(
            this.transloco.translate('supervisor.settings.plugins.errorUninstall'),
          );
        },
      });
  }

  // ---- Config dialog (EPIC-28) ----

  openConfigDialog(installation: TenantPluginInstallationDto): void {
    if (installation.configuredKeys.length > 0) {
      this.configDialogLoading.set(true);
      this.pluginAdminService
        .getConfigEntries(installation.id)
        .pipe(
          catchError((err) => {
            console.error(
              '[PluginsPage] Failed to load config entries, falling back to empty form',
              err,
            );
            return of(null);
          }),
          takeUntilDestroyed(this.destroyRef),
        )
        .subscribe((entries) => {
          this.configDialogLoading.set(false);
          this.configDialogTarget.set(installation);
          if (entries) {
            this.configRows.set(
              entries.map((e) => ({
                key: e.key,
                value: e.value ?? '',
                secret: e.secret,
                showValue: !e.secret,
              })),
            );
          } else {
            // fallback po błędzie HTTP — pusty formularz jak poprzednio
            this.configRows.set([{ key: '', value: '', secret: false, showValue: true }]);
          }
          this.configDialogRef.nativeElement.showModal();
        });
    } else {
      this.configDialogTarget.set(installation);
      this.configRows.set([{ key: '', value: '', secret: false, showValue: true }]);
      this.configDialogRef.nativeElement.showModal();
    }
  }

  closeConfigDialog(): void {
    this.configDialogRef.nativeElement.close();
    this.configDialogTarget.set(null);
    this.configRows.set([]);
  }

  addConfigRow(): void {
    this.configRows.update((rows) => [
      ...rows,
      { key: '', value: '', secret: false, showValue: true },
    ]);
  }

  removeConfigRow(index: number): void {
    this.configRows.update((rows) => rows.filter((_, i) => i !== index));
  }

  private static readonly SECRET_KEY_PATTERNS = [
    'key',
    'token',
    'secret',
    'password',
    'apikey',
    'api_key',
  ];

  updateConfigRowKey(index: number, key: string): void {
    const lowerKey = key.toLowerCase();
    const isSecret = PluginsPageComponent.SECRET_KEY_PATTERNS.some((pattern) =>
      lowerKey.includes(pattern),
    );
    this.configRows.update((rows) =>
      rows.map((row, i) => {
        if (i !== index) return row;
        // Only auto-set secret to true — never auto-clear it (user may have toggled manually)
        return isSecret ? { ...row, key, secret: true, showValue: false } : { ...row, key };
      }),
    );
  }

  updateConfigRowValue(index: number, value: string): void {
    this.configRows.update((rows) => rows.map((row, i) => (i === index ? { ...row, value } : row)));
  }

  toggleConfigRowSecret(index: number): void {
    this.configRows.update((rows) =>
      rows.map((row, i) => {
        if (i !== index) return row;
        const newSecret = !row.secret;
        // jawne → widoczne domyślnie, secret → ukryte domyślnie
        return { ...row, secret: newSecret, showValue: !newSecret };
      }),
    );
  }

  toggleConfigRowShowValue(index: number): void {
    this.configRows.update((rows) =>
      rows.map((row, i) => (i === index ? { ...row, showValue: !row.showValue } : row)),
    );
  }

  confirmSaveConfig(): void {
    const installation = this.configDialogTarget();
    if (!installation || this.savingConfig() || !this.canSaveConfig()) return;

    const config: Record<string, string> = {};
    for (const row of this.configRows()) {
      const key = row.key.trim();
      if (key.length > 0) config[key] = row.value;
    }

    this.savingConfig.set(true);
    this.pluginAdminService
      .updateConfig(installation.id, config)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          this.savingConfig.set(false);
          // Odśwież configuredKeys w installations signal bez roundtrip do serwera
          const savedKeys = Object.keys(config).sort();
          this.installations.update((list) =>
            list.map((i) => (i.id === installation.id ? { ...i, configuredKeys: savedKeys } : i)),
          );
          this.notifications.success(
            this.transloco.translate('supervisor.settings.plugins.successConfig'),
          );
          this.closeConfigDialog();
        },
        error: () => {
          this.savingConfig.set(false);
          this.notifications.error(
            this.transloco.translate('supervisor.settings.plugins.errorConfig'),
          );
        },
      });
  }

  protected readonly trackByInstallationId = (_index: number, item: TenantPluginInstallationDto) =>
    item.id;
}
