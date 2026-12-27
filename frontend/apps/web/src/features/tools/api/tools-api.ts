import type {
  VkToolsAlbumList,
  VkToolsAuditResponse,
  VkToolsDeleteRequest,
  VkToolsGroupExport,
  VkToolsJob,
  VkToolsJobList,
  VkToolsPreviewResponse,
  VkToolsResolveResponse,
  VkToolsScanFilters,
} from '@posts/api-client';

import { getAccessToken, getApiBaseUrl, getApiClient, unwrapApi } from '@/shared/api-client';
import { toApiProblemError } from '@/shared/lib/errors';

export async function resolveVkId(workspaceId: string, query: string): Promise<VkToolsResolveResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/resolve', {
      params: { path: { workspaceId } },
      body: { query },
    }),
  );
}

export async function listVkToolJobs(workspaceId: string): Promise<VkToolsJobList> {
  const client = getApiClient();
  return unwrapApi(
    await client.GET('/api/v1/workspaces/{workspaceId}/tools/vk/jobs', {
      params: { path: { workspaceId } },
    }),
  );
}

export async function getVkToolJob(workspaceId: string, jobId: string): Promise<VkToolsJob> {
  const client = getApiClient();
  return unwrapApi(
    await client.GET('/api/v1/workspaces/{workspaceId}/tools/vk/jobs/{jobId}', {
      params: { path: { workspaceId, jobId } },
    }),
  );
}

export async function cancelVkToolJob(workspaceId: string, jobId: string): Promise<VkToolsJob> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/jobs/{jobId}/cancel', {
      params: { path: { workspaceId, jobId } },
    }),
  );
}

export async function resumeVkToolJob(workspaceId: string, jobId: string): Promise<VkToolsJob> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/tools/vk/jobs/{jobId}/resume', {
      params: { path: { workspaceId, jobId } },
    }),
  );
}

export async function exportVkGroups(workspaceId: string): Promise<VkToolsGroupExport> {
  const client = getApiClient();
  return unwrapApi(
    await client.GET('/api/v1/workspaces/{workspaceId}/tools/vk/groups-export', {
      params: { path: { workspaceId } },
    }),
  );
}

export type VkGroupsExportFormat = 'csv' | 'xlsx';

export type VkGroupsExportFile = {
  blob: Blob;
  filename: string;
  contentType: string;
};

export async function downloadVkGroupsExport(
  workspaceId: string,
  format: VkGroupsExportFormat,
): Promise<VkGroupsExportFile> {
  const url = new URL(
    `${getApiBaseUrl()}/api/v1/workspaces/${workspaceId}/tools/vk/groups-export/file`,
  );
  url.searchParams.set('format', format);
  const headers = new Headers({
    Accept:
      format === 'xlsx'
        ? 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
        : 'text/csv',
  });
  const token = getAccessToken();
  if (token) {
    headers.set('Authorization', `Bearer ${token}`);
  }
  const response = await fetch(url.toString(), {
    method: 'GET',
    headers,
    credentials: 'include',
  });
  if (!response.ok) {
    let problem: unknown = { title: response.statusText };
    try {
      problem = await response.json();
    } catch {
      // ignore non-JSON error bodies
    }
    throw toApiProblemError(problem, response.status);
  }
  const disposition = response.headers.get('Content-Disposition') ?? '';
  const match = disposition.match(/filename="?([^"]+)"?/i);
  const filename = match?.[1] ?? `vk-groups.${format}`;
  const contentType =
    response.headers.get('Content-Type') ??
    (format === 'xlsx'
      ? 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
      : 'text/csv; charset=utf-8');
  return { blob: await response.blob(), filename, contentType };
}

export async function previewWall(channelId: string, filters: VkToolsScanFilters): Promise<VkToolsPreviewResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/channels/{channelId}/tools/vk/wall/preview', {
      params: { path: { channelId } },
      body: filters,
    }),
  );
}

export async function deleteWall(channelId: string, body: VkToolsDeleteRequest): Promise<VkToolsJob> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/channels/{channelId}/tools/vk/wall/delete', {
      params: { path: { channelId } },
      body,
    }),
  );
}

export async function listPhotoAlbums(channelId: string): Promise<VkToolsAlbumList> {
  const client = getApiClient();
  return unwrapApi(
    await client.GET('/api/v1/channels/{channelId}/tools/vk/photo-albums', {
      params: { path: { channelId } },
    }),
  );
}

export async function previewPhotos(channelId: string, filters: VkToolsScanFilters): Promise<VkToolsPreviewResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/channels/{channelId}/tools/vk/photos/preview', {
      params: { path: { channelId } },
      body: filters,
    }),
  );
}

export async function deletePhotos(channelId: string, body: VkToolsDeleteRequest): Promise<VkToolsJob> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/channels/{channelId}/tools/vk/photos/delete', {
      params: { path: { channelId } },
      body,
    }),
  );
}

export async function previewVideos(channelId: string, filters: VkToolsScanFilters): Promise<VkToolsPreviewResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/channels/{channelId}/tools/vk/videos/preview', {
      params: { path: { channelId } },
      body: filters,
    }),
  );
}

export async function deleteVideos(channelId: string, body: VkToolsDeleteRequest): Promise<VkToolsJob> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/channels/{channelId}/tools/vk/videos/delete', {
      params: { path: { channelId } },
      body,
    }),
  );
}

export async function previewMembers(channelId: string, filters: VkToolsScanFilters): Promise<VkToolsPreviewResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/channels/{channelId}/tools/vk/members/preview', {
      params: { path: { channelId } },
      body: filters,
    }),
  );
}

export async function cleanupMembers(channelId: string, body: VkToolsDeleteRequest): Promise<VkToolsJob> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/channels/{channelId}/tools/vk/members/cleanup', {
      params: { path: { channelId } },
      body,
    }),
  );
}

export async function auditCommunity(channelId: string): Promise<VkToolsAuditResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.GET('/api/v1/channels/{channelId}/tools/vk/audit', {
      params: { path: { channelId } },
    }),
  );
}
