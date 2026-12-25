import { router } from 'expo-router';
import { useCallback, useEffect, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { AccessibilityInfo, FlatList, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { session } from '@/features/auth/use-session';
import { CustomerRow } from '@/features/customers/CustomerRow';
import { ListSkeleton } from '@/features/customers/ListSkeleton';
import {
  useCustomerSearch,
  type CustomerSearchResult,
} from '@/features/customers/use-customer-search';
import { MAX_SEARCH_LENGTH, type Customer } from '@/services/customers';
import { messageText } from '@/shared/i18n/api-error-message';
import { Button, EmptyState, NavIcon, TextField, space, type, useThemeColors } from '@/shared/ui';

const keyOf = (customer: Customer) => customer.customerId;

/** A second tap on a row within this time opens nothing more (no card stacked twice). */
const OPEN_GUARD_MS = 800;

/**
 * Customer search (`/customers`, MOB-008): a search field over the results. The search goes out
 * 300 ms after the last keystroke (2 characters at least); only the latest phrase's results show.
 * The screen stays mounted under the customer card, so Back returns to the same phrase and list.
 * Customer data is memory only and is wiped when the session ends (R36-05).
 */
export default function CustomersScreen() {
  const { t } = useTranslation();
  const colors = useThemeColors();
  const { input, result, setInput, retry } = useCustomerSearch(session.client);

  const lastOpen = useRef(0);
  const open = useCallback((customer: Customer) => {
    const now = Date.now();
    if (now - lastOpen.current < OPEN_GUARD_MS) return;
    lastOpen.current = now;
    // Only the id goes into the route; the card shows the row's data from memory meanwhile.
    router.push({ pathname: '/customers/[id]', params: { id: customer.customerId } });
  }, []);
  const renderItem = useCallback(
    ({ item }: { item: Customer }) => <CustomerRow customer={item} onOpen={open} />,
    [open],
  );

  const count = result.status === 'results' ? result.customers.length : null;
  useEffect(() => {
    if (count !== null) {
      AccessibilityInfo.announceForAccessibility(t('customers.search.resultCount', { count }));
    }
  }, [count, t]);

  return (
    // The stack header covers the top inset and the tab bar the bottom one.
    <SafeAreaView edges={['left', 'right']} style={styles.safeArea}>
      <FlatList
        testID="customer-results"
        data={result.status === 'results' ? result.customers : []}
        keyExtractor={keyOf}
        renderItem={renderItem}
        keyboardShouldPersistTaps="handled"
        keyboardDismissMode="on-drag"
        contentContainerStyle={styles.content}
        ListHeaderComponent={
          <View style={[styles.header, { borderBottomColor: colors.borderSubtle }]}>
            <TextField
              testID="customer-search"
              label={t('customers.search.label')}
              placeholder={t('customers.search.placeholder')}
              value={input}
              onChangeText={setInput}
              maxLength={MAX_SEARCH_LENGTH}
              hint={t('customers.search.hint')}
              autoCapitalize="none"
              autoCorrect={false}
              autoComplete="off"
              importantForAutofill="no"
              inputMode="search"
              enterKeyHint="search"
              // The keyboard stays: the agent refines the phrase while the results update.
              submitBehavior="submit"
            />
            {result.status === 'results' && result.limited ? (
              <Text
                testID="customer-results-limited"
                style={[styles.caption, { color: colors.textDefault }]}
              >
                {t('customers.search.limited', { count: result.customers.length })}
              </Text>
            ) : null}
          </View>
        }
        ListEmptyComponent={<SearchState result={result} onRetry={retry} />}
      />
    </SafeAreaView>
  );
}

/** Everything but a list of results: before typing, waiting, nothing found, failed. */
function SearchState({ result, onRetry }: { result: CustomerSearchResult; onRetry: () => void }) {
  const { t } = useTranslation();
  const colors = useThemeColors();
  const icon = <NavIcon name="customers" color={colors.textMuted} size={32} />;

  switch (result.status) {
    case 'idle':
      return (
        <EmptyState
          testID="customer-search-idle"
          icon={icon}
          title={t('customers.search.idleTitle')}
          description={t('customers.search.phoneHint')}
        />
      );
    case 'loading':
      return (
        <ListSkeleton testID="customer-search-loading" label={t('customers.search.loading')} />
      );
    case 'empty':
      return (
        <EmptyState
          testID="customer-search-empty"
          icon={icon}
          title={t('customers.search.emptyTitle')}
          description={t('customers.search.emptyDescription', { query: result.query })}
        />
      );
    case 'error':
      return (
        <EmptyState
          testID="customer-search-error"
          title={t('customers.search.errorTitle')}
          description={messageText(t, result.error)}
        >
          <Button
            testID="customer-search-retry"
            label={t('customers.search.retry')}
            variant="tonal"
            onPress={onRetry}
          />
        </EmptyState>
      );
    case 'results':
      return null;
  }
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
  },
  content: {
    flexGrow: 1,
  },
  header: {
    gap: space[3],
    padding: space[4],
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  caption: {
    ...type.caption,
  },
});
