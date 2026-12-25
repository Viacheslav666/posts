'use client';

import type { VkToolsJob } from '@posts/api-client';
import { Button, Progress } from '@posts/ui';

import { jobStatusLabel, TOOL_LABELS } from '../model/status-labels';

type JobProgressCardProps = {
  job: VkToolsJob;
  canManage: boolean;
  onCancel: () => void;
  onResume: () => void;
};

export function JobProgressCard({ job, canManage, onCancel, onResume }: JobProgressCardProps) {
  const matched = job.matchedCount ?? 0;
  const total = Math.max(matched, 1);
  const processed = job.processedCount ?? 0;
  const remaining = Math.max(matched - processed, 0);
  const percent = Math.min(100, Math.round((processed / total) * 100));
  const paused = job.status === 'paused_captcha' || job.status === 'paused_rate_limit';
  const active = job.status === 'queued' || job.status === 'running' || paused;

  return (
    <section className="space-y-3 rounded-lg border border-border p-4" data-testid="tools-job-card">
      <div className="flex items-start justify-between gap-3">
        <div>
          <p className="font-medium">{TOOL_LABELS[job.tool ?? ''] ?? 'Задача VK'}</p>
          <p className="text-sm text-muted-foreground" data-testid="tools-job-status">
            {jobStatusLabel(job.status)}
          </p>
        </div>
        <p className="text-sm text-muted-foreground">
          {processed} / {matched}
        </p>
      </div>
      <Progress value={percent} />
      <p className="text-sm text-muted-foreground" data-testid="tools-job-partial">
        Обработано: {processed}, удалено: {job.deletedCount ?? 0}, ошибок: {job.failedCount ?? 0}, осталось:{' '}
        {remaining}
      </p>
      {job.errorMessage ? (
        <p className="text-sm text-destructive" data-testid="tools-job-error">
          {job.errorMessage}
        </p>
      ) : null}
      {paused ? (
        <p className="text-sm text-muted-foreground" data-testid="tools-job-pause-hint">
          Задача остановлена, чтобы не усиливать капчу или лимит VK. Сделайте паузу и продолжите с указанным
          отступом или возобновите задачу.
        </p>
      ) : null}
      {canManage && active ? (
        <div className="flex gap-2">
          <Button type="button" variant="outline" data-testid="tools-job-cancel" onClick={onCancel}>
            Отменить
          </Button>
          {paused ? (
            <Button type="button" data-testid="tools-job-resume" onClick={onResume}>
              Возобновить
            </Button>
          ) : null}
        </div>
      ) : null}
    </section>
  );
}
