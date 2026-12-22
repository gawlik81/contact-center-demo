import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslocoService, TranslocoTestingModule } from '@jsverse/transloco';
import { App } from './app';

describe('App', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [
        App,
        TranslocoTestingModule.forRoot({
          langs: { pl: {}, en: {} },
          translocoConfig: { availableLangs: ['pl', 'en'], defaultLang: 'pl' },
        }),
      ],
      providers: [provideRouter([])],
    }).compileComponents();
  });

  it('should create the app', () => {
    const fixture = TestBed.createComponent(App);
    const app = fixture.componentInstance;
    expect(app).toBeTruthy();
  });

  it('keeps <html lang> in sync with the active Transloco language', () => {
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();
    expect(document.documentElement.lang).toBe('pl');
    const transloco = TestBed.inject(TranslocoService);
    transloco.setActiveLang('en');
    expect(document.documentElement.lang).toBe('en');
    transloco.setActiveLang('pl');
    expect(document.documentElement.lang).toBe('pl');
  });

  it('should contain router-outlet', async () => {
    const fixture = TestBed.createComponent(App);
    await fixture.whenStable();
    const compiled = fixture.nativeElement as HTMLElement;
    // App shell renders router-outlet and toast container — no static h1
    expect(compiled.querySelector('router-outlet')).not.toBeNull();
  });
});
