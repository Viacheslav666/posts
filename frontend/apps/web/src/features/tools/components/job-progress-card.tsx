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
  const total = Math.max(job.matchedCount ?? 0, 1);
  const processed = job.processedCount ?? 0;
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
          {processed} / {job.matchedCount ?? 0}
        </p>
      </div>
      <Progress value={percent} />
      {job.errorMessage ? (
        <p className="text-sm text-destructive" data-testid="tools-job-error">
          {job.errorMessage}
        </p>
      ) : null}
      {job.status === 'paused_captcha' ? (
        <p className="text-sm text-muted-foreground">
          VK запросил капчу. Задача остановлена, чтобы не рисковать блокировкой аккаунта. Решите капчу во
          ВКонтакте и возобновите задачу.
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
