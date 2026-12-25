import { router, useLocalSearchParams } from 'expo-router';
import { useCallback, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import {
  ActivityIndicator,
  FlatList,
  RefreshControl,
  ScrollView,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { session } from '@/features/auth/use-session';
import { ContactHistoryItem } from '@/features/customers/ContactHistoryItem';
import { ListSkeleton } from '@/features/customers/ListSkeleton';
import { displayNameOf, formatServerDateTime } from '@/features/customers/customer-format';
import { useCustomerCard } from '@/features/customers/use-customer-card';
import { useCustomerHistory } from '@/features/customers/use-customer-history';
import type { ContactHistoryEntry, Customer } from '@/services/customers';
import { messageText, type ErrorMessage } from '@/shared/i18n/api-error-message';
import {
  Button,
  EmptyState,
  NavIcon,
  Notice,
  fonts,
  space,
  type,
  useThemeColors,
} from '@/shared/ui';

const keyOf = (entry: ContactHistoryEntry) => entry.contactId;
const renderEntry = ({ item }: { item: ContactHistoryEntry }) => (
  <ContactHistoryItem entry={item} />
);

/**
 * Customer card (`/customers/[id]`, MOB-008): who the customer is, how to reach them and the
 * contact history, newest first, loaded page by page as the agent scrolls. Pull to refresh loads
 * the card and the history again. The route carries the id only; while the card loads, the row
 * from the search (memory only) stands in for it.
 */
export default function CustomerCardScreen() {
  const { t } = useTranslation();
  const colors = useThemeColors();
  const params = useLocalSearchParams<{ id: string }>();
  const customerId = typeof params.id === 'string' ? params.id : '';
  const card = useCustomerCard(session.client, customerId);
  const { state } = card;
  // The history goes out with the card only when the customer is known to exist (a row of the
  // search stands in); otherwise after the card, and never for a customer that is not found.
  const history = useCustomerHistory(session.client, customerId, {
    enabled: state.status === 'ready' || (state.status === 'loading' && state.preview !== null),
  });

  const refreshing = (state.status === 'ready' && state.refreshing) || history.refreshing;
  // The controllers' methods are stable; the hooks' result objects are new on every render.
  const { reload: reloadCard } = card;
  const { reload: reloadHistory, loadMore, hasMore, error: historyError } = history;
  const onRefresh = useCallback(() => {
    reloadCard();
    reloadHistory();
  }, [reloadCard, reloadHistory]);
  const onEndReached = useCallback(() => {
    if (hasMore && historyError === null) loadMore();
  }, [hasMore, historyError, loadMore]);

  if (state.status === 'notFound') {
    return (
      <Centered>
        <EmptyState
          testID="customer-not-found"
          icon={<NavIcon name="customers" color={colors.textMuted} size={32} />}
          title={t('customers.card.notFoundTitle')}
          description={t('customers.card.notFoundDescription')}
        >
          <Button
            testID="customer-back"
            label={t('customers.card.back')}
            variant="tonal"
            onPress={() => (router.canGoBack() ? router.back() : router.replace('/customers'))}
          />
        </EmptyState>
      </Centered>
    );
  }
  if (state.status === 'idle') {
    // Cleared at the end of the session: nothing to show (the sign-in screen takes over).
    return <Centered />;
  }

  const customer: Customer | null = state.status === 'ready' ? state.customer : state.preview;
  const refreshError =
    state.status === 'ready' ? (state.refreshError ?? history.refreshError) : null;

  return (
    <SafeAreaView edges={['left', 'right']} style={styles.safeArea}>
      <FlatList
        testID="customer-card"
        data={state.status === 'ready' ? history.items : []}
        keyExtractor={keyOf}
        renderItem={renderEntry}
        onEndReached={onEndReached}
        onEndReachedThreshold={0.5}
        refreshControl={
          <RefreshControl
            refreshing={refreshing}
            onRefresh={onRefresh}
            enabled={state.status === 'ready'}
            colors={[colors.accent]}
            progressBackgroundColor={colors.surfaceRaised}
            tintColor={colors.accent}
          />
        }
        contentContainerStyle={styles.content}
        ListHeaderComponent={
          <View>
            {customer ? (
              <CustomerDetails customer={customer} />
            ) : (
              <ListSkeleton
                testID="customer-card-loading"
                label={t('customers.card.loading')}
                rows={1}
              />
            )}
            {state.status === 'error' ? (
              <EmptyState
                testID="customer-card-error"
                title={t('customers.card.errorTitle')}
                description={messageText(t, state.error)}
              >
                <Button
                  testID="customer-card-retry"
                  label={t('customers.card.retry')}
                  variant="tonal"
                  onPress={card.retry}
                />
              </EmptyState>
            ) : null}
            {refreshError ? (
              <View style={styles.notice}>
                <Notice tone="warning" testID="customer-refresh-error">
                  {`${t('customers.card.refreshFailed')} ${messageText(t, refreshError)}`}
                </Notice>
              </View>
            ) : null}
            {state.status !== 'error' ? (
              <Text
                accessibilityRole="header"
                style={[
                  styles.sectionTitle,
                  { color: colors.textStrong, borderBottomColor: colors.borderSubtle },
                ]}
              >
                {t('customers.history.title')}
              </Text>
            ) : null}
          </View>
        }
        ListEmptyComponent={
          state.status === 'loading' ||
          (state.status === 'ready' && history.status === 'loading') ? (
            <ListSkeleton
              testID="customer-history-loading"
              label={t('customers.card.loading')}
              rows={3}
            />
          ) : state.status === 'ready' ? (
            <HistoryEmpty status={history.status} error={history.error} onRetry={history.retry} />
          ) : undefined
        }
        ListFooterComponent={
          state.status === 'ready' && history.items.length > 0 ? (
            <HistoryFooter
              loadingMore={history.loadingMore}
              hasMore={history.hasMore}
              error={history.error}
              onMore={history.loadMore}
              onRetry={history.retry}
            />
          ) : undefined
        }
      />
    </SafeAreaView>
  );
}

function Centered({ children }: { children?: ReactNode }) {
  return (
    <SafeAreaView edges={['left', 'right']} style={styles.safeArea}>
      <ScrollView contentContainerStyle={styles.centered}>{children}</ScrollView>
    </SafeAreaView>
  );
}

/** Name, external id, phones, e-mails and the last contact. Values can be selected and copied. */
function CustomerDetails({ customer }: { customer: Customer }) {
  const { t, i18n } = useTranslation();
  const colors = useThemeColors();
  const name = displayNameOf(customer) ?? t('customers.search.noName');
  const lastContact = formatServerDateTime(customer.lastContactAt, i18n.language);

  return (
    <View testID="customer-details" style={styles.details}>
      <Text
        accessibilityRole="header"
        selectable
        style={[styles.name, { color: colors.textStrong }]}
      >
        {name}
      </Text>
      {customer.externalId ? (
        <Fact label={t('customers.card.externalId')} values={[customer.externalId]} />
      ) : null}
      <Fact
        label={t('customers.card.phones')}
        values={customer.phones}
        empty={t('customers.card.noPhones')}
      />
      <Fact
        label={t('customers.card.emails')}
        values={customer.emails}
        empty={t('customers.card.noEmails')}
      />
      <Text style={[styles.caption, { color: colors.textMuted }]}>
        {lastContact
          ? t('customers.search.lastContact', { date: lastContact })
          : t('customers.search.noContacts')}
      </Text>
    </View>
  );
}

function Fact({
  label,
  values,
  empty,
}: {
  label: string;
  values: readonly string[];
  empty?: string;
}) {
  const colors = useThemeColors();
  return (
    <View style={styles.fact}>
      <Text style={[styles.caption, { color: colors.textMuted }]}>{label}</Text>
      {values.length > 0 ? (
        values.map((value) => (
          <Text key={value} selectable style={[styles.value, { color: colors.textStrong }]}>
            {value}
          </Text>
        ))
      ) : (
        <Text style={[styles.bodyText, { color: colors.textDefault }]}>{empty}</Text>
      )}
    </View>
  );
}

/** The history has no item to show: empty, or its first page failed. */
function HistoryEmpty({
  status,
  error,
  onRetry,
}: {
  status: string;
  error: ErrorMessage | null;
  onRetry: () => void;
}) {
  const { t } = useTranslation();
  if (status === 'error' && error) {
    return (
      <EmptyState
        testID="customer-history-error"
        title={t('customers.history.errorTitle')}
        description={messageText(t, error)}
      >
        <Button
          testID="customer-history-retry"
          label={t('customers.history.retry')}
          variant="tonal"
          onPress={onRetry}
        />
      </EmptyState>
    );
  }
  return (
    <EmptyState
      testID="customer-history-empty"
      title={t('customers.history.empty')}
      description={t('customers.history.emptyDescription')}
    />
  );
}

/** End of the list: the next page loading, its failure with a retry, a button, or the end. */
function HistoryFooter({
  loadingMore,
  hasMore,
  error,
  onMore,
  onRetry,
}: {
  loadingMore: boolean;
  hasMore: boolean;
  error: ErrorMessage | null;
  onMore: () => void;
  onRetry: () => void;
}) {
  const { t } = useTranslation();
  const colors = useThemeColors();

  if (loadingMore) {
    return (
      <View
        testID="customer-history-loading-more"
        accessible
        accessibilityLabel={t('customers.history.loadingMore')}
        accessibilityLiveRegion="polite"
        style={styles.footer}
      >
        <ActivityIndicator color={colors.accent} />
        <Text style={[styles.caption, { color: colors.textMuted }]}>
          {t('customers.history.loadingMore')}
        </Text>
      </View>
    );
  }
  if (error) {
    return (
      <View testID="customer-history-more-error" style={styles.footer}>
        <Notice tone="danger" announcement={t('customers.history.moreError')}>
          {`${t('customers.history.moreError')} ${messageText(t, error)}`}
        </Notice>
        <Button
          testID="customer-history-more-retry"
          label={t('customers.history.retry')}
          variant="tonal"
          onPress={onRetry}
        />
      </View>
    );
  }
  if (hasMore) {
    // Scrolling loads the next page by itself; the button is for TalkBack and switch access.
    return (
      <View style={styles.footer}>
        <Button
          testID="customer-history-more"
          label={t('customers.history.loadMore')}
          variant="text"
          onPress={onMore}
        />
      </View>
    );
  }
  return (
    <View style={styles.footer}>
      <Text testID="customer-history-end" style={[styles.caption, { color: colors.textMuted }]}>
        {t('customers.history.end')}
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
  },
  content: {
    flexGrow: 1,
  },
  centered: {
    flexGrow: 1,
    justifyContent: 'center',
    padding: space[4],
  },
  details: {
    gap: space[3],
    padding: space[4],
  },
  name: {
    ...type.title,
  },
  fact: {
    gap: 2,
  },
  value: {
    ...type.body,
    // Numbers and addresses are compared and copied character by character (The Real Mono Rule).
    fontFamily: fonts.mono,
    fontWeight: '400',
  },
  bodyText: {
    ...type.body,
  },
  caption: {
    ...type.caption,
  },
  notice: {
    paddingHorizontal: space[4],
    paddingBottom: space[3],
  },
  sectionTitle: {
    ...type.heading,
    paddingHorizontal: space[4],
    paddingTop: space[4],
    paddingBottom: space[2],
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  footer: {
    alignItems: 'center',
    gap: space[3],
    padding: space[4],
  },
});
