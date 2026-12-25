import { apiFetch, getApiBaseUrl } from '@/shared/api-client';
import { toApiProblemError } from '@/shared/lib/errors';

import type { CoverConfig, CoverDocument, CoverTemplate } from '../model/types';

async function unwrap<T>(response: Response): Promise<T> {
  if (!response.ok) {
    const problem = await response.json().catch(() => ({ title: response.statusText }));
    throw toApiProblemError(problem, response.status);
  }
  if (response.status === 204) {
    return undefined as T;
  }
  return (await response.json()) as T;
}

export async function listCovers(workspaceId: string): Promise<CoverConfig[]> {
  const data = await unwrap<{ items: CoverConfig[] }>(
    await apiFetch(`/api/v1/covers?workspaceId=${encodeURIComponent(workspaceId)}`),
  );
  return data.items ?? [];
}

export async function createCover(body: {
  workspaceId: string;
  channelId: string;
  name: string;
  enabled?: boolean;
  updateIntervalMinutes?: number;
  backgroundUrl?: string | null;
  widgets?: CoverDocument;
}): Promise<CoverConfig> {
  return unwrap<CoverConfig>(
    await apiFetch('/api/v1/covers', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
    }),
  );
}

export async function patchCover(
  id: string,
  body: Partial<{
    channelId: string;
    name: string;
    enabled: boolean;
    updateIntervalMinutes: number;
    backgroundUrl: string | null;
    widgets: CoverDocument;
  }>,
): Promise<CoverConfig> {
  return unwrap<CoverConfig>(
    await apiFetch(`/api/v1/covers/${id}`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
    }),
  );
}

export async function deleteCover(id: string): Promise<void> {
  await unwrap<void>(await apiFetch(`/api/v1/covers/${id}`, { method: 'DELETE' }));
}

export async function previewCover(id: string): Promise<Blob> {
  const response = await apiFetch(`/api/v1/covers/${id}/preview`, { method: 'POST' });
  if (!response.ok) {
    const problem = await response.json().catch(() => ({ title: response.statusText }));
    throw toApiProblemError(problem, response.status);
  }
  return response.blob();
}

export async function publishCover(id: string): Promise<{ cover: CoverConfig; status: string }> {
  return unwrap(await apiFetch(`/api/v1/covers/${id}/publish`, { method: 'POST' }));
}

export async function listCoverTemplates(workspaceId: string): Promise<CoverTemplate[]> {
  const data = await unwrap<{ items: CoverTemplate[] }>(
    await apiFetch(`/api/v1/covers/templates?workspaceId=${encodeURIComponent(workspaceId)}`),
  );
  return data.items ?? [];
}

export function coverPreviewUrl(id: string): string {
  return `${getApiBaseUrl()}/api/v1/covers/${id}/preview`;
}
