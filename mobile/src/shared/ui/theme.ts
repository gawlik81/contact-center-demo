import { useColorScheme } from 'react-native';

/**
 * Tokens of the KMNContactCenter design system (DESIGN.md, frontend/src/styles.scss), app palette
 * only (the brand palette belongs to the sign-in screen, MOB-006). React Native has no OKLCH, so
 * danger / warning are their sRGB equivalents of the OKLCH values in DESIGN.md.
 */
export interface ThemeColors {
  surfacePage: string;
  surfaceRaised: string;
  surfaceSunken: string;
  surfaceMuted: string;
  textStrong: string;
  textDefault: string;
  textMuted: string;
  borderSubtle: string;
  borderControl: string;
  accent: string;
  onAccent: string;
  accentSoft: string;
  onAccentSoft: string;
  success: string;
  successSoft: string;
  connected: string;
  danger: string;
  dangerSoft: string;
  dangerText: string;
  warningSoft: string;
  warningText: string;
  neutralSoft: string;
}

const light: ThemeColors = {
  surfacePage: '#FAF8F5',
  surfaceRaised: '#FDFBF9',
  surfaceSunken: '#F3F1EF',
  surfaceMuted: '#EEECE9',
  textStrong: '#1B2025',
  textDefault: '#484E54',
  textMuted: '#61676D',
  borderSubtle: '#E3E1DE',
  borderControl: '#7D8185',
  accent: '#3772BB',
  onAccent: '#FFFFFF',
  accentSoft: '#E0ECFC',
  onAccentSoft: '#0C54A0',
  success: '#005F2E',
  successSoft: '#DCF2E3',
  connected: '#4B9971',
  danger: '#C53637',
  dangerSoft: '#FFE8E6',
  dangerText: '#AC1922',
  warningSoft: '#FFEBD2',
  warningText: '#934F00',
  neutralSoft: '#E8EBEF',
};

const dark: ThemeColors = {
  surfacePage: '#0E1217',
  surfaceRaised: '#1B2025',
  surfaceSunken: '#090E12',
  surfaceMuted: '#161B20',
  textStrong: '#E1E5EA',
  textDefault: '#BABEC3',
  textMuted: '#95999D',
  borderSubtle: '#25292F',
  borderControl: '#6A6F76',
  accent: '#64A1EE',
  onAccent: '#0E1217',
  accentSoft: '#132E50',
  onAccentSoft: '#98C7FF',
  success: '#88D1A2',
  successSoft: '#09311B',
  connected: '#499167',
  danger: '#EF6661',
  dangerSoft: '#4F1A18',
  dangerText: '#FF9B93',
  warningSoft: '#462D0B',
  warningText: '#EABB79',
  neutralSoft: '#25292F',
};

/** 4 dp steps (DESIGN.md spacing). */
export const space = { 1: 4, 2: 8, 3: 12, 4: 16, 6: 24, 8: 32 } as const;

export const radius = { sm: 6, md: 10, lg: 16, full: 999 } as const;

/** Material minimum touch target (48 dp). */
export const touchTarget = 48;

/**
 * Type roles in sp (font scaling stays on). Body is 16 on mobile, above the web 14, as the Android
 * floor for readable body text. Geist / Geist Mono are not bundled yet: the system face (Roboto)
 * is used, and no generic monospace (DESIGN.md, The Real Mono Rule).
 */
export const type = {
  title: { fontSize: 20, lineHeight: 28, fontWeight: '600' },
  heading: { fontSize: 16, lineHeight: 24, fontWeight: '600' },
  body: { fontSize: 16, lineHeight: 24, fontWeight: '400' },
  label: { fontSize: 14, lineHeight: 20, fontWeight: '500' },
  caption: { fontSize: 13, lineHeight: 18, fontWeight: '400' },
  badge: { fontSize: 12, lineHeight: 16, fontWeight: '600', letterSpacing: 0.7 },
} as const;

export function useThemeColors(): ThemeColors {
  return useColorScheme() === 'dark' ? dark : light;
}

export const themes = { light, dark } as const;
