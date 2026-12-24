import { useTranslation } from 'react-i18next';
import { ScrollView, StyleSheet } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { EmptyState, NavIcon, space, useThemeColors } from '@/shared/ui';

/**
 * Status tab, the first tab and the `/` route of a signed-in agent. Placeholder until MOB-007
 * phase 2 adds the agent status and live events (`/ws-native`).
 */
export default function StatusScreen() {
  const { t } = useTranslation();
  const colors = useThemeColors();

  return (
    // The tab header covers the top inset and the tab bar the bottom one.
    <SafeAreaView edges={['left', 'right']} style={styles.safeArea}>
      <ScrollView contentContainerStyle={styles.content}>
        <EmptyState
          testID="status-placeholder"
          icon={<NavIcon name="status" color={colors.textMuted} size={32} />}
          title={t('status.placeholderTitle')}
          description={t('status.placeholderText')}
        />
      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
  },
  content: {
    flexGrow: 1,
    justifyContent: 'center',
    padding: space[4],
  },
});
