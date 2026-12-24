import { View } from 'react-native';
import Svg, { Path } from 'react-native-svg';

import {
  LOGO_CHEVRON_PATH,
  LOGO_HORIZONTAL_WIDTH,
  LOGO_MARK_HEIGHT,
  LOGO_MARK_WIDTH,
  LOGO_STEM_PATH,
  LOGO_TEXT_PATH,
} from './logo-geometry';
import { useThemeColors } from './theme';

export interface LogoProps {
  /** `mark`: the "<" mark alone; `horizontal`: mark + outlined "KMNContactCenter". */
  variant?: 'mark' | 'horizontal';
  /**
   * `brand` on the sign-in screens (brand stem + brand orange), `app` inside the app (stem +
   * accent). Never both in one view (DESIGN.md, The Two Palettes Rule).
   */
  palette?: 'app' | 'brand';
  /** Height in dp (smallest: 16 for the mark, 24 for the logotype). Defaults to 24 / 28. */
  size?: number;
  /**
   * Accessible name. Null when the product name is written next to the logo: the logo is then
   * hidden from TalkBack, so the name is announced once.
   */
  label: string | null;
  testID?: string;
}

/**
 * KMNContactCenter logo (port of the web `cc-logo`, same geometry). Colours follow the theme, so
 * light and dark schemes need nothing more; the dp size does not grow with the font scale.
 */
export function Logo({ variant = 'mark', palette = 'app', size, label, testID }: LogoProps) {
  const colors = useThemeColors();
  // DESIGN.md minimums: mark 16, logotype 24 (smaller loses the "<" and the outlined name).
  const minimum = variant === 'mark' ? 16 : 24;
  const height = Math.max(minimum, size ?? (variant === 'mark' ? 24 : 28));
  const viewWidth = variant === 'mark' ? LOGO_MARK_WIDTH : LOGO_HORIZONTAL_WIDTH;
  // Whole dp: react-native-svg rounds its own box, a fractional outer box would not match it.
  const width = Math.round((height * viewWidth) / LOGO_MARK_HEIGHT);
  const stem = palette === 'brand' ? colors.logoBrandStem : colors.logoStem;
  const chevron = palette === 'brand' ? colors.brandOrange : colors.logoChevron;

  return (
    <View
      testID={testID}
      style={{ width, height }}
      {...(label
        ? { accessible: true, accessibilityRole: 'image' as const, accessibilityLabel: label }
        : { accessible: false, importantForAccessibility: 'no-hide-descendants' as const })}
    >
      <Svg width={width} height={height} viewBox={`0 0 ${viewWidth} ${LOGO_MARK_HEIGHT}`}>
        <Path d={LOGO_STEM_PATH} fill={stem} />
        <Path d={LOGO_CHEVRON_PATH} fill={chevron} />
        {variant === 'horizontal' ? <Path d={LOGO_TEXT_PATH} fill={stem} /> : null}
      </Svg>
    </View>
  );
}
