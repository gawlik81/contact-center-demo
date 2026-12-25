import { router } from 'expo-router';
import { useCallback, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { ActivityIndicator, FlatList, StyleSheet, Text, View } from 'react-native';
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
 * Refining a phrase keeps the earlier results on screen (with a quiet "searching" line) instead of
 * a skeleton, which shows only when there is nothing to keep. The status line under the field is a
 * live region: TalkBack hears the result count, "no results" or the error once per search.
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

  return (
    // The stack header covers the top inset and the tab bar the bottom one.
    <SafeAreaView edges={['left', 'right']} style={styles.safeArea}>
      <FlatList
        testID="customer-results"
        data={shownOf(result)}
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
            <SearchStatus result={result} />
          </View>
        }
        ListEmptyComponent={<SearchState result={result} onRetry={retry} />}
      />
    </SafeAreaView>
  );
}

const NO_CUSTOMERS: readonly Customer[] = [];

/** The rows on screen: the results, or the earlier results kept while a refined phrase loads. */
function shownOf(result: CustomerSearchResult): readonly Customer[] {
  if (result.status === 'results') return result.customers;
  if (result.status === 'loading' && result.previous !== null) return result.previous;
  return NO_CUSTOMERS;
}

/**
 * One line under the field and the screen's single live region (always mounted, so each change of
 * its text is announced; `announceForAccessibility` is deprecated on recent Android). Shown for
 * the result count and while refining; for "no results" and errors it only speaks, as the empty
 * state below already says it on screen.
 */
function SearchStatus({ result }: { result: CustomerSearchResult }) {
  const { t } = useTranslation();
  const colors = useThemeColors();
  const refining = result.status === 'loading' && result.previous !== null;
  const visible = result.status === 'results' || refining;
  let text = '';
  let testID = 'customer-search-status';
  switch (result.status) {
    case 'idle':
      break;
    case 'loading':
      text = t('customers.search.loading');
      break;
    case 'results':
      if (result.limited) {
        text = t('customers.search.limited', { count: result.customers.length });
        testID = 'customer-results-limited';
      } else {
        text = t('customers.search.resultCount', { count: result.customers.length });
        testID = 'customer-results-count';
      }
      break;
    case 'empty':
      text = t('customers.search.emptyTitle');
      break;
    case 'error':
      text = t('customers.search.errorTitle');
      break;
  }
  return (
    <View
      accessibilityLiveRegion="polite"
      accessibilityState={{ busy: result.status === 'loading' }}
      style={visible ? styles.status : styles.visuallyHidden}
    >
      {refining ? (
        <ActivityIndicator
          testID="customer-search-refining"
          size="small"
          color={colors.textMuted}
          importantForAccessibility="no"
        />
      ) : null}
      <Text testID={testID} style={[styles.caption, { color: colors.textDefault }]}>
        {text}
      </Text>
    </View>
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
      // Announced by the status line, not by the skeleton.
      return (
        <ListSkeleton
          testID="customer-search-loading"
          label={t('customers.search.loading')}
          announce={false}
        />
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
  status: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[2],
  },
  // Off screen for the eye, still read by TalkBack.
  visuallyHidden: {
    position: 'absolute',
    width: 1,
    height: 1,
    overflow: 'hidden',
  },
  caption: {
    ...type.caption,
    flexShrink: 1,
  },
});
