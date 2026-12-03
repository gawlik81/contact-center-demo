import { beforeEach, describe, expect, it, vi } from 'vitest';
import { Provider, Type } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { FormGroup } from '@angular/forms';
import { TranslocoTestingModule } from '@jsverse/transloco';
import { of } from 'rxjs';
import de from '../../../../../../public/i18n/de.json';
import en from '../../../../../../public/i18n/en.json';
import pl from '../../../../../../public/i18n/pl.json';
import uk from '../../../../../../public/i18n/uk.json';
import { NotificationService } from '../../../../core/services/notification.service';
import { CallbackListItem } from '../../models/callback.model';
import { CallbackService } from '../../services/callback.service';

interface CallbackListPage {
  filterForm: FormGroup;
  onFilterChange(): void;
}

const item = (id: string, status: string): CallbackListItem => ({
  callbackId: id,
  phone: '+48123456789',
  scheduledAt: '2026-12-03T10:00:00Z',
  status,
});

const page = (content: CallbackListItem[]) => ({
  content,
  totalElements: content.length,
  totalPages: 1,
  page: 0,
  size: 20,
  first: true,
  last: true,
});

/** Shared FE-178 status behaviour spec for the agent and supervisor callback list pages. */
export function describeCallbackStatusPage<T extends CallbackListPage>(
  title: string,
  component: Type<T>,
  extraProviders: Provider[] = [],
): void {
  describe(`${title} callback statuses`, () => {
    let fixture: ComponentFixture<T>;
    const listCallbacks = vi.fn();

    const setup = (lang: 'pl' | 'en' | 'de' | 'uk' = 'pl') => {
      TestBed.configureTestingModule({
        imports: [
          TranslocoTestingModule.forRoot({
            langs: { pl, en, de, uk } as never,
            translocoConfig: { availableLangs: ['pl', 'en', 'de', 'uk'], defaultLang: lang },
          }),
        ],
        providers: [
          { provide: CallbackService, useValue: { listCallbacks } },
          { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn() } },
          ...extraProviders,
        ],
      });
      fixture = TestBed.createComponent(component);
      fixture.detectChanges();
    };

    const badges = () =>
      Array.from(fixture.nativeElement.querySelectorAll('.badge')) as HTMLElement[];
    const rows = () =>
      Array.from(fixture.nativeElement.querySelectorAll('tbody tr')) as HTMLElement[];

    beforeEach(() => {
      vi.clearAllMocks();
      listCallbacks.mockReturnValue(
        of(page([item('1', 'FAILED'), item('2', 'PENDING'), item('3', 'MYSTERY')])),
      );
    });

    it('renders FAILED with a text label and the danger badge', () => {
      setup('pl');
      expect(badges()[0].textContent?.trim()).toBe('Nieudane');
      expect(badges()[0].classList.contains('badge--red')).toBe(true);
    });

    it.each([
      ['en', 'Failed'],
      ['de', 'Fehlgeschlagen'],
      ['uk', 'Невдале'],
    ] as const)('translates FAILED for %s', (lang, label) => {
      setup(lang);
      expect(badges()[0].textContent?.trim()).toBe(label);
    });

    it('shows the raw value on a neutral badge for an unknown status', () => {
      setup();
      expect(badges()[2].textContent?.trim()).toBe('MYSTERY');
      expect(badges()[2].classList.contains('badge--grey')).toBe(true);
    });

    it('offers no edit or cancel actions for FAILED and unknown statuses', () => {
      setup();
      const disabledIn = (row: HTMLElement) =>
        Array.from(row.querySelectorAll('button')).map((b) => (b as HTMLButtonElement).disabled);
      expect(disabledIn(rows()[0])).toEqual([true, true]);
      expect(disabledIn(rows()[1])).toEqual([false, false]);
      expect(disabledIn(rows()[2])).toEqual([true, true]);
    });

    it('offers a FAILED filter option and sends it to the API', () => {
      setup();
      const select = fixture.nativeElement.querySelector('#filter-status') as HTMLSelectElement;
      const option = Array.from(select.options).find((o) => o.value.includes('FAILED'));
      expect(option?.textContent?.trim()).toBe('Nieudane');

      fixture.componentInstance.filterForm.controls['status'].setValue('FAILED');
      fixture.componentInstance.onFilterChange();

      expect(listCallbacks).toHaveBeenLastCalledWith(expect.objectContaining({ status: 'FAILED' }));
    });

    it('does not forward an unknown filter value to the API', () => {
      setup();
      fixture.componentInstance.filterForm.controls['status'].setValue('BOGUS');
      fixture.componentInstance.onFilterChange();

      expect(listCallbacks).toHaveBeenLastCalledWith(expect.objectContaining({ status: null }));
    });
  });
}
