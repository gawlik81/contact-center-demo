import { fireEvent, screen } from '@testing-library/react-native';

/** Signed-in bottom tabs (MOB-007), in order, with their Polish labels. */
export const TABS = [
  { name: 'status', label: 'Status' },
  { name: 'customers', label: 'Klienci' },
  { name: 'account', label: 'Konto' },
] as const;

export type TabName = (typeof TABS)[number]['name'];

/**
 * A tab button. Found by test id: its role is platform-specific (react-navigation gives `tab` on
 * Android and `button` on iOS, which Jest renders), its accessible name is the tab label.
 */
export function tabButton(name: TabName) {
  return screen.getByTestId(`tab-${name}`);
}

/** The signed-in agent has landed: the Status tab (first tab, `/`) is on screen. */
export async function findSignedInHome(): Promise<void> {
  await screen.findByTestId('status-placeholder');
}

/** Presses a bottom tab. */
export async function openTab(name: TabName): Promise<void> {
  await fireEvent.press(await screen.findByTestId(`tab-${name}`));
}
