import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { BRAND } from '../../../core/brand';
import {
  LOGO_CHEVRON_PATH,
  LOGO_HORIZONTAL_WIDTH,
  LOGO_MARK_HEIGHT,
  LOGO_MARK_WIDTH,
  LOGO_STEM_PATH,
  LOGO_TEXT_PATH,
  LOGO_TILE_RADIUS,
  LOGO_TILE_MARK_SCALE,
  LOGO_TILE_MARK_X,
  LOGO_TILE_MARK_Y,
  LOGO_TILE_SIZE,
} from './logo-geometry';

export type LogoVariant = 'mark' | 'tile' | 'horizontal';
export type LogoPalette = 'app' | 'brand';

/**
 * KMNContactCenter logo (design system: Logo).
 *
 * - `palette="app"` (default) is for the inside of the application: `--logo-stem` and
 *   `--logo-chevron` (accent).
 * - `palette="brand"` is for the login screen and documents: `--logo-brand-stem` and
 *   `--brand-orange`. Never mix both palettes in one view.
 * - `variant="tile"` is the 32px header tile; `mark` is the bare mark; `horizontal` is the
 *   full logotype. Smallest mark 16px, smallest logotype height 24px.
 *
 * Colours come from CSS variables, so the logo follows `[data-theme]` without any code.
 */
@Component({
  selector: 'cc-logo',
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './logo.component.html',
  styleUrl: './logo.component.scss',
  host: {
    '[class.cc-logo--tile]': "variant() === 'tile'",
    '[class.cc-logo--brand]': "palette() === 'brand'",
  },
})
export class LogoComponent {
  readonly variant = input<LogoVariant>('mark');
  readonly palette = input<LogoPalette>('app');
  /**
   * Rendered size in px: the side of the tile, otherwise the height of the mark or logotype.
   * Defaults to 32 (tile and logotype) and 24 (mark).
   */
  readonly size = input<number | null>(null);
  /** Accessible name. Defaults to the product name. */
  readonly label = input<string>(BRAND.fullName);
  /**
   * Purely decorative: hides the logo from assistive tech (no role, no label). Use it when the
   * product name is already rendered as visible text next to the logo.
   */
  readonly decorative = input(false);

  protected readonly tileSize = LOGO_TILE_SIZE;
  protected readonly tileRadius = LOGO_TILE_RADIUS;
  protected readonly stemPath = LOGO_STEM_PATH;
  protected readonly chevronPath = LOGO_CHEVRON_PATH;
  protected readonly textPath = LOGO_TEXT_PATH;
  protected readonly tileMarkTransform = `translate(${LOGO_TILE_MARK_X} ${LOGO_TILE_MARK_Y}) scale(${LOGO_TILE_MARK_SCALE})`;

  protected readonly px = computed(() => {
    const size = this.size();
    if (size !== null) return size;
    return this.variant() === 'mark' ? 24 : 32;
  });

  protected readonly width = computed(() => {
    switch (this.variant()) {
      case 'tile':
        return this.px();
      case 'horizontal':
        return (this.px() * LOGO_HORIZONTAL_WIDTH) / LOGO_MARK_HEIGHT;
      default:
        return (this.px() * LOGO_MARK_WIDTH) / LOGO_MARK_HEIGHT;
    }
  });

  protected readonly height = computed(() => this.px());

  protected readonly viewBox = computed(() => {
    switch (this.variant()) {
      case 'tile':
        return `0 0 ${LOGO_TILE_SIZE} ${LOGO_TILE_SIZE}`;
      case 'horizontal':
        return `0 0 ${LOGO_HORIZONTAL_WIDTH} ${LOGO_MARK_HEIGHT}`;
      default:
        return `0 0 ${LOGO_MARK_WIDTH} ${LOGO_MARK_HEIGHT}`;
    }
  });
}
