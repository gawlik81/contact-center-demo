import { useColorScheme } from 'react-native';

/**
 * Tokens of the KMNContactCenter design system (DESIGN.md, frontend/src/styles.scss). The brand
 * palette (`logoBrand*`, `brandOrange`) is for the logo only: on the sign-in screens the logo
 * carries it and buttons, fields and messages stay on app tokens (The Two Palettes Rule). React
 * Native has no OKLCH, so danger / warning are their sRGB equivalents of the OKLCH values in
 * DESIGN.md.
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
  /** Logo, app palette (inside the app). */
  logoStem: string;
  logoChevron: string;
  /** Logo, brand palette (sign-in): never for buttons, states or text. */
  logoBrandStem: string;
  brandOrange: string;
  /** Time / AHT colour; also the "after contact" status (DESIGN.md `time`, `time-soft`). */
  time: string;
  timeSoft: string;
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
  logoStem: '#1B2025',
  logoChevron: '#3772BB',
  logoBrandStem: '#0C2A36',
  brandOrange: '#F25C05',
  time: '#5740A1',
  timeSoft: '#EEECFF',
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
  logoStem: '#E1E5EA',
  logoChevron: '#64A1EE',
  logoBrandStem: '#FFFFFF',
  brandOrange: '#F25C05',
  time: '#C3B9FF',
  timeSoft: '#2E274E',
};

/** 4 dp steps (DESIGN.md spacing). */
export const space = { 1: 4, 2: 8, 3: 12, 4: 16, 6: 24, 8: 32 } as const;

export const radius = { sm: 6, md: 10, lg: 16, full: 999 } as const;

/** Material minimum touch target (48 dp). */
export const touchTarget = 48;

/**
 * Font families embedded by the expo-font config plugin (app.config.ts): Android xml font
 * families, so `fontWeight` picks the face (Geist 400/500/600/700, Geist Mono 400/500/700).
 */
export const fonts = { ui: 'Geist', mono: 'GeistMono' } as const;

/**
 * Type roles in sp (font scaling stays on). Body is 16 on mobile, above the web 14, as the Android
 * floor for readable body text. Geist everywhere (The One Family Rule); `value` is Geist Mono 700
 * for data compared or copied digit by digit (codes, timers), never a generic monospace (The Real
 * Mono Rule).
 */
export const type = {
  display: { fontFamily: fonts.ui, fontSize: 24, lineHeight: 32, fontWeight: '600' },
  title: { fontFamily: fonts.ui, fontSize: 20, lineHeight: 28, fontWeight: '600' },
  heading: { fontFamily: fonts.ui, fontSize: 16, lineHeight: 24, fontWeight: '600' },
  body: { fontFamily: fonts.ui, fontSize: 16, lineHeight: 24, fontWeight: '400' },
  label: { fontFamily: fonts.ui, fontSize: 14, lineHeight: 20, fontWeight: '500' },
  caption: { fontFamily: fonts.ui, fontSize: 13, lineHeight: 18, fontWeight: '400' },
  badge: {
    fontFamily: fonts.ui,
    fontSize: 12,
    lineHeight: 16,
    fontWeight: '600',
    letterSpacing: 0.7,
  },
  value: { fontFamily: fonts.mono, fontSize: 16, lineHeight: 22, fontWeight: '700' },
  /** One-time code field: large fixed-width digits, spaced for reading back. */
  code: {
    fontFamily: fonts.mono,
    fontSize: 28,
    lineHeight: 36,
    fontWeight: '500',
    letterSpacing: 6,
  },
} as const;

export function useThemeColors(): ThemeColors {
  return useColorScheme() === 'dark' ? dark : light;
}

export const themes = { light, dark } as const;
