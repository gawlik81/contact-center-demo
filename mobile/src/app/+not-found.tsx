import { useRouter } from 'expo-router';
import { useTranslation } from 'react-i18next';
import { StyleSheet, Text, View } from 'react-native';

import { Button, space, type, useThemeColors } from '@/shared/ui';

export default function NotFoundScreen() {
  const { t } = useTranslation();
  const router = useRouter();
  const colors = useThemeColors();

  return (
    <View style={styles.container}>
      <Text style={[styles.message, { color: colors.textDefault }]}>{t('notFound.message')}</Text>
      <Button label={t('notFound.goHome')} onPress={() => router.replace('/')} />
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    padding: space[4],
    gap: space[4],
  },
  message: {
    ...type.body,
  },
});
