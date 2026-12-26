export const VK_TOOL_LIMITS = {
  wall: 1000,
  photos: 1000,
  videos: 200,
  members: 500,
  links: 1000,
} as const;

export type VkToolLimitKind = keyof typeof VK_TOOL_LIMITS;

export function vkLimitHint(max: number): string {
  return `Максимум ${max} за один запуск. Защита от капчи и лимитов VK.`;
}

export function clampLimitInput(value: string, max: number): string {
  if (!value.trim()) return value;
  const parsed = Number(value);
  if (!Number.isFinite(parsed)) return value;
  if (parsed > max) return String(max);
  if (parsed < 1) return '1';
  return value;
}

export function parseLimit(value: string, max: number): number | undefined {
  if (!value.trim()) return undefined;
  const parsed = Number(value);
  if (!Number.isFinite(parsed)) return undefined;
  return Math.min(max, Math.max(1, Math.trunc(parsed)));
}
