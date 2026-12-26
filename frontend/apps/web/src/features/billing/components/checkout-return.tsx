'use client';

import { Button, Skeleton } from '@posts/ui';
import Link from 'next/link';
import { useSearchParams } from 'next/navigation';
import { useTranslations } from 'next-intl';
import { useCallback, useEffect, useState } from 'react';

import { accountHref } from '@/features/account/model/tabs';
import { applyTokenResponse, getAccessToken, getApiClient } from '@/shared/api-client';

import { checkPayment, completeMockPayment, getPayment, getWallet } from '../api/billing-api';

type CheckoutPhase = 'pending' | 'succeeded' | 'canceled' | 'error';

type CheckoutReturnProps = {
  /** Optional workspace from app route; otherwise taken from query. */
  workspaceId?: string;
};

/** After YooKassa full-page redirect the in-memory access token is gone — restore via refresh cookie. */
async function ensureAccessToken(): Promise<void> {
  if (getAccessToken()) {
    return;
  }
  const client = getApiClient();
  const result = await client.POST('/api/v1/auth/refresh', { body: {} });
  if (result.data?.accessToken) {
    applyTokenResponse(result.data);
  }
}

function phaseFromStatus(status?: string): CheckoutPhase | null {
  if (status === 'succeeded') {
    return 'succeeded';
  }
  if (status === 'canceled' || status === 'cancelled') {
    return 'canceled';
  }
  return null;
}

/**
 * Экран возврата из ЮKassa (`return_url`).
 * Статус берём по paymentId, без поиска среди последних операций.
 */
export function CheckoutReturn({ workspaceId: workspaceFromRoute }: CheckoutReturnProps) {
  const t = useTranslations('billing.return');
  const params = useSearchParams();
  const paymentId = params.get('paymentId');
  const workspaceId = workspaceFromRoute ?? params.get('workspaceId') ?? undefined;
  const mockHint = params.get('mock'); // pending | success | fail — только MSW

  const [phase, setPhase] = useState<CheckoutPhase>('pending');
  const [detail, setDetail] = useState<string | null>(null);
  const [checking, setChecking] = useState(false);

  const applyPaymentStatus = useCallback(
    (status?: string) => {
      const next = phaseFromStatus(status);
      if (next) {
        setPhase(next);
        setDetail(null);
        return true;
      }
      return false;
    },
    [],
  );

  const refreshPayment = useCallback(
    async (mode: 'poll' | 'check') => {
      if (!paymentId || !workspaceId) {
        return;
      }
      const payment =
        mode === 'check'
          ? await checkPayment({ paymentId, workspaceId })
          : await getPayment({ paymentId, workspaceId });
      if (mode === 'check') {
        await getWallet(workspaceId);
      }
      if (!applyPaymentStatus(payment.status) && mode === 'check') {
        setPhase('pending');
        setDetail(t('stillPending'));
      }
      return payment;
    },
    [applyPaymentStatus, paymentId, t, workspaceId],
  );

  useEffect(() => {
    let cancelled = false;
    let attempts = 0;

    async function resolveStatus() {
      if (!paymentId) {
        if (!cancelled) {
          setPhase('error');
          setDetail(t('missingPayment'));
        }
        return;
      }

      try {
        await ensureAccessToken();
      } catch {
        // continue: the payment request may still fail and surface the error
      }

      // MSW redirect lands with mock=pending — complete as success/fail for demos.
      if (mockHint === 'pending' || mockHint === 'success' || mockHint === 'fail') {
        try {
          const outcome = mockHint === 'fail' ? 'canceled' : 'succeeded';
          const updated = await completeMockPayment(paymentId, outcome);
          if (cancelled) return;
          if (!applyPaymentStatus(updated.status)) {
            setPhase('pending');
          }
          return;
        } catch (error) {
          if (!cancelled) {
            setPhase('error');
            setDetail(error instanceof Error ? error.message : t('unknownError'));
          }
          return;
        }
      }

      if (!workspaceId) {
        if (!cancelled) {
          setPhase('error');
          setDetail(t('missingWorkspace'));
        }
        return;
      }

      while (!cancelled && attempts < 12) {
        attempts += 1;
        try {
          const payment = await getPayment({ paymentId, workspaceId });
          if (cancelled) return;
          if (applyPaymentStatus(payment.status)) {
            return;
          }
        } catch (error) {
          if (!cancelled) {
            setPhase('error');
            setDetail(error instanceof Error ? error.message : t('unknownError'));
          }
          return;
        }
        await new Promise((resolve) => setTimeout(resolve, 1500));
      }

      if (!cancelled) {
        setPhase('pending');
        setDetail(t('stillPending'));
      }
    }

    void resolveStatus();
    return () => {
      cancelled = true;
    };
  }, [applyPaymentStatus, mockHint, paymentId, t, workspaceId]);

  const onCheckPayment = async () => {
    if (!paymentId || !workspaceId || checking) {
      return;
    }
    setChecking(true);
    try {
      await ensureAccessToken();
      await refreshPayment('check');
    } catch (error) {
      setPhase('error');
      setDetail(error instanceof Error ? error.message : t('unknownError'));
    } finally {
      setChecking(false);
    }
  };

  const tariffsHref = workspaceId ? accountHref(workspaceId, 'plans') : null;

  return (
    <div
      className="mx-auto flex min-h-[50vh] w-full max-w-lg flex-col items-center justify-center gap-4 px-4 text-center"
      data-testid="billing-checkout-return"
      data-phase={phase}
    >
      {phase === 'pending' ? (
        <>
          <Skeleton className="h-10 w-48" />
          <p className="text-sm text-muted-foreground" data-testid="billing-return-pending">
            {detail ?? t('pending')}
          </p>
        </>
      ) : null}

      {phase === 'succeeded' ? (
        <>
          <h1 className="font-display text-2xl font-semibold text-foreground">{t('successTitle')}</h1>
          <p className="text-sm text-muted-foreground" data-testid="billing-return-success">
            {t('successBody')}
          </p>
        </>
      ) : null}

      {phase === 'canceled' ? (
        <>
          <h1 className="font-display text-2xl font-semibold text-foreground">{t('errorTitle')}</h1>
          <p className="text-sm text-muted-foreground" data-testid="billing-return-canceled">
            {t('canceledBody')}
          </p>
        </>
      ) : null}

      {phase === 'error' ? (
        <>
          <h1 className="font-display text-2xl font-semibold text-foreground">{t('errorTitle')}</h1>
          <p className="text-sm text-muted-foreground" data-testid="billing-return-error">
            {detail ?? t('unknownError')}
          </p>
        </>
      ) : null}

      {paymentId && workspaceId && phase !== 'succeeded' ? (
        <Button
          type="button"
          variant="outline"
          disabled={checking}
          onClick={() => void onCheckPayment()}
          data-testid="billing-return-check"
        >
          {checking ? t('checking') : t('check')}
        </Button>
      ) : null}

      {tariffsHref ? (
        <Button asChild data-testid="billing-return-back">
          <Link href={tariffsHref}>{t('back')}</Link>
        </Button>
      ) : null}
    </div>
  );
}
