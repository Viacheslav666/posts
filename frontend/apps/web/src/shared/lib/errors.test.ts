import { describe, expect, it } from 'vitest';

import {
  ApiProblemError,
  AppError,
  BILLING_FROZEN_CODE,
  getErrorMessage,
  getLocalizedErrorMessage,
  INGEST_RESPONSIBILITY_REQUIRED_CODE,
  INGEST_SSRF_BLOCKED_CODE,
  INSUFFICIENT_PERMISSIONS_CODE,
  isBillingFrozen,
  isIngestResponsibilityRequired,
  isIngestSsrfBlocked,
  isInsufficientPermissions,
  isOptimisticLockConflict,
  isPlanLimitExceeded,
  isPromoInvalid,
  isTwoFactorRequired,
  OPTIMISTIC_LOCK_CONFLICT_CODE,
  PLAN_LIMIT_EXCEEDED_CODE,
  PROMO_INVALID_CODE,
  toApiProblemError,
  TWO_FACTOR_REQUIRED_CODE,
} from './errors';

describe('getErrorMessage', () => {
  it('reads AppError message', () => {
    expect(getErrorMessage(new AppError('boom', { code: 'X' }))).toBe('boom');
  });

  it('falls back for unknown values', () => {
    expect(getErrorMessage(null, 'fallback')).toBe('fallback');
  });
});

describe('ApiProblemError', () => {
  it('maps ProblemDetail fields', () => {
    const error = new ApiProblemError({
      title: 'Unauthorized',
      detail: 'Invalid email or password',
      status: 401,
      code: 'unauthorized',
    });
    expect(error.message).toBe('Invalid email or password');
    expect(error.code).toBe('unauthorized');
    expect(error.status).toBe(401);
  });

  it('detects provisional two-factor code', () => {
    const error = toApiProblemError({
      code: TWO_FACTOR_REQUIRED_CODE,
      detail: 'TOTP code required',
      status: 401,
    });
    expect(isTwoFactorRequired(error)).toBe(true);
  });

  it('detects insufficient_permissions', () => {
    const error = toApiProblemError({
      code: INSUFFICIENT_PERMISSIONS_CODE,
      detail: 'Forbidden',
      status: 403,
    });
    expect(isInsufficientPermissions(error)).toBe(true);
  });

  it('detects plan_limit_exceeded', () => {
    const error = toApiProblemError({
      code: PLAN_LIMIT_EXCEEDED_CODE,
      detail: 'Channel limit reached',
      status: 402,
    });
    expect(isPlanLimitExceeded(error)).toBe(true);
  });

  it('detects billing_frozen and promo_invalid', () => {
    expect(
      isBillingFrozen(
        toApiProblemError({ code: BILLING_FROZEN_CODE, detail: 'frozen', status: 402 }),
      ),
    ).toBe(true);
    expect(
      isPromoInvalid(
        toApiProblemError({ code: PROMO_INVALID_CODE, detail: 'bad promo', status: 400 }),
      ),
    ).toBe(true);
  });

  it('localizes grabber and billing problem details', () => {
    expect(
      getLocalizedErrorMessage(
        toApiProblemError({
          code: OPTIMISTIC_LOCK_CONFLICT_CODE,
          detail: 'Rule version mismatch',
          status: 409,
        }),
      ),
    ).toBe('Настройки правила обновились. Страница обновлена, попробуйте сохранить ещё раз.');
    expect(
      isOptimisticLockConflict(
        toApiProblemError({
          code: OPTIMISTIC_LOCK_CONFLICT_CODE,
          detail: 'Rule version mismatch',
          status: 409,
        }),
      ),
    ).toBe(true);
    expect(
      getLocalizedErrorMessage(
        toApiProblemError({
          code: 'validation_failed',
          detail: 'Insufficient balance for one day',
          status: 402,
        }),
      ),
    ).toBe('Недостаточно средств на балансе для оплаты одного дня тарифа. Пополните баланс.');
    expect(
      getLocalizedErrorMessage(
        toApiProblemError({
          code: PLAN_LIMIT_EXCEEDED_CODE,
          detail: 'Too many connected groups for this plan',
          status: 409,
        }),
      ),
    ).toBe('Слишком много подключённых групп для этого тарифа.');
    expect(
      getLocalizedErrorMessage(
        toApiProblemError({ code: 'not_found', detail: 'Plan not found', status: 404 }),
      ),
    ).toBe('Тариф не найден.');
    expect(
      getLocalizedErrorMessage(
        toApiProblemError({ code: 'validation_failed', detail: 'Plan is inactive', status: 400 }),
      ),
    ).toBe('Этот тариф сейчас недоступен.');
    expect(
      getLocalizedErrorMessage(
        toApiProblemError({
          code: 'validation_failed',
          detail: 'Plan is not available in balance mode',
          status: 400,
        }),
      ),
    ).toBe('Этот тариф недоступен при оплате с баланса.');
  });

  it('detects ingest SSRF / responsibility codes', () => {
    expect(
      isIngestSsrfBlocked(
        toApiProblemError({ code: INGEST_SSRF_BLOCKED_CODE, detail: 'ssrf', status: 422 }),
      ),
    ).toBe(true);
    expect(
      isIngestResponsibilityRequired(
        toApiProblemError({
          code: INGEST_RESPONSIBILITY_REQUIRED_CODE,
          detail: 'legal',
          status: 422,
        }),
      ),
    ).toBe(true);
  });
});

