import type { ProblemDetail } from '@posts/api-client';

export class AppError extends Error {
  readonly code: string;
  readonly status?: number;

  constructor(message: string, options?: { code?: string; status?: number; cause?: unknown }) {
    super(message, options?.cause ? { cause: options.cause } : undefined);
    this.name = 'AppError';
    this.code = options?.code ?? 'UNKNOWN';
    this.status = options?.status;
  }
}

/** RFC 7807 ProblemDetail from Posts API (`application/problem+json`). */
export class ApiProblemError extends AppError {
  readonly problem: ProblemDetail;
  readonly errors?: ProblemDetail['errors'];

  constructor(problem: ProblemDetail, options?: { cause?: unknown }) {
    const status = typeof problem.status === 'number' ? problem.status : undefined;
    const code = problem.code ?? 'unknown';
    const message = problem.detail || problem.title || 'Request failed';
    super(message, { code, status, cause: options?.cause });
    this.name = 'ApiProblemError';
    this.problem = problem;
    this.errors = problem.errors;
  }
}

/** Provisional code used by MSW until BE-5 formalizes 2FA challenge in OpenAPI. */
export const TWO_FACTOR_REQUIRED_CODE = 'two_factor_required';

/** OpenAPI / BE-6 ProblemCodes: role cannot perform the action. */
export const INSUFFICIENT_PERMISSIONS_CODE = 'insufficient_permissions';

/** OpenAPI ProblemCodes: channel/seat/post quota of the current plan. */
export const PLAN_LIMIT_EXCEEDED_CODE = 'plan_limit_exceeded';

/** Workspace billing frozen after unpaid grace (402). */
export const BILLING_FROZEN_CODE = 'billing_frozen';

/** Invalid or expired promo code. */
export const PROMO_INVALID_CODE = 'promo_invalid';

/** Grabber / ingest problem codes (BE-17 / BE-17b). */
export const INGEST_SSRF_BLOCKED_CODE = 'ingest_ssrf_blocked';
export const INGEST_RESPONSIBILITY_REQUIRED_CODE = 'ingest_responsibility_required';
export const INGEST_ATTRIBUTION_REQUIRED_CODE = 'ingest_attribution_required';
export const INGEST_RATE_LIMITED_CODE = 'ingest_rate_limited';
export const INGEST_VALIDATION_FAILED_CODE = 'ingest_validation_failed';

/** Optimistic lock conflict (`Rule version mismatch`). */
export const OPTIMISTIC_LOCK_CONFLICT_CODE = 'optimistic_lock_conflict';

const LOCALIZED_ERROR_DETAILS: Record<string, string> = {
  'Rule version mismatch':
    'Настройки правила обновились. Страница обновлена, попробуйте сохранить ещё раз.',
  'Rule version conflict':
    'Настройки правила обновились. Страница обновлена, попробуйте сохранить ещё раз.',
  'Insufficient balance for one day':
    'Недостаточно средств на балансе для оплаты одного дня тарифа. Пополните баланс.',
  'Too many connected groups for this plan': 'Слишком много подключённых групп для этого тарифа.',
  'Plan not found': 'Тариф не найден.',
  'Plan is inactive': 'Этот тариф сейчас недоступен.',
  'Plan is not available in balance mode': 'Этот тариф недоступен при оплате с баланса.',
};

const LOCALIZED_ERROR_CODES: Record<string, string> = {
  [OPTIMISTIC_LOCK_CONFLICT_CODE]:
    'Настройки правила обновились. Страница обновлена, попробуйте сохранить ещё раз.',
};

export function isApiProblemError(error: unknown): error is ApiProblemError {
  return error instanceof ApiProblemError;
}

export function isIngestSsrfBlocked(error: unknown): boolean {
  return isApiProblemError(error) && error.code === INGEST_SSRF_BLOCKED_CODE;
}

export function isIngestResponsibilityRequired(error: unknown): boolean {
  return isApiProblemError(error) && error.code === INGEST_RESPONSIBILITY_REQUIRED_CODE;
}

export function isIngestAttributionRequired(error: unknown): boolean {
  return isApiProblemError(error) && error.code === INGEST_ATTRIBUTION_REQUIRED_CODE;
}

export function isTwoFactorRequired(error: unknown): boolean {
  return isApiProblemError(error) && error.code === TWO_FACTOR_REQUIRED_CODE;
}

export function isInsufficientPermissions(error: unknown): boolean {
  return isApiProblemError(error) && error.code === INSUFFICIENT_PERMISSIONS_CODE;
}

export function isPlanLimitExceeded(error: unknown): boolean {
  return isApiProblemError(error) && error.code === PLAN_LIMIT_EXCEEDED_CODE;
}

export function isBillingFrozen(error: unknown): boolean {
  return isApiProblemError(error) && error.code === BILLING_FROZEN_CODE;
}

export function isPromoInvalid(error: unknown): boolean {
  return isApiProblemError(error) && error.code === PROMO_INVALID_CODE;
}

export function isOptimisticLockConflict(error: unknown): boolean {
  return isApiProblemError(error) && error.code === OPTIMISTIC_LOCK_CONFLICT_CODE;
}

/** Limit key from ProblemDetail extras when present (channels, seats, …). */
export function getPlanLimitKey(error: unknown): string | undefined {
  if (!isApiProblemError(error)) {
    return undefined;
  }
  const problem = error.problem as ProblemDetail & { limit?: string };
  return typeof problem.limit === 'string' ? problem.limit : undefined;
}

export function getErrorMessage(error: unknown, fallback = 'Unexpected error'): string {
  if (error instanceof AppError || error instanceof Error) {
    return error.message;
  }
  if (typeof error === 'string') {
    return error;
  }
  return fallback;
}

/** Maps known API English details and problem codes to Russian UI copy. */
export function getLocalizedErrorMessage(error: unknown, fallback = 'Unexpected error'): string {
  if (isApiProblemError(error)) {
    const byCode = LOCALIZED_ERROR_CODES[error.code];
    if (byCode) {
      return byCode;
    }
    const detail = error.problem.detail || error.message;
    const byDetail = LOCALIZED_ERROR_DETAILS[detail];
    if (byDetail) {
      return byDetail;
    }
  }
  const raw = getErrorMessage(error, fallback);
  return LOCALIZED_ERROR_DETAILS[raw] ?? raw;
}

export function toApiProblemError(error: unknown, status?: number): ApiProblemError {
  if (error instanceof ApiProblemError) {
    return error;
  }

  if (error && typeof error === 'object') {
    const candidate = error as ProblemDetail;
    if (
      typeof candidate.title === 'string' ||
      typeof candidate.detail === 'string' ||
      typeof candidate.code === 'string'
    ) {
      return new ApiProblemError({
        ...candidate,
        status: candidate.status ?? status,
      });
    }
  }

  return new ApiProblemError({
    title: 'Request failed',
    detail: getErrorMessage(error, 'Request failed'),
    status,
    code: 'unknown',
  });
}
