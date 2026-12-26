import { DateTimePickerAndroid } from '@react-native-community/datetimepicker';

/**
 * The native Android date and time dialogs (owner decision 2026-12-25,
 * `@react-native-community/datetimepicker`, imperative API in the platform design: no Material
 * Components theme and no config plugin needed). Resolves the picked value, or null when the agent
 * dismissed the dialog. The time dialog follows the device's 12/24-hour setting; both use the
 * device time zone (the value is a wall-clock time there).
 */
export function pickDate(value: Date, minimumDate: Date): Promise<Date | null> {
  return open({ mode: 'date', value, minimumDate });
}

export function pickTime(value: Date): Promise<Date | null> {
  return open({ mode: 'time', value });
}

/**
 * A second tap while a dialog is open updates that dialog (the native module reuses its fragment).
 * A dialog that cannot open (an APK built before this native module was added) counts as dismissed:
 * the field keeps its value and the tap never ends in an unhandled rejection.
 */
function open(props: { mode: 'date' | 'time'; value: Date; minimumDate?: Date }) {
  return new Promise<Date | null>((resolve) => {
    try {
      DateTimePickerAndroid.open({
        ...props,
        onValueChange: (_event, date) => resolve(date),
        onDismiss: () => resolve(null),
        onError: () => resolve(null),
      });
    } catch {
      resolve(null);
    }
  });
}

/** Closes an open date or time dialog (form unmounted, session ended). Never throws. */
export function dismissCallbackPickers(): void {
  for (const mode of ['date', 'time'] as const) {
    try {
      void DateTimePickerAndroid.dismiss(mode).catch(() => undefined);
    } catch {
      // Not available (an APK without the module): nothing is open.
    }
  }
}
