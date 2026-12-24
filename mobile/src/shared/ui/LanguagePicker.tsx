import { useTranslation } from 'react-i18next';
import { Pressable, StyleSheet, Text, View } from 'react-native';

import { changeAppLanguage } from '@/shared/i18n';
import { SUPPORTED_LANGUAGES, type SupportedLanguage } from '@/shared/models/language.model';

import { radius, space, touchTarget, type, useThemeColors } from './theme';

export interface LanguagePickerProps {
  /** Accessible name of the group (the visible section title). */
  label: string;
}

/**
 * Single choice of the UI language (Material segmented choice, wrapping for long names). The choice
 * is kept for the next start (src/shared/i18n/language-store.ts).
 */
export function LanguagePicker({ label }: LanguagePickerProps) {
  const { t, i18n } = useTranslation();
  const colors = useThemeColors();
  const current = i18n.language as SupportedLanguage;

  return (
    <View accessibilityRole="radiogroup" accessibilityLabel={label} style={styles.group}>
      {SUPPORTED_LANGUAGES.map((language) => {
        const selected = language === current;
        return (
          <Pressable
            key={language}
            testID={`language-${language}`}
            onPress={() => {
              if (!selected) void changeAppLanguage(language);
            }}
            accessibilityRole="radio"
            accessibilityState={{ checked: selected }}
            // The native name is read in its own language by the screen reader.
            accessibilityLanguage={language}
            android_ripple={{ color: colors.accentSoft }}
            style={[
              styles.option,
              selected
                ? { backgroundColor: colors.accentSoft, borderColor: colors.accent, borderWidth: 2 }
                : { borderColor: colors.borderControl, borderWidth: 1 },
            ]}
          >
            <Text
              style={[
                styles.text,
                selected
                  ? { color: colors.onAccentSoft, fontWeight: '600' }
                  : { color: colors.textDefault },
              ]}
            >
              {t(`language.${language}`)}
            </Text>
          </Pressable>
        );
      })}
    </View>
  );
}

const styles = StyleSheet.create({
  group: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: space[2],
  },
  option: {
    minHeight: touchTarget,
    minWidth: touchTarget,
    paddingHorizontal: space[4],
    borderRadius: radius.full,
    justifyContent: 'center',
    overflow: 'hidden',
  },
  text: {
    ...type.label,
  },
});
