import { ComponentFixture, TestBed } from '@angular/core/testing';
import { LogoComponent } from './logo.component';
import { BRAND } from '../../../core/brand';
import {
  LOGO_TEXT_PATH,
  LOGO_TILE_MARK_SCALE,
  LOGO_TILE_MARK_X,
  LOGO_TILE_MARK_Y,
  LOGO_TILE_RADIUS,
  LOGO_TILE_SIZE,
} from './logo-geometry';

describe('LogoComponent', () => {
  let fixture: ComponentFixture<LogoComponent>;

  function render(inputs: Record<string, unknown> = {}): HTMLElement {
    fixture = TestBed.createComponent(LogoComponent);
    for (const [key, value] of Object.entries(inputs)) {
      fixture.componentRef.setInput(key, value);
    }
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  beforeEach(() => TestBed.configureTestingModule({ imports: [LogoComponent] }));

  it('exposes the product name as an accessible image by default', () => {
    const svg = render().querySelector('svg')!;
    expect(svg.getAttribute('role')).toBe('img');
    expect(svg.getAttribute('aria-label')).toBe(BRAND.fullName);
    expect(BRAND.fullName).toBe('KMNContactCenter');
  });

  it('allows overriding the accessible name', () => {
    const svg = render({ label: 'Logo' }).querySelector('svg')!;
    expect(svg.getAttribute('aria-label')).toBe('Logo');
  });

  it('renders the mark (stem and chevron) at the 90.6 x 80 geometry', () => {
    const root = render({ variant: 'mark', size: 40 });
    const svg = root.querySelector('svg')!;
    expect(svg.getAttribute('viewBox')).toBe('0 0 90.6 80');
    expect(svg.getAttribute('height')).toBe('40');
    expect(Number(svg.getAttribute('width'))).toBeCloseTo(45.3, 5);
    expect(root.querySelectorAll('path').length).toBe(2);
    expect(root.querySelector('rect')).toBeNull();
  });

  it('renders the 32px tile with a radius-sm background and a scaled mark', () => {
    const root = render({ variant: 'tile' });
    const svg = root.querySelector('svg')!;
    expect(svg.getAttribute('viewBox')).toBe(`0 0 ${LOGO_TILE_SIZE} ${LOGO_TILE_SIZE}`);
    expect(svg.getAttribute('width')).toBe(String(LOGO_TILE_SIZE));
    const rect = root.querySelector('rect')!;
    expect(rect.getAttribute('width')).toBe(String(LOGO_TILE_SIZE));
    expect(rect.getAttribute('height')).toBe(String(LOGO_TILE_SIZE));
    expect(rect.getAttribute('rx')).toBe(String(LOGO_TILE_RADIUS));
    const transform = root.querySelector('g')!.getAttribute('transform')!;
    expect(transform).toContain(`translate(${LOGO_TILE_MARK_X} ${LOGO_TILE_MARK_Y})`);
    expect(transform).toContain(`scale(${LOGO_TILE_MARK_SCALE})`);
    expect(root.classList.contains('cc-logo--tile')).toBe(true);
  });

  it('renders the horizontal logotype with the outlined text', () => {
    const root = render({ variant: 'horizontal', size: 28 });
    const svg = root.querySelector('svg')!;
    expect(svg.getAttribute('viewBox')).toBe('0 0 772.1 80');
    expect(svg.getAttribute('height')).toBe('28');
    const paths = Array.from(root.querySelectorAll('path'));
    expect(paths.length).toBe(3);
    expect(paths[2].getAttribute('d')).toBe(LOGO_TEXT_PATH);
  });

  it('hides a decorative logo from assistive tech (no role, no label)', () => {
    const svg = render({ decorative: true }).querySelector('svg')!;
    expect(svg.getAttribute('aria-hidden')).toBe('true');
    expect(svg.hasAttribute('role')).toBe(false);
    expect(svg.hasAttribute('aria-label')).toBe(false);
  });

  it('is not hidden by default', () => {
    expect(render().querySelector('svg')!.hasAttribute('aria-hidden')).toBe(false);
  });

  it('marks the host with the brand palette class only for palette="brand"', () => {
    expect(render({ palette: 'app' }).classList.contains('cc-logo--brand')).toBe(false);
    expect(render({ palette: 'brand' }).classList.contains('cc-logo--brand')).toBe(true);
  });
});
