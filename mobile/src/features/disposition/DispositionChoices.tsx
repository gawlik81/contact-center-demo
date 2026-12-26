import type { DispositionTone } from '@/services/contacts';
import { ChoiceList, useThemeColors, type ThemeColors } from '@/shared/ui';

export interface DispositionChoicesProps {
  /** Accessible name of the group (the section heading). */
  label: string;
  choices: readonly { code: string; label: string; tone: DispositionTone }[];
  selected: string | null;
  onSelect: (code: string) => void;
  disabled: boolean;
  /** Set after a save without a code: the group is marked invalid. */
  invalid: boolean;
  /** Read by TalkBack on the rows while invalid. */
  invalidHint: string;
}

/** Colour of a disposition's dot (web tone classes; DESIGN.md state colours). */
function toneColor(tone: DispositionTone, colors: ThemeColors): string {
  switch (tone) {
    case 'positive':
      return colors.connected;
    case 'negative':
      return colors.danger;
    case 'warning':
      return colors.warningText;
    case 'neutral':
      return colors.borderControl;
  }
}

/**
 * The codes of a contact as the shared radio list (`ChoiceList`, as the organization choice):
 * full-width 56 dp rows, labels wrap (supervisor labels can be long). The tone is a dot next to
 * the name, never colour alone. Rows are `acw-codes-<code>`.
 */
export function DispositionChoices({
  label,
  choices,
  selected,
  onSelect,
  disabled,
  invalid,
  invalidHint,
}: DispositionChoicesProps) {
  const colors = useThemeColors();
  return (
    <ChoiceList
      testID="acw-codes"
      label={label}
      choices={choices.map((c) => ({
        id: c.code,
        label: c.label,
        marker: toneColor(c.tone, colors),
      }))}
      selectedId={selected}
      onSelect={onSelect}
      disabled={disabled}
      invalid={invalid}
      invalidHint={invalidHint}
    />
  );
}
