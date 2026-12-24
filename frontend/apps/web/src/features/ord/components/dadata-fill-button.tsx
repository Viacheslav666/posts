'use client';

import type { OrdDadataPartyLookupResponse } from '@posts/api-client';
import { Button } from '@posts/ui';
import { useTranslations } from 'next-intl';
import { useState } from 'react';

import { isValidInn, normalizeInn } from '@/shared/lib/inn';

import { useOrdDadataLookup } from '../hooks/use-ord-queries';

type DadataFillButtonProps = {
  workspaceId: string;
  inn: string;
  testId?: string;
  onFound: (party: OrdDadataPartyLookupResponse) => void;
};

export function DadataFillButton({
  workspaceId,
  inn,
  testId = 'ord-dadata-fill',
  onFound,
}: DadataFillButtonProps) {
  const t = useTranslations('ord.dadata');
  const lookup = useOrdDadataLookup(workspaceId);
  const [hint, setHint] = useState<string | undefined>();

  const onClick = async () => {
    setHint(undefined);
    const digits = normalizeInn(inn);
    if (!isValidInn(digits)) {
      setHint(t('innInvalid'));
      return;
    }
    try {
      const result = await lookup.mutateAsync(digits);
      if (!result.available) {
        setHint(t('unavailable'));
        return;
      }
      if (!result.found) {
        setHint(t('notFound'));
        return;
      }
      onFound(result);
      setHint(t('filled'));
    } catch {
      setHint(t('unavailable'));
    }
  };

  return (
    <div className="space-y-1">
      <Button
        type="button"
        variant="outline"
        size="sm"
        disabled={lookup.isPending}
        data-testid={testId}
        onClick={() => void onClick()}
      >
        {lookup.isPending ? t('loading') : t('fill')}
      </Button>
      {hint ? (
        <p className="text-xs text-muted-foreground" data-testid={`${testId}-hint`}>
          {hint}
        </p>
      ) : null}
    </div>
  );
}
