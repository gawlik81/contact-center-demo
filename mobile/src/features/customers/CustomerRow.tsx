import { memo } from 'react';
import { useTranslation } from 'react-i18next';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import Svg, { Path } from 'react-native-svg';

import type { Customer } from '@/services/customers';
import { fonts, space, touchTarget, type, useThemeColors } from '@/shared/ui';

import { displayNameOf, formatServerDateTime } from './customer-format';

export interface CustomerRowProps {
  customer: Customer;
  onOpen: (customer: Customer) => void;
}

/**
 * One search result: the name (or what stands in for it), the first number and e-mail, the last
 * contact. A full-width row with a divider and a ripple, not a card (DESIGN.md: flat at rest,
 * surfaces split by a 1 dp line). TalkBack reads the row as one button.
 */
export const CustomerRow = memo(function CustomerRow({ customer, onOpen }: CustomerRowProps) {
  const { t, i18n } = useTranslation();
  const colors = useThemeColors();
  const name = displayNameOf(customer) ?? t('customers.search.noName');
  const phone = customer.phones[0] ?? null;
  const email = customer.emails[0] ?? null;
  // Shown as a contact line only when the name is not already that value.
  const contact = [phone, email].filter((value) => value !== null && value !== name).join(' · ');
  const lastContact = formatServerDateTime(customer.lastContactAt, i18n.language);
  const lastLine = lastContact
    ? t('customers.search.lastContact', { date: lastContact })
    : t('customers.search.noContacts');

  return (
    <Pressable
      testID={`customer-row-${customer.customerId}`}
      onPress={() => onOpen(customer)}
      accessibilityRole="button"
      accessibilityLabel={[name, contact, lastLine].filter(Boolean).join(', ')}
      accessibilityHint={t('customers.search.openHint')}
      android_ripple={{ color: colors.surfaceMuted }}
      style={[styles.row, { borderBottomColor: colors.borderSubtle }]}
    >
      <View style={styles.text}>
        <Text numberOfLines={2} style={[styles.name, { color: colors.textStrong }]}>
          {name}
        </Text>
        {contact ? (
          <Text numberOfLines={1} style={[styles.contact, { color: colors.textDefault }]}>
            {contact}
          </Text>
        ) : null}
        <Text style={[styles.caption, { color: colors.textMuted }]}>{lastLine}</Text>
      </View>
      <Chevron color={colors.textMuted} />
    </Pressable>
  );
});

/** Forward chevron (opens the card); decorative, the row is the button. */
function Chevron({ color }: { color: string }) {
  return (
    <View importantForAccessibility="no-hide-descendants" accessible={false}>
      <Svg width={20} height={20} viewBox="0 0 24 24" fill="none" stroke={color}>
        <Path d="M9 6l6 6-6 6" strokeWidth={1.75} strokeLinecap="round" strokeLinejoin="round" />
      </Svg>
    </View>
  );
}

const styles = StyleSheet.create({
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
    minHeight: touchTarget + space[4],
    paddingHorizontal: space[4],
    paddingVertical: space[3],
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  text: {
    flex: 1,
    gap: 2,
  },
  name: {
    ...type.heading,
  },
  contact: {
    // Numbers and addresses are compared digit by digit (The Real Mono Rule), at body weight.
    ...type.caption,
    fontFamily: fonts.mono,
  },
  caption: {
    ...type.caption,
  },
});
