import type {
  WallAuditActionResponse,
  WallAuditChannelIdsRequest,
  WallAuditConfirmRequest,
  WallAuditCurrentResponse,
  WallAuditFindingIdsRequest,
  WallAuditFindingList,
  WallAuditGroupList,
  WallAuditJob,
  WallAuditStartRequest,
} from '@posts/api-client';

import { getApiClient, unwrapApi } from '@/shared/api-client';

export async function getWallAudit(workspaceId: string): Promise<WallAuditCurrentResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.GET('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit', {
      params: { path: { workspaceId } },
    }),
  );
}

export async function startWallAudit(workspaceId: string, body: WallAuditStartRequest): Promise<WallAuditJob> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/start', {
      params: { path: { workspaceId } },
      body,
    }),
  );
}

export async function saveWallAuditSettings(workspaceId: string, body: WallAuditStartRequest): Promise<WallAuditJob> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/settings', {
      params: { path: { workspaceId } },
      body,
    }),
  );
}

export async function pauseWallAudit(workspaceId: string): Promise<WallAuditJob> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/pause', {
      params: { path: { workspaceId } },
    }),
  );
}

export async function resumeWallAudit(workspaceId: string): Promise<WallAuditJob> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/resume', {
      params: { path: { workspaceId } },
    }),
  );
}

export async function stopWallAudit(workspaceId: string): Promise<WallAuditJob> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/stop', {
      params: { path: { workspaceId } },
    }),
  );
}

export async function resetWallAudit(workspaceId: string): Promise<WallAuditJob> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/reset', {
      params: { path: { workspaceId } },
    }),
  );
}

export async function listWallAuditGroups(
  workspaceId: string,
  query: { q?: string; status?: string; limit?: number; offset?: number },
): Promise<WallAuditGroupList> {
  const client = getApiClient();
  return unwrapApi(
    await client.GET('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/groups', {
      params: { path: { workspaceId }, query },
    }),
  );
}

export async function excludeWallAuditGroups(
  workspaceId: string,
  body: WallAuditChannelIdsRequest,
): Promise<WallAuditGroupList> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/groups/exclude', {
      params: { path: { workspaceId } },
      body,
    }),
  );
}

export async function includeWallAuditGroups(
  workspaceId: string,
  body: WallAuditChannelIdsRequest,
): Promise<WallAuditGroupList> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/groups/include', {
      params: { path: { workspaceId } },
      body,
    }),
  );
}

export async function resetWallAuditGroupProgress(
  workspaceId: string,
  body: WallAuditConfirmRequest,
): Promise<WallAuditActionResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/groups/reset-progress', {
      params: { path: { workspaceId } },
      body,
    }),
  );
}

export async function clearWallAuditFindings(workspaceId: string): Promise<WallAuditActionResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings/clear', {
      params: { path: { workspaceId } },
    }),
  );
}

export async function clearWallAuditResults(
  workspaceId: string,
  body: WallAuditConfirmRequest,
): Promise<WallAuditActionResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings/clear-results', {
      params: { path: { workspaceId } },
      body,
    }),
  );
}

export async function listWallAuditFindings(
  workspaceId: string,
  query: { month?: string; sort?: string; status?: string; limit?: number; offset?: number },
): Promise<WallAuditFindingList> {
  const client = getApiClient();
  return unwrapApi(
    await client.GET('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings', {
      params: { path: { workspaceId }, query },
    }),
  );
}

export async function hideWallAuditFindings(
  workspaceId: string,
  body: WallAuditFindingIdsRequest,
): Promise<WallAuditActionResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings/hide', {
      params: { path: { workspaceId } },
      body,
    }),
  );
}

export async function deleteWallAuditFindings(
  workspaceId: string,
  body: WallAuditFindingIdsRequest,
): Promise<WallAuditActionResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings/delete', {
      params: { path: { workspaceId } },
      body,
    }),
  );
}

export async function hideDeletedWallAuditFindings(workspaceId: string): Promise<WallAuditActionResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings/hide-deleted', {
      params: { path: { workspaceId } },
    }),
  );
}

export async function stopWallAuditDeletions(workspaceId: string): Promise<WallAuditActionResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/wall-audit/findings/stop-deletions', {
      params: { path: { workspaceId } },
    }),
  );
}
