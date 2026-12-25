export const JOB_STATUS_LABELS: Record<string, string> = {
  queued: 'В очереди',
  running: 'Выполняется',
  paused_rate_limit: 'Пауза: лимит VK',
  paused_captcha: 'Пауза: капча VK',
  paused: 'Пауза',
  paused_daily_limit: 'Пауза: дневной лимит',
  succeeded: 'Готово',
  failed: 'Ошибка',
  cancelled: 'Отменено',
};

export const TOOL_LABELS: Record<string, string> = {
  wall_delete: 'Удаление постов',
  photos_delete: 'Удаление фотографий',
  videos_delete: 'Удаление видеозаписей',
  members_cleanup: 'Чистка участников',
};

export function jobStatusLabel(status: string | undefined): string {
  if (!status) return 'Неизвестно';
  return JOB_STATUS_LABELS[status] ?? 'Неизвестно';
}
