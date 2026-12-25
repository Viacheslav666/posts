import { apiFetch } from '@/shared/api-client';
import { toApiProblemError } from '@/shared/lib/errors';

export type AutopubModule = {
  type: string;
  title: string;
  description: string;
  icon: string;
  configSchema: Record<string, unknown>;
  exampleText: string;
  exampleAttachments: string[];
};

export type AutopubRule = {
  id: string;
  workspaceId: string;
  channelId: string;
  channelTitle: string;
  moduleType: string;
  enabled: boolean;
  scheduleType: string;
  scheduleTime: string | null;
  scheduleTimezone: string;
  intervalMinutes: number | null;
  config: Record<string, unknown>;
  nextRunAt: string | null;
  lastRunAt: string | null;
  lastStatus: string | null;
  lastError: string | null;
  createdAt: string;
  updatedAt: string;
};

export type AutopubPreview = {
  text: string;
  attachments: string[];
  poll?: { question?: string; answers?: string[] } | null;
};

async function api<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await apiFetch(path, {
    ...init,
    headers: {
      Accept: 'application/json',
      ...(init?.body ? { 'Content-Type': 'application/json' } : {}),
      ...(init?.headers ?? {}),
    },
  });
  if (response.status === 204) {
    return undefined as T;
  }
  const payload = await response.json().catch(() => null);
  if (!response.ok) {
    throw toApiProblemError(payload, response.status);
  }
  return payload as T;
}

export async function listAutopubModules(): Promise<AutopubModule[]> {
  const data = await api<{ items: AutopubModule[] }>('/api/v1/autopub/modules');
  return data.items ?? [];
}

export async function previewAutopubModule(
  type: string,
  body: { workspaceId: string; channelId?: string; config?: Record<string, unknown> },
): Promise<AutopubPreview> {
  return api<AutopubPreview>(`/api/v1/autopub/modules/${type}/preview`, {
    method: 'POST',
    body: JSON.stringify(body),
  });
}

export async function listAutopubRules(params: {
  workspaceId: string;
  moduleType?: string;
  channelId?: string;
}): Promise<AutopubRule[]> {
  const query = new URLSearchParams({ workspaceId: params.workspaceId });
  if (params.moduleType) query.set('moduleType', params.moduleType);
  if (params.channelId) query.set('channelId', params.channelId);
  const data = await api<{ items: AutopubRule[] }>(`/api/v1/autopub/rules?${query.toString()}`);
  return data.items ?? [];
}

export async function createAutopubRules(body: {
  workspaceId: string;
  channelIds: string[];
  moduleType: string;
  enabled?: boolean;
  scheduleType?: string;
  scheduleTime?: string;
  scheduleTimezone?: string;
  intervalMinutes?: number;
  config?: Record<string, unknown>;
}): Promise<AutopubRule[]> {
  const data = await api<{ items: AutopubRule[] }>('/api/v1/autopub/rules', {
    method: 'POST',
    body: JSON.stringify(body),
  });
  return data.items ?? [];
}

export async function patchAutopubRule(
  id: string,
  body: Partial<{
    enabled: boolean;
    scheduleType: string;
    scheduleTime: string;
    scheduleTimezone: string;
    intervalMinutes: number;
    config: Record<string, unknown>;
  }>,
): Promise<AutopubRule> {
  return api<AutopubRule>(`/api/v1/autopub/rules/${id}`, {
    method: 'PATCH',
    body: JSON.stringify(body),
  });
}

export async function deleteAutopubRule(id: string): Promise<void> {
  await api<void>(`/api/v1/autopub/rules/${id}`, { method: 'DELETE' });
}

export async function runAutopubRule(id: string): Promise<AutopubRule> {
  const data = await api<{ rule: AutopubRule }>(`/api/v1/autopub/rules/${id}/run`, { method: 'POST' });
  return data.rule;
}
