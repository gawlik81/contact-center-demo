import {
  HttpError,
  fieldErrors,
  isValidationError,
  parseProblemDetail,
  problemTypeSlug,
  type ProblemDetail,
} from '@/services/api';

describe('parseProblemDetail', () => {
  it('keeps the standard fields and extensions of a backend ProblemDetail', () => {
    const problem = parseProblemDetail({
      type: 'https://contactcenter.io/errors/invalid-token',
      title: 'Nieprawidłowy token',
      status: 401,
      detail: 'Sesja wygasła',
      timestamp: '2026-12-24T10:00:00Z',
      code: 'X',
      limit: 5,
    });

    expect(problem).toMatchObject({ status: 401, code: 'X', limit: 5 });
    expect(problemTypeSlug(problem)).toBe('invalid-token');
  });

  it('drops known fields with a wrong type', () => {
    const problem = parseProblemDetail({ status: '403', code: 7, errors: ['x'], title: 'T' });

    expect(problem).toEqual({ title: 'T' });
  });

  it.each([null, 'text', 42, ['a']])('returns null for a non-object body %p', (body) => {
    expect(parseProblemDetail(body)).toBeNull();
  });

  it('gives no slug for foreign or missing types', () => {
    expect(problemTypeSlug({ type: 'about:blank' })).toBeNull();
    expect(problemTypeSlug({})).toBeNull();
    expect(problemTypeSlug(null)).toBeNull();
  });
});

describe('isValidationError / fieldErrors', () => {
  const http = (status: number, problem: ProblemDetail | null) =>
    new HttpError('POST', '/api/x', status, problem, null);

  it('is a request validation failure only with the validation type or field errors', () => {
    const typed = http(422, { type: 'https://contactcenter.io/errors/validation-failed' });
    const withFields = http(422, { errors: { name: 'too long' } });
    const limit = http(422, { type: 'https://contactcenter.io/errors/resource-limit-exceeded' });

    expect(isValidationError(typed)).toBe(true);
    expect(isValidationError(withFields)).toBe(true);
    expect(fieldErrors(withFields)).toEqual({ name: 'too long' });
    expect(isValidationError(limit)).toBe(false);
    expect(fieldErrors(limit)).toEqual({});
    expect(isValidationError(http(400, { errors: { a: 'b' } }))).toBe(false);
    expect(isValidationError(new Error('x'))).toBe(false);
  });
});
