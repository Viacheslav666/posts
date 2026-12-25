'use client';

import { Button } from '@posts/ui';
import { Loader2, Undo2 } from 'lucide-react';
import { useTranslations } from 'next-intl';
import { useState } from 'react';

import { rewritePostText } from '../api/posts-api';

export const REWRITE_TONES = ['neutral', 'friendly', 'formal', 'selling'] as const;
export type RewriteTone = (typeof REWRITE_TONES)[number];

type PostRewriteControlsProps = {
  workspaceId: string;
  text: string;
  disabled?: boolean;
  onRewritten: (text: string) => void;
  onUndo: () => void;
  canUndo: boolean;
};

export function PostRewriteControls({
  workspaceId,
  text,
  disabled = false,
  onRewritten,
  onUndo,
  canUndo,
}: PostRewriteControlsProps) {
  const t = useTranslations('editor.rewrite');
  const [tone, setTone] = useState<RewriteTone>('neutral');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const runRewrite = async () => {
    const source = text.trim();
    if (!source || loading) return;
    setLoading(true);
    setError(null);
    try {
      const result = await rewritePostText({
        workspaceId,
        text: source,
        tone,
      });
      onRewritten(result.text ?? source);
    } catch (err) {
      setError(err instanceof Error ? err.message : t('error'));
    } finally {
      setLoading(false);
    }
  };

  return (
    <div
      className="flex flex-wrap items-center justify-end gap-1"
      data-testid="post-rewrite-controls"
    >
      <label className="sr-only" htmlFor="post-rewrite-tone">
        {t('tone')}
      </label>
      <select
        id="post-rewrite-tone"
        className="h-8 rounded-md border border-input bg-background px-2 text-xs"
        value={tone}
        aria-label={t('tone')}
        data-testid="post-rewrite-tone"
        disabled={disabled || loading}
        onChange={(event) => setTone(event.target.value as RewriteTone)}
      >
        {REWRITE_TONES.map((id) => (
          <option key={id} value={id}>
            {t(`tones.${id}`)}
          </option>
        ))}
      </select>
      <Button
        type="button"
        size="sm"
        variant="outline"
        className="h-8"
        disabled={disabled || loading || !text.trim()}
        data-testid="post-rewrite-button"
        onClick={() => void runRewrite()}
      >
        {loading ? <Loader2 className="mr-1 h-3.5 w-3.5 animate-spin" aria-hidden /> : null}
        {loading ? t('loading') : t('button')}
      </Button>
      {canUndo ? (
        <Button
          type="button"
          size="sm"
          variant="ghost"
          className="h-8"
          data-testid="post-rewrite-undo"
          onClick={onUndo}
        >
          <Undo2 className="mr-1 h-3.5 w-3.5" aria-hidden />
          {t('undo')}
        </Button>
      ) : null}
      {error ? (
        <p className="w-full text-right text-xs text-destructive" role="alert" data-testid="post-rewrite-error">
          {error}
        </p>
      ) : null}
    </div>
  );
}
