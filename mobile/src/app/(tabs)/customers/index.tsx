import { useTranslation } from 'react-i18next';
import { ScrollView, StyleSheet } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { EmptyState, NavIcon, space, useThemeColors } from '@/shared/ui';

/** Customer search (`/customers`). Placeholder until MOB-008 adds search and the customer card. */
export default function CustomersScreen() {
  const { t } = useTranslation();
  const colors = useThemeColors();

  return (
    // The stack header covers the top inset and the tab bar the bottom one.
    <SafeAreaView edges={['left', 'right']} style={styles.safeArea}>
      <ScrollView contentContainerStyle={styles.content}>
        <EmptyState
          testID="customers-placeholder"
          icon={<NavIcon name="customers" color={colors.textMuted} size={32} />}
          title={t('customers.placeholderTitle')}
          description={t('customers.placeholderText')}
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
