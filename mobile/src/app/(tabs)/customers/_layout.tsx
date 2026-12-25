import { Stack } from 'expo-router';
import { useTranslation } from 'react-i18next';

import { headerOptions, useThemeColors } from '@/shared/ui';

/**
 * Customers tab: a native Stack, so the customer card (MOB-008, `customers/[id]`) opens over the
 * search with a back arrow while the tab bar stays.
 */
export default function CustomersLayout() {
  const { t } = useTranslation();
  const colors = useThemeColors();

  return (
    <Stack
      screenOptions={{
        ...headerOptions(colors),
        contentStyle: { backgroundColor: colors.surfacePage },
      }}
    >
      <Stack.Screen name="index" options={{ title: t('tabs.customers') }} />
      <Stack.Screen name="[id]" options={{ title: t('customers.card.title') }} />
    </Stack>
  );
}
