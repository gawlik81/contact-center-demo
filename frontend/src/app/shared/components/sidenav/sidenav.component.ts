import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  HostListener,
  inject,
  Injector,
  input,
  OnInit,
  output,
  PLATFORM_ID,
  signal,
  viewChild,
} from '@angular/core';
import { isPlatformBrowser, NgTemplateOutlet } from '@angular/common';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterLinkActive } from '@angular/router';
import { filter, map } from 'rxjs';
import { TranslocoModule } from '@jsverse/transloco';
import { AuthService } from '../../../core/services/auth.service';
import { initialSidenavCollapsed, storeSidenavCollapsed } from '../../utils/sidenav-collapsed';
import { UserRole } from '../../../core/models/jwt-payload.model';
import { AdminMetricsService } from '../../../features/admin/services/admin-metrics.service';
import { RetentionService } from '../../../features/supervisor/services/retention.service';

export interface NavItem {
  label: string;
  route: string;
  svgPath: string;
  ariaLabel: string;
  children?: NavItem[];
  /** Restricts visibility to the listed roles. Omit to show to all roles the parent nav array is used for. */
  roles?: UserRole[];
}

/**
 * Filters a nav-item array (and each item's children) by role.
 * An item without a `roles` field is visible to every role that array is shared with.
 */
function filterNavItemsByRole(items: NavItem[], role: UserRole): NavItem[] {
  return items
    .filter((item) => !item.roles || item.roles.includes(role))
    .map((item) =>
      item.children ? { ...item, children: filterNavItemsByRole(item.children, role) } : item,
    );
}

const ADMIN_NAV: NavItem[] = [
  {
    label: 'nav.dashboard',
    route: '/admin/dashboard',
    ariaLabel: 'nav.dashboard',
    svgPath: 'M3 3h7v7H3V3zm0 11h7v7H3v-7zm11-11h7v7h-7V3zm0 11h7v7h-7v-7z',
  },
  {
    label: 'nav.tenants',
    route: '/admin/tenants',
    ariaLabel: 'nav.tenants',
    svgPath:
      'M3 21V7l9-4 9 4v14H3zm6-2h2v-4H9v4zm4 0h2v-4h-2v4zm4 0h2v-6h-2v6zm-8-6h2v-2H9v2zm4 0h2v-2h-2v2z',
  },
  {
    label: 'nav.users',
    route: '/admin/users',
    ariaLabel: 'nav.users',
    svgPath:
      'M16 11c1.66 0 2.99-1.34 2.99-3S17.66 5 16 5c-1.66 0-3 1.34-3 3s1.34 3 3 3zm-8 0c1.66 0 2.99-1.34 2.99-3S9.66 5 8 5C6.34 5 5 6.34 5 8s1.34 3 3 3zm0 2c-2.33 0-7 1.17-7 3.5V19h14v-2.5c0-2.33-4.67-3.5-7-3.5zm8 0c-.29 0-.62.02-.97.05 1.16.84 1.97 1.97 1.97 3.45V19h6v-2.5c0-2.33-4.67-3.5-7-3.5z',
  },
  {
    label: 'nav.metrics',
    route: '/admin/metrics',
    ariaLabel: 'nav.metrics',
    svgPath: 'M5 9.2h3V19H5V9.2zM10.6 5h2.8v14h-2.8V5zm5.6 8H19v6h-2.8v-6z',
  },
];

const SUPERVISOR_NAV: NavItem[] = [
  {
    label: 'nav.dashboard',
    route: '/supervisor/dashboard',
    ariaLabel: 'nav.dashboard',
    svgPath: 'M10 20v-6h4v6h5v-8h3L12 3 2 12h3v8z',
  },
  {
    label: 'nav.users',
    route: '/supervisor/agents',
    ariaLabel: 'nav.users',
    svgPath:
      'M16 11c1.66 0 2.99-1.34 2.99-3S17.66 5 16 5c-1.66 0-3 1.34-3 3s1.34 3 3 3zm-8 0c1.66 0 2.99-1.34 2.99-3S9.66 5 8 5C6.34 5 5 6.34 5 8s1.34 3 3 3zm0 2c-2.33 0-7 1.17-7 3.5V19h14v-2.5c0-2.33-4.67-3.5-7-3.5zm8 0c-.29 0-.62.02-.97.05 1.16.84 1.97 1.97 1.97 3.45V19h6v-2.5c0-2.33-4.67-3.5-7-3.5z',
  },
  {
    label: 'nav.agentGroups',
    route: '/supervisor/agent-groups',
    ariaLabel: 'nav.agentGroups',
    svgPath:
      'M12 12.75c1.63 0 3.07.39 4.24.9 1.08.48 1.76 1.56 1.76 2.73V18H6v-1.61c0-1.18.68-2.26 1.76-2.73 1.17-.52 2.61-.91 4.24-.91zM4 13c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm1.13 1.1c-.37-.06-.74-.1-1.13-.1-.99 0-1.93.21-2.78.58C.48 14.9 0 15.62 0 16.43V18h4.5v-1.61c0-.83.23-1.61.63-2.29zM20 13c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm4 3.43c0-.81-.48-1.53-1.22-1.85A6.95 6.95 0 0 0 20 14c-.39 0-.76.04-1.13.1.4.68.63 1.46.63 2.29V18H24v-1.57zM12 6c1.66 0 3 1.34 3 3s-1.34 3-3 3-3-1.34-3-3 1.34-3 3-3z',
  },
  {
    label: 'nav.queues',
    route: '/supervisor/queues',
    ariaLabel: 'nav.queues',
    svgPath:
      'M3 13h2v-2H3v2zm0 4h2v-2H3v2zm0-8h2V7H3v2zm4 4h14v-2H7v2zm0 4h14v-2H7v2zM7 7v2h14V7H7z',
  },
  {
    label: 'nav.campaigns',
    route: '/supervisor/campaigns',
    ariaLabel: 'nav.campaigns',
    svgPath:
      'M20.45 6.23l-1.41-1.42-1.42 1.42 1.42 1.41 1.41-1.41zM11 1v2h2V1h-2zm8 11h2v-2h-2v2zM4.17 5.64L2.76 7.05l1.41 1.42 1.42-1.42-1.42-1.41zM13 17.95V22h-2v-4.05A6.002 6.002 0 016 12c0-3.31 2.69-6 6-6s6 2.69 6 6a6.002 6.002 0 01-5 5.95zM1 12h2v2H1v-2zm3-6.5L2.5 7l1 1 1.5-1.5L4 4.5z',
  },
  {
    label: 'nav.customers',
    route: '/supervisor/customers',
    ariaLabel: 'nav.customers',
    svgPath:
      'M20 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm-8 2.75c1.24 0 2.25 1.01 2.25 2.25S13.24 11.25 12 11.25 9.75 10.24 9.75 9 10.76 6.75 12 6.75zm4.5 9.5h-9V15c0-1.5 3-2.25 4.5-2.25s4.5.75 4.5 2.25v1.25z',
  },
  {
    label: 'nav.callbacks',
    route: '/supervisor/callbacks',
    ariaLabel: 'nav.callbacks',
    svgPath:
      'M6.62 10.79c1.44 2.83 3.76 5.14 6.59 6.59l2.2-2.2c.27-.27.67-.36 1.02-.24 1.12.37 2.33.57 3.57.57.55 0 1 .45 1 1V20c0 .55-.45 1-1 1-9.39 0-17-7.61-17-17 0-.55.45-1 1-1h3.5c.55 0 1 .45 1 1 0 1.25.2 2.45.57 3.57.11.35.03.74-.25 1.02l-2.2 2.2z',
  },
  {
    label: 'nav.reports',
    route: '/supervisor/reports',
    ariaLabel: 'nav.reports',
    svgPath: 'M3.5 18.49l6-6.01 4 4L22 6.92l-1.41-1.41-7.09 7.97-4-4L2 16.99z',
    children: [
      {
        label: 'nav.reportsHistorical',
        route: '/supervisor/reports',
        ariaLabel: 'nav.reportsHistorical',
        svgPath:
          'M9 17H7v-7h2v7zm4 0h-2V7h2v10zm4 0h-2v-4h2v4zm2.5 2.1h-15V5h15v14.1zm0-16.1h-15c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h15c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2z',
      },
      {
        label: 'nav.reportsContacts',
        route: '/supervisor/reports/contacts',
        ariaLabel: 'nav.reportsContacts',
        svgPath:
          'M20 2H4c-1.1 0-2 .9-2 2v18l4-4h14c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zm-2 12H6v-2h12v2zm0-3H6V9h12v2zm0-3H6V6h12v2z',
      },
    ],
  },
  {
    label: 'nav.ivr',
    route: '/supervisor/ivr',
    ariaLabel: 'nav.ivr',
    svgPath: 'M22 11V3h-7v3H9V3H2v8h7V8h2v10h4v3h7v-8h-7v3h-2V8h2v3z',
  },
  {
    label: 'nav.configuration',
    route: '/supervisor/settings',
    ariaLabel: 'nav.configuration',
    svgPath:
      'M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58c.18-.14.23-.41.12-.61l-1.92-3.32c-.12-.22-.37-.29-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54c-.04-.24-.24-.41-.48-.41h-3.84c-.24 0-.43.17-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96c-.22-.08-.47 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58c-.18.14-.23.41-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 15.6c-1.98 0-3.6-1.62-3.6-3.6s1.62-3.6 3.6-3.6 3.6 1.62 3.6 3.6-1.62 3.6-3.6 3.6z',
    children: [
      {
        label: 'nav.settingsEmail',
        route: '/supervisor/settings/email',
        ariaLabel: 'nav.settingsEmail',
        svgPath:
          'M20 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm0 4l-8 5-8-5V6l8 5 8-5v2z',
        roles: ['ADMIN'],
      },
      {
        label: 'nav.settingsPhoneNumbers',
        route: '/supervisor/settings/phone-numbers',
        ariaLabel: 'nav.settingsPhoneNumbers',
        svgPath:
          'M6.62 10.79c1.44 2.83 3.76 5.14 6.59 6.59l2.2-2.2c.27-.27.67-.36 1.02-.24 1.12.37 2.33.57 3.57.57.55 0 1 .45 1 1V20c0 .55-.45 1-1 1-9.39 0-17-7.61-17-17 0-.55.45-1 1-1h3.5c.55 0 1 .45 1 1 0 1.25.2 2.45.57 3.57.11.35.03.74-.25 1.02l-2.2 2.2z',
      },
      {
        label: 'nav.settingsSocialMedia',
        route: '/supervisor/settings/integrations',
        ariaLabel: 'nav.settingsSocialMedia',
        svgPath:
          'M18 16.08c-.76 0-1.44.3-1.96.77L8.91 12.7c.05-.23.09-.46.09-.7s-.04-.47-.09-.7l7.05-4.11c.54.5 1.25.81 2.04.81 1.66 0 3-1.34 3-3s-1.34-3-3-3-3 1.34-3 3c0 .24.04.47.09.7L8.04 9.81C7.5 9.31 6.79 9 6 9c-1.66 0-3 1.34-3 3s1.34 3 3 3c.79 0 1.5-.31 2.04-.81l7.12 4.16c-.05.21-.08.43-.08.65 0 1.61 1.31 2.92 2.92 2.92s2.92-1.31 2.92-2.92-1.31-2.92-2.92-2.92z',
        roles: ['ADMIN'],
      },
      {
        label: 'nav.settingsEmailTemplates',
        route: '/supervisor/settings/email-templates',
        ariaLabel: 'nav.settingsEmailTemplates',
        svgPath:
          'M14 2H6c-1.1 0-1.99.9-1.99 2L4 20c0 1.1.89 2 1.99 2H18c1.1 0 2-.9 2-2V8l-6-6zm2 16H8v-2h8v2zm0-4H8v-2h8v2zm-3-5V3.5L18.5 9H13z',
      },
      {
        label: 'nav.settingsTwilioConfig',
        route: '/supervisor/settings/twilio',
        ariaLabel: 'nav.settingsTwilioConfig',
        svgPath:
          'M6.62 10.79c1.44 2.83 3.76 5.14 6.59 6.59l2.2-2.2c.27-.27.67-.36 1.02-.24 1.12.37 2.33.57 3.57.57.55 0 1 .45 1 1V20c0 .55-.45 1-1 1-9.39 0-17-7.61-17-17 0-.55.45-1 1-1h3.5c.55 0 1 .45 1 1 0 1.25.2 2.45.57 3.57.11.35.03.74-.25 1.02l-2.2 2.2z',
        roles: ['ADMIN'],
      },
      {
        label: 'nav.settingsAiConfig',
        route: '/supervisor/settings/ai-config',
        ariaLabel: 'nav.settingsAiConfig',
        svgPath:
          'M19 9l1.25-2.75L23 5l-2.75-1.25L19 1l-1.25 2.75L15 5l2.75 1.25L19 9zm-7.5.5L9 4 6.5 9.5 1 12l5.5 2.5L9 20l2.5-5.5L17 12l-5.5-2.5zM19 15l-1.25 2.75L15 19l2.75 1.25L19 23l1.25-2.75L23 19l-2.75-1.25L19 15z',
        roles: ['ADMIN'],
        // FE-192 (OD-13): third nav level. The first child keeps the legacy address.
        children: [
          {
            label: 'nav.settingsAiSummaries',
            route: '/supervisor/settings/ai-config',
            ariaLabel: 'nav.settingsAiSummaries',
            svgPath:
              'M14 2H6c-1.1 0-1.99.9-1.99 2L4 20c0 1.1.89 2 1.99 2H18c1.1 0 2-.9 2-2V8l-6-6zm2 16H8v-2h8v2zm0-4H8v-2h8v2zm-3-5V3.5L18.5 9H13z',
            roles: ['ADMIN'],
          },
          {
            label: 'nav.settingsAiVoicebot',
            route: '/supervisor/settings/ai-config/voicebot',
            ariaLabel: 'nav.settingsAiVoicebot',
            svgPath:
              'M12 14c1.66 0 2.99-1.34 2.99-3L15 5c0-1.66-1.34-3-3-3S9 3.34 9 5v6c0 1.66 1.34 3 3 3zm5.3-3c0 3-2.54 5.1-5.3 5.1S6.7 14 6.7 11H5c0 3.41 2.72 6.23 6 6.72V21h2v-3.28c3.28-.48 6-3.3 6-6.72h-1.7z',
            roles: ['ADMIN'],
          },
        ],
      },
      {
        label: 'nav.settingsDispositionSets',
        route: '/supervisor/settings/disposition-sets',
        ariaLabel: 'nav.settingsDispositionSets',
        svgPath:
          'M4 6H2v14c0 1.1.9 2 2 2h14v-2H4V6zm16-4H8c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zm-1 9H9V9h10v2zm-4 4H9v-2h6v2zm4-8H9V5h10v2z',
      },
      {
        label: 'nav.settingsPlugins',
        route: '/supervisor/settings/plugins',
        ariaLabel: 'nav.settingsPlugins',
        svgPath:
          'M20.5 11H19V7c0-1.1-.9-2-2-2h-4V3.5C13 2.12 11.88 1 10.5 1S8 2.12 8 3.5V5H4c-1.1 0-1.99.9-1.99 2v3.8H3.5c1.49 0 2.7 1.21 2.7 2.7s-1.21 2.7-2.7 2.7H2V20c0 1.1.9 2 2 2h3.8v-1.5c0-1.49 1.21-2.7 2.7-2.7s2.7 1.21 2.7 2.7V22H17c1.1 0 2-.9 2-2v-4h1.5c1.38 0 2.5-1.12 2.5-2.5S21.88 11 20.5 11z',
        roles: ['ADMIN'],
      },
      {
        label: 'nav.settingsMobileApp',
        route: '/supervisor/settings/mobile-app',
        ariaLabel: 'nav.settingsMobileApp',
        svgPath:
          'M17 1.01 7 1c-1.1 0-2 .9-2 2v18c0 1.1.9 2 2 2h10c1.1 0 2-.9 2-2V3c0-1.1-.9-1.99-2-1.99zM17 19H7V5h10v14z',
        roles: ['ADMIN'],
      },
      {
        label: 'nav.settingsDataRetention',
        route: '/supervisor/settings/data-retention',
        ariaLabel: 'nav.settingsDataRetention',
        svgPath:
          'M6 7h12v12c0 1.1-.9 2-2 2H8c-1.1 0-2-.9-2-2V7zm10-3V3c0-.55-.45-1-1-1H9c-.55 0-1 .45-1 1v1H4v2h16V4h-4zM9 4h6v1H9V4zm-.5 6H10v7H8.5v-7zm3.75 0h1.5v7h-1.5v-7zm3.75 0h1.5v7H16v-7z',
        roles: ['ADMIN'],
      },
    ],
  },
];

const AGENT_NAV: NavItem[] = [
  {
    label: 'nav.desktop',
    route: '/agent/desktop',
    ariaLabel: 'nav.desktop',
    svgPath:
      'M12 3C6.48 3 2 7.48 2 13v1h2v-1c0-4.41 3.59-8 8-8s8 3.59 8 8v1h2v-1c0-5.52-4.48-10-10-10zm0 4c-3.31 0-6 2.69-6 6v1h2v-1c0-2.21 1.79-4 4-4s4 1.79 4 4v1h2v-1c0-3.31-2.69-6-6-6zm0 4c-1.1 0-2 .9-2 2v4h4v-4c0-1.1-.9-2-2-2z',
  },
  {
    label: 'nav.customers',
    route: '/agent/customers',
    ariaLabel: 'nav.customers',
    svgPath:
      'M20 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm-8 2.75c1.24 0 2.25 1.01 2.25 2.25S13.24 11.25 12 11.25 9.75 10.24 9.75 9 10.76 6.75 12 6.75zm4.5 9.5h-9V15c0-1.5 3-2.25 4.5-2.25s4.5.75 4.5 2.25v1.25z',
  },
  {
    label: 'nav.callbacks',
    route: '/agent/callbacks',
    ariaLabel: 'nav.callbacks',
    svgPath:
      'M6.62 10.79c1.44 2.83 3.76 5.14 6.59 6.59l2.2-2.2c.27-.27.67-.36 1.02-.24 1.12.37 2.33.57 3.57.57.55 0 1 .45 1 1V20c0 .55-.45 1-1 1-9.39 0-17-7.61-17-17 0-.55.45-1 1-1h3.5c.55 0 1 .45 1 1 0 1.25.2 2.45.57 3.57.11.35.03.74-.25 1.02l-2.2 2.2z',
  },
];

/** Route that owns the alert badge – must be an exact string match against router.url */
const ALERT_BADGE_ROUTE = '/admin/dashboard';

/**
 * Nav item that owns the "data pending deletion" badge (FE-108). This is the actual
 * "Konfiguracja" (`nav.configuration`) section route – the ticket's "pozycja Ustawienia" does
 * not exist as a distinct nav item (see `nav.settings` in i18n, an unused/orphaned key). The
 * retention sub-page (`/supervisor/settings/data-retention`, FE-104) lives inside this section,
 * so this is the item the admin actually needs to notice.
 */
const RETENTION_BADGE_ROUTE = '/supervisor/settings';

/** Viewport width from which the sidenav is a static column (icon rail possible). Mirrors bp xl. */
const DESKTOP_QUERY = '(min-width: 1280px)';

/** Hover intent before a flyout opens, and grace period so the pointer can cross the gap. */
const FLYOUT_OPEN_DELAY_MS = 120;
const FLYOUT_CLOSE_DELAY_MS = 250;

/** DOM id of the collapsed-rail flyout – referenced by the trigger's aria-controls. */
const FLYOUT_ID = 'sidenav-flyout';

interface FlyoutPosition {
  top: number;
  left: number;
  maxHeight: number;
}

@Component({
  selector: 'cc-sidenav',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, RouterLinkActive, TranslocoModule, NgTemplateOutlet],
  templateUrl: './sidenav.component.html',
  styleUrl: './sidenav.component.scss',
})
export class SidenavComponent implements OnInit {
  protected readonly auth = inject(AuthService);
  private readonly metricsService = inject(AdminMetricsService);
  private readonly retentionService = inject(RetentionService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly router = inject(Router);
  private readonly platformId = inject(PLATFORM_ID);
  private readonly injector = inject(Injector);

  /** Exposed for the template – avoids duplicating the route string in the `@if` guard */
  protected readonly retentionBadgeRoute = RETENTION_BADGE_ROUTE;

  /** Controls visibility on mobile/tablet */
  readonly isOpen = input<boolean>(false);

  /** Emits when an overlay click should close the nav */
  readonly closeRequest = output<void>();

  /** Emits the current collapsed state so AppShell can adjust layout */
  readonly collapsedChange = output<boolean>();

  /** Whether the sidenav is in icon-only collapsed mode (desktop only) */
  readonly isCollapsed = signal<boolean>(this._loadCollapsedState());

  /**
   * True while the viewport is wide enough for the static sidenav column. In the tablet/mobile
   * drawer the stored collapsed preference is ignored: the drawer always shows labels.
   * Without matchMedia (SSR, jsdom) we assume desktop.
   */
  private readonly isDesktop = signal<boolean>(this._initialDesktop());

  /** Icon-only rail actually in effect: collapsed preference AND desktop layout. */
  readonly isRail = computed(() => this.isCollapsed() && this.isDesktop());

  readonly navItems = computed<NavItem[]>(() => {
    const role: UserRole | null = this.auth.currentRole();
    switch (role) {
      case 'SUPER_ADMIN':
        return ADMIN_NAV;
      case 'ADMIN':
      case 'SUPERVISOR':
        return filterNavItemsByRole(SUPERVISOR_NAV, role);
      case 'AGENT':
        return AGENT_NAV;
      default:
        return [];
    }
  });

  /** Number of active system alerts – displayed as badge on the Dashboard nav item */
  readonly alertCount = signal(0);

  /** True when the current user is the global Super Admin (only then do we show the platform alert badge) */
  readonly isSuperAdmin = computed(() => this.auth.currentRole() === 'SUPER_ADMIN');

  /**
   * Reactive signal tracking the current URL after every completed navigation.
   */
  private readonly currentUrl = toSignal(
    this.router.events.pipe(
      filter((e): e is NavigationEnd => e instanceof NavigationEnd),
      map((e) => e.urlAfterRedirects),
    ),
    { initialValue: this.router.url },
  );

  /**
   * Computed signal: true only when ALL conditions hold simultaneously:
   *  1. Current user is ADMIN
   *  2. There is at least one active system alert
   *  3. The active URL is exactly '/admin/dashboard'
   */
  readonly showAlertBadge = computed(
    () => this.isSuperAdmin() && this.alertCount() > 0 && this.currentUrl() === ALERT_BADGE_ROUTE,
  );

  /** Number of retention categories (0-4) with data eligible for deletion – badge on "Konfiguracja" (FE-108) */
  readonly pendingDeletionCount = signal(0);

  /** True when the current user is a tenant ADMIN (retention is an ADMIN-only feature, not SUPER_ADMIN) */
  readonly isAdmin = computed(() => this.auth.currentRole() === 'ADMIN');

  /**
   * Computed signal: true when the ADMIN has at least one retention category with data
   * eligible for deletion. Deliberately NOT gated by current URL (unlike {@link showAlertBadge})
   * — this badge is GLOBAL by design (ticket name: "Globalny badge"), the admin must notice it
   * regardless of which page they're currently on, not only when already viewing the retention
   * settings page.
   */
  readonly showRetentionBadge = computed(() => this.isAdmin() && this.pendingDeletionCount() > 0);

  /**
   * Auto-expands any nav section whose child route matches the current URL.
   */
  private readonly _autoExpandEffect = effect(() => {
    void this.currentUrl(); // track signal dependency for auto-expand
    const items = this.navItems();
    items.forEach((item) => {
      this.expandActiveBranch(item);
    });
  });

  /** Persist collapsed state and notify parent whenever it changes */
  private readonly _persistCollapsedEffect = effect(() => {
    // Only emits: the preference is stored by toggleCollapsed(), so a default that was merely
    // derived from the window (see _loadCollapsedState) is never frozen as the user's choice.
    this.collapsedChange.emit(this.isCollapsed());
  });

  ngOnInit(): void {
    if (this.auth.currentRole() === 'SUPER_ADMIN') {
      this.metricsService.alertCount$
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe((count) => this.alertCount.set(count));
    }

    if (this.auth.currentRole() === 'ADMIN') {
      this.retentionService.pendingDeletionCategoryCount$
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe((count) => this.pendingDeletionCount.set(count));
    }
  }

  /** Toggle between expanded and collapsed (icon-only) modes */
  toggleCollapsed(): void {
    this.isCollapsed.update((v) => !v);
    this._saveCollapsedState(this.isCollapsed());
  }

  /** Badge label capped at 99+ for display */
  alertBadgeLabel(): string {
    const count = this.alertCount();
    return count > 99 ? '99+' : String(count);
  }

  /**
   * Retention badge label – count of categories with data pending deletion (max 4, no 99+ cap
   * needed unlike {@link alertBadgeLabel} since `RetentionDataCategory` only has 4 members).
   */
  retentionBadgeLabel(): string {
    return String(this.pendingDeletionCount());
  }

  onOverlayClick(): void {
    this.closeRequest.emit();
  }

  onLinkClick(): void {
    this.closeFlyout();
    // On mobile/tablet close after navigation
    this.closeRequest.emit();
  }

  protected readonly trackByRoute = (_index: number, item: NavItem) => item.route;

  // ---- Expandable sections (nav items with children) ----

  protected readonly expandedSections = signal<Set<string>>(new Set());

  /**
   * Groups the user collapsed by hand while they contain the active route. Without this the
   * "active branch is always open" rule would make aria-expanded lie (F4). Cleared on navigation.
   */
  private readonly manuallyCollapsed = signal<Set<string>>(new Set());

  // ---- Collapsed-rail flyout ----

  protected readonly flyoutId = FLYOUT_ID;

  /** Group whose flyout is currently open (icon-only rail only). */
  protected readonly flyoutItem = signal<NavItem | null>(null);
  protected readonly flyoutPos = signal<FlyoutPosition>({ top: 0, left: 0, maxHeight: 0 });
  private readonly flyoutEl = viewChild<ElementRef<HTMLElement>>('flyoutEl');
  private flyoutTrigger: HTMLElement | null = null;
  /** Opened by click/keyboard: a repeated click on the trigger closes it. Hover-opened ones stay. */
  private flyoutPinned = false;
  private openTimer: ReturnType<typeof setTimeout> | null = null;
  private closeTimer: ReturnType<typeof setTimeout> | null = null;

  private readonly _timersCleanup = this.destroyRef.onDestroy(() => this.clearTimers());

  private readonly _flyoutGuardEffect = effect(() => {
    // Leaving the rail (expand / drawer layout) must never leave an orphaned flyout behind.
    if (!this.isRail() && this.flyoutItem()) this.closeFlyout();
  });

  /**
   * Click/keyboard activation of a top-level group button. In the icon rail it opens (or closes)
   * the flyout and never changes the collapsed state; otherwise it toggles the inline submenu.
   * `event.detail === 0` means keyboard (or programmatic) activation: focus moves into the flyout.
   */
  protected onSectionActivate(item: NavItem, event: Event): void {
    if (!this.isRail()) {
      this.toggleSection(item);
      return;
    }
    const trigger = event.currentTarget as HTMLElement;
    if (this.flyoutItem()?.route === item.route && this.flyoutPinned) {
      this.closeFlyout();
      return;
    }
    const byKeyboard = (event as MouseEvent).detail === 0;
    this.openFlyout(item, trigger, { pin: true, focusFirst: byKeyboard });
  }

  protected onGroupPointerEnter(item: NavItem, event: Event): void {
    if (!this.isRail()) return;
    this.clearTimers();
    if (this.flyoutItem()?.route === item.route) return;
    const trigger = event.currentTarget as HTMLElement;
    // Already browsing flyouts: switch at once instead of making the user wait again.
    const delay = this.flyoutItem() ? 0 : FLYOUT_OPEN_DELAY_MS;
    this.openTimer = setTimeout(() => {
      this.openTimer = null;
      this.openFlyout(item, trigger, { pin: false, focusFirst: false });
    }, delay);
  }

  protected onFlyoutPointerEnter(): void {
    this.clearTimers();
  }

  /** Mouse left the group icon or the flyout: close after a grace period (diagonal travel). */
  protected scheduleFlyoutClose(): void {
    if (this.openTimer) {
      clearTimeout(this.openTimer);
      this.openTimer = null;
    }
    if (!this.flyoutItem() || this.closeTimer) return;
    this.closeTimer = setTimeout(() => {
      this.closeTimer = null;
      this.closeFlyout();
    }, FLYOUT_CLOSE_DELAY_MS);
  }

  /** Group trigger keys specific to the rail; everything else bubbles to {@link onNavKeydown}. */
  protected onGroupKeydown(item: NavItem, event: KeyboardEvent): void {
    if (!this.isRail()) return;
    const trigger = event.currentTarget as HTMLElement;
    if (event.key === 'ArrowRight') {
      event.preventDefault();
      event.stopPropagation();
      this.openFlyout(item, trigger, { pin: true, focusFirst: true });
    } else if (event.key === 'ArrowLeft') {
      event.preventDefault();
      event.stopPropagation();
      this.closeFlyout();
    }
  }

  private openFlyout(
    item: NavItem,
    trigger: HTMLElement,
    opts: { pin: boolean; focusFirst: boolean },
  ): void {
    this.clearTimers();
    this.flyoutTrigger = trigger;
    this.flyoutPinned = opts.pin || (this.flyoutItem()?.route === item.route && this.flyoutPinned);
    this.flyoutItem.set(item);
    this.positionFlyout();
    if (opts.focusFirst) {
      afterNextRender(
        () => this.flyoutEl()?.nativeElement.querySelector<HTMLElement>('a, button')?.focus(),
        { injector: this.injector },
      );
    }
  }

  private closeFlyout(returnFocus = false): void {
    this.clearTimers();
    const trigger = this.flyoutTrigger;
    this.flyoutItem.set(null);
    this.flyoutTrigger = null;
    this.flyoutPinned = false;
    if (returnFocus) trigger?.focus();
  }

  private clearTimers(): void {
    if (this.openTimer) clearTimeout(this.openTimer);
    if (this.closeTimer) clearTimeout(this.closeTimer);
    this.openTimer = this.closeTimer = null;
  }

  /** Fixed placement right of the rail, aligned with the trigger, clamped into the viewport. */
  private positionFlyout(): void {
    const trigger = this.flyoutTrigger;
    if (!trigger || !isPlatformBrowser(this.platformId)) return;
    const rect = trigger.getBoundingClientRect();
    const rail = trigger.closest('.sidenav')?.getBoundingClientRect();
    const margin = 8;
    this.flyoutPos.set({
      top: Math.max(margin, rect.top),
      left: (rail?.right ?? rect.right) + 4,
      maxHeight: window.innerHeight - margin * 2,
    });
    afterNextRender(
      () => {
        const el = this.flyoutEl()?.nativeElement;
        if (!el) return;
        const h = el.getBoundingClientRect().height;
        const top = Math.max(margin, Math.min(rect.top, window.innerHeight - margin - h));
        if (top !== this.flyoutPos().top) this.flyoutPos.update((p) => ({ ...p, top }));
      },
      { injector: this.injector },
    );
  }

  @HostListener('window:resize')
  @HostListener('window:scroll')
  protected onViewportChange(): void {
    if (this.isPlatformBrowserReady()) this.isDesktop.set(this._initialDesktop());
    if (this.flyoutItem()) this.positionFlyout();
  }

  /** Nav list scrolled (many items on a short screen): keep the flyout glued to its trigger. */
  protected onNavScroll(): void {
    if (this.flyoutItem()) this.positionFlyout();
  }

  @HostListener('document:pointerdown', ['$event'])
  protected onDocumentPointerDown(event: Event): void {
    if (!this.flyoutItem()) return;
    const target = event.target as Node | null;
    if (
      target &&
      (this.flyoutEl()?.nativeElement.contains(target) || this.flyoutTrigger?.contains(target))
    ) {
      return;
    }
    this.closeFlyout();
  }

  protected onFlyoutFocusOut(event: FocusEvent): void {
    const next = event.relatedTarget as Node | null;
    if (!next) return;
    if (this.flyoutEl()?.nativeElement.contains(next) || this.flyoutTrigger?.contains(next)) return;
    this.closeFlyout();
  }

  /** Keyboard inside the flyout: arrows move, ArrowLeft/Escape close (or step out of a nested group). */
  protected onFlyoutKeydown(event: KeyboardEvent): void {
    const target = event.target as HTMLElement | null;
    const root = this.flyoutEl()?.nativeElement;
    if (!target || !root) return;
    const focusables = Array.from(root.querySelectorAll<HTMLElement>('a, button'));
    const idx = focusables.indexOf(target);
    if (idx < 0) return;
    const isGroup = target.hasAttribute('aria-expanded');
    const expanded = target.getAttribute('aria-expanded') === 'true';
    switch (event.key) {
      case 'ArrowDown':
        event.preventDefault();
        focusables[Math.min(idx + 1, focusables.length - 1)].focus();
        break;
      case 'ArrowUp':
        event.preventDefault();
        focusables[Math.max(idx - 1, 0)].focus();
        break;
      case 'Home':
        event.preventDefault();
        focusables[0].focus();
        break;
      case 'End':
        event.preventDefault();
        focusables[focusables.length - 1].focus();
        break;
      case 'ArrowRight':
        if (isGroup && !expanded) {
          event.preventDefault();
          target.click();
        }
        break;
      case 'ArrowLeft': {
        event.preventDefault();
        if (isGroup && expanded) {
          target.click();
          break;
        }
        const parent = this.parentGroupButton(target);
        if (parent) parent.focus();
        else this.closeFlyout(true);
        break;
      }
      case 'Escape':
        event.preventDefault();
        event.stopPropagation();
        this.closeFlyout(true);
        break;
    }
  }

  protected toggleSection(item: NavItem): void {
    const open = this.isGroupOpen(item);
    this.expandedSections.update((set) => {
      const next = new Set(set);
      if (open) next.delete(item.route);
      else next.add(item.route);
      return next;
    });
    this.manuallyCollapsed.update((set) => {
      const next = new Set(set);
      if (open) next.add(item.route);
      else next.delete(item.route);
      return next;
    });
  }

  /** Real open state of a group: explicitly expanded, or holding the active route unless collapsed by hand. */
  protected isGroupOpen(item: NavItem): boolean {
    return (
      this.isSectionExpanded(item.route) ||
      (this.isChildActive(item) && !this.manuallyCollapsed().has(item.route))
    );
  }

  protected submenuId(route: string): string {
    return 'sidenav-sub-' + route.replace(/[^a-zA-Z0-9]+/g, '-').replace(/^-|-$/g, '');
  }

  protected isSectionExpanded(route: string): boolean {
    return this.expandedSections().has(route);
  }

  /** True when any descendant (at any depth) of the item is the active route. */
  protected isChildActive(item: NavItem): boolean {
    return (
      item.children?.some(
        (c) =>
          (!c.children?.length && this.isRouteActive(c.route)) ||
          (c.children?.length ? this.isChildActive(c) : false),
      ) ?? false
    );
  }

  /**
   * Active state of a submenu link. Reads `currentUrl` so OnPush re-evaluates after every
   * navigation (RouterLinkActive.isActive is unreliable as a template binding under OnPush).
   */
  protected isLinkActive(route: string): boolean {
    void this.currentUrl();
    return this.isRouteActive(route);
  }

  private parentGroupButton(el: HTMLElement): HTMLElement | null | undefined {
    return el
      .closest('.sidenav__submenu')
      ?.parentElement?.querySelector<HTMLElement>(':scope > button[aria-expanded]');
  }

  private isRouteActive(route: string): boolean {
    return this.router.isActive(route, {
      paths: 'exact',
      queryParams: 'ignored',
      fragment: 'ignored',
      matrixParams: 'ignored',
    });
  }

  /** Expands the item and every nested group on the path to the active route. */
  private expandActiveBranch(item: NavItem): void {
    if (!item.children?.length || !this.isChildActive(item)) return;
    // A fresh navigation re-opens the branch that holds the new active route.
    this.manuallyCollapsed.update((set) => {
      if (!set.has(item.route)) return set;
      const next = new Set(set);
      next.delete(item.route);
      return next;
    });
    this.expandedSections.update((set) => {
      if (set.has(item.route)) return set;
      const next = new Set(set);
      next.add(item.route);
      return next;
    });
    item.children.forEach((c) => this.expandActiveBranch(c));
  }

  /**
   * Roving keyboard support inside the nav list: ArrowUp/Down move between visible
   * links and group buttons, ArrowRight expands / ArrowLeft collapses a focused group,
   * Escape inside a submenu collapses its group and returns focus to the group button.
   * Tab/Enter/Space keep their native behaviour.
   */
  protected onNavKeydown(event: KeyboardEvent): void {
    const target = event.target as HTMLElement | null;
    const nav = event.currentTarget as HTMLElement | null;
    if (!target || !nav) return;
    const focusables = Array.from(
      nav.querySelectorAll<HTMLElement>(
        '.sidenav__list a.sidenav__link, .sidenav__list a.sidenav__sublink, .sidenav__list button',
      ),
    );
    const idx = focusables.indexOf(target);
    if (idx < 0) return;
    const isGroup = target.hasAttribute('aria-expanded');
    const expanded = target.getAttribute('aria-expanded') === 'true';
    switch (event.key) {
      case 'ArrowDown':
        event.preventDefault();
        focusables[Math.min(idx + 1, focusables.length - 1)].focus();
        break;
      case 'ArrowUp':
        event.preventDefault();
        focusables[Math.max(idx - 1, 0)].focus();
        break;
      case 'ArrowRight':
        if (isGroup && !expanded) {
          event.preventDefault();
          target.click();
        }
        break;
      case 'Home':
        event.preventDefault();
        focusables[0].focus();
        break;
      case 'End':
        event.preventDefault();
        focusables[focusables.length - 1].focus();
        break;
      case 'ArrowLeft': {
        if (isGroup && expanded) {
          event.preventDefault();
          target.click();
        } else if (!isGroup) {
          const parent = this.parentGroupButton(target);
          if (parent) {
            event.preventDefault();
            parent.focus();
          }
        }
        break;
      }
      case 'Escape': {
        if (this.flyoutItem()) {
          event.preventDefault();
          this.closeFlyout(true);
          break;
        }
        const group = this.parentGroupButton(target);
        if (group) {
          event.preventDefault();
          if (group.getAttribute('aria-expanded') === 'true') group.click();
          group.focus();
        }
        break;
      }
    }
  }

  private isPlatformBrowserReady(): boolean {
    return isPlatformBrowser(this.platformId);
  }

  private _initialDesktop(): boolean {
    if (!isPlatformBrowser(this.platformId) || typeof window.matchMedia !== 'function') {
      return true;
    }
    return window.matchMedia(DESKTOP_QUERY).matches;
  }

  private _loadCollapsedState(): boolean {
    if (!isPlatformBrowser(this.platformId)) {
      return false;
    }
    return initialSidenavCollapsed(this.auth.currentRole(), window);
  }

  private _saveCollapsedState(collapsed: boolean): void {
    if (!isPlatformBrowser(this.platformId)) {
      return;
    }
    storeSidenavCollapsed(window, collapsed);
  }
}
