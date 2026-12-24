/**
 * Rules of a new password, as the backend checks them (ChangePasswordRequest: 8–128 characters;
 * AuthServiceImpl.validatePasswordStrength: at least one digit and one capital letter). Shown
 * live; the server stays the judge (422).
 */
export interface PasswordRuleState {
  length: boolean;
  digit: boolean;
  upper: boolean;
}

export const PASSWORD_MIN_LENGTH = 8;
export const PASSWORD_MAX_LENGTH = 128;

export function checkPasswordRules(password: string): PasswordRuleState {
  return {
    length: password.length >= PASSWORD_MIN_LENGTH && password.length <= PASSWORD_MAX_LENGTH,
    digit: /[0-9]/.test(password),
    // A letter that has a lower-case form and is not it: Polish and Ukrainian capitals count too
    // (Java Character.isUpperCase on the server). No \p{Lu}: not every engine has it.
    upper: [...password].some((c) => c !== c.toLowerCase() && c === c.toUpperCase()),
  };
}

export function meetsPasswordRules(password: string): boolean {
  const state = checkPasswordRules(password);
  return state.length && state.digit && state.upper;
}
