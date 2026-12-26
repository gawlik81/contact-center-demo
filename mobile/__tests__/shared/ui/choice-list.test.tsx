import { fireEvent, render, screen, within } from '@testing-library/react-native';
import { StyleSheet } from 'react-native';

import { ChoiceList, themes } from '@/shared/ui';

const mockScheme = jest.fn<'light' | 'dark', []>(() => 'light');
jest.mock('react-native/Libraries/Utilities/useColorScheme', () => ({
  __esModule: true,
  default: () => mockScheme(),
}));

const CHOICES = [
  { id: 'SALE', label: 'Sprzedaż', marker: '#1a7f37' },
  { id: 'OTHER', label: 'Inne' },
];

async function renderList(props: Partial<Parameters<typeof ChoiceList>[0]> = {}) {
  const onSelect = jest.fn();
  await render(
    <ChoiceList
      testID="codes"
      label="Dyspozycja"
      choices={CHOICES}
      selectedId={null}
      onSelect={onSelect}
      {...props}
    />,
  );
  return onSelect;
}

const groupStyle = () => StyleSheet.flatten(screen.getByTestId('codes').props.style);

describe('ChoiceList', () => {
  it('is a radio group with one radio per choice; rows get <testID>-<id>', async () => {
    const onSelect = await renderList({ selectedId: 'OTHER' });
    const group = screen.getByTestId('codes');
    expect(group.props.accessibilityRole).toBe('radiogroup');
    expect(group).toHaveAccessibleName('Dyspozycja');
    expect(within(group).getAllByRole('radio')).toHaveLength(2);
    expect(screen.getByTestId('codes-OTHER')).toBeChecked();
    expect(screen.getByTestId('codes-SALE')).not.toBeChecked();

    await fireEvent.press(screen.getByTestId('codes-SALE'));
    expect(onSelect).toHaveBeenCalledWith('SALE');
  });

  it('draws a marker only for choices that have one, hidden from TalkBack', async () => {
    await renderList();
    const marker = screen.getByTestId('codes-SALE-marker');
    expect(StyleSheet.flatten(marker.props.style).backgroundColor).toBe('#1a7f37');
    expect(marker.props.importantForAccessibility).toBe('no');
    expect(screen.queryByTestId('codes-OTHER-marker')).toBeNull();
  });

  it('invalid: a danger frame and the hint on every row for TalkBack', async () => {
    await renderList({ invalid: true, invalidHint: 'Wybierz dyspozycję przed zapisem.' });
    expect(groupStyle()).toMatchObject({ borderColor: themes.light.danger, borderWidth: 2 });
    for (const id of ['SALE', 'OTHER']) {
      expect(screen.getByTestId(`codes-${id}`).props.accessibilityHint).toBe(
        'Wybierz dyspozycję przed zapisem.',
      );
    }
  });

  it('valid: a hairline frame and no hint, even when a hint is given', async () => {
    await renderList({ invalidHint: 'Wybierz dyspozycję przed zapisem.' });
    expect(groupStyle()).toMatchObject({
      borderColor: themes.light.borderSubtle,
      borderWidth: StyleSheet.hairlineWidth,
    });
    expect(screen.getByTestId('codes-SALE').props.accessibilityHint).toBeUndefined();
  });

  it('disabled: every row is disabled and a press selects nothing', async () => {
    const onSelect = await renderList({ disabled: true });
    expect(screen.getByTestId('codes')).toBeDisabled();
    expect(screen.getByTestId('codes-SALE')).toBeDisabled();
    await fireEvent.press(screen.getByTestId('codes-SALE'));
    expect(onSelect).not.toHaveBeenCalled();
  });

  it('without a testID the rows have none (organization choice)', async () => {
    await render(
      <ChoiceList label="Organizacja" choices={CHOICES} selectedId={null} onSelect={jest.fn()} />,
    );
    expect(screen.queryByTestId('undefined-SALE')).toBeNull();
    expect(screen.getAllByRole('radio')).toHaveLength(2);
  });
});
