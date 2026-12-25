import { apiFetch } from '@/shared/api-client';
import { AppError } from '@/shared/lib/errors';

import type { VkBotConfig, VkBotEventLog, VkBotType } from '../model/types';

async function readJson<T>(response: Response): Promise<T> {
  if (!response.ok) {
    let detail = 'Не удалось выполнить запрос';
    try {
      const body = (await response.json()) as { detail?: string };
      if (body.detail) detail = body.detail;
    } catch {
      // keep default
    }
    throw new AppError(detail, { code: 'request_failed', status: response.status });
  }
  if (response.status === 204) {
    return undefined as T;
  }
  return (await response.json()) as T;
}

export async function listBotTypes(): Promise<VkBotType[]> {
  const data = await readJson<{ items: VkBotType[] }>(await apiFetch('/api/v1/bots/types'));
  return data.items ?? [];
}

export async function listBotConfigs(workspaceId: string): Promise<VkBotConfig[]> {
  const data = await readJson<{ items: VkBotConfig[] }>(
    await apiFetch(`/api/v1/bots/configs?workspaceId=${encodeURIComponent(workspaceId)}`),
  );
  return data.items ?? [];
}

export async function createBotConfig(body: {
  workspaceId: string;
  channelId: string;
  botType: string;
  enabled?: boolean;
  config?: Record<string, unknown>;
  communityToken?: string;
}): Promise<VkBotConfig> {
  return readJson<VkBotConfig>(
    await apiFetch('/api/v1/bots/configs', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
    }),
  );
}

export async function patchBotConfig(
  id: string,
  body: { enabled?: boolean; config?: Record<string, unknown>; communityToken?: string },
): Promise<VkBotConfig> {
  return readJson<VkBotConfig>(
    await apiFetch(`/api/v1/bots/configs/${id}`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
    }),
  );
}

export async function deleteBotConfig(id: string): Promise<void> {
  await readJson<void>(
    await apiFetch(`/api/v1/bots/configs/${id}`, {
      method: 'DELETE',
    }),
  );
}

export async function listBotLogs(id: string): Promise<VkBotEventLog[]> {
  const data = await readJson<{ items: VkBotEventLog[] }>(await apiFetch(`/api/v1/bots/configs/${id}/logs`));
  return data.items ?? [];
}
