import type {
  VkToolsAlbumList,
  VkToolsAuditResponse,
  VkToolsDeleteRequest,
  VkToolsGroupExport,
  VkToolsJob,
  VkToolsPreviewResponse,
  VkToolsResolveResponse,
  VkToolsScanFilters,
} from '@posts/api-client';
import { http, HttpResponse, type HttpHandler } from 'msw';

import { can, type PermissionAction } from '@/shared/lib/permissions';

import { getChannel, listChannels } from './channel-store';
import { isKnownWorkspace, isMemberOfWorkspace, PERSONAL_WORKSPACE_ID } from './workspace-store';

const jobs = new Map<string, VkToolsJob>();
let seq = 1;

function problem(status: number, code: string, detail: string, title = 'Error') {
  return HttpResponse.json({ type: 'about:blank', title, status, detail, code }, { status });
}

function requireBearer(request: Request) {
  const auth = request.headers.get('Authorization');
  if (!auth?.startsWith('Bearer ')) {
    return problem(401, 'unauthorized', 'Missing or invalid access token', 'Unauthorized');
  }
  return null;
}

function roleFromAccessToken(request: Request) {
  const token = (request.headers.get('Authorization') ?? '').replace(/^Bearer\s+/i, '');
  if (token.includes('viewer')) return 'viewer' as const;
  if (token.includes('author')) return 'author' as const;
  if (token.includes('editor')) return 'editor' as const;
  if (token.includes('admin')) return 'admin' as const;
  return 'owner' as const;
}

function requirePermission(request: Request, action: PermissionAction) {
  const unauthorized = requireBearer(request);
  if (unauthorized) return unauthorized;
  if (!can(roleFromAccessToken(request), action)) {
    return problem(403, 'insufficient_permissions', `Role cannot perform ${action}`, 'Forbidden');
  }
  return null;
}

function requireWorkspace(request: Request, workspaceId: string) {
  const unauthorized = requireBearer(request);
  if (unauthorized) return unauthorized;
  if (!isKnownWorkspace(workspaceId) || !isMemberOfWorkspace(workspaceId)) {
    return problem(404, 'not_found', 'Workspace not found', 'Not found');
  }
  return null;
}

function exportGroupItems(workspaceId: string): NonNullable<VkToolsGroupExport['items']> {
  return listChannels(workspaceId, { network: 'vk' }).map((channel, index) => ({
    id: channel.id,
    name: channel.title,
    screenName: channel.username,
    url: `https://vk.com/${channel.username ?? channel.id}`,
    source: 'connected',
    membersCount: 1000 + index * 25,
  }));
}

function csvGroupsExport(items: NonNullable<VkToolsGroupExport['items']>): string {
  const header = 'ID группы;Наименование группы;Ссылка на группу;Количество подписчиков';
  const rows = items.map((item) =>
    [item.id, item.name, item.url, item.membersCount ?? '']
      .map((value) => {
        const text = String(value ?? '');
        return /[;"\n]/.test(text) ? `"${text.replaceAll('"', '""')}"` : text;
      })
      .join(';'),
  );
  return `\uFEFF${[header, ...rows].join('\n')}`;
}

function xlsxGroupsExport(items: NonNullable<VkToolsGroupExport['items']>): Uint8Array {
  const encoder = new TextEncoder();
  return encoder.encode(`PK\u0003\u0004xlsx-groups-${items.length}`);
}

function preview(count: number, title: string): VkToolsPreviewResponse {
  return {
    matchedCount: count,
    scannedCount: count + 2,
    sample: Array.from({ length: Math.min(count, 5) }, (_, index) => ({
      id: String(index + 1),
      title: `${title} ${index + 1}`,
      date: '2026-12-01T10:00:00Z',
    })),
  };
}

function startJob(workspaceId: string, channelId: string, tool: string, body: VkToolsDeleteRequest): VkToolsJob | Response {
  if (!body.confirm) {
    return problem(400, 'validation_failed', 'Подтвердите удаление перед запуском');
  }
  const matched = 3;
  if (body.confirmCount !== matched) {
    return problem(409, 'conflict', 'Число совпадений изменилось. Обновите предпросмотр и подтвердите снова.');
  }
  const id = `019a0000-tool-7000-8000-${String(seq++).padStart(12, '0')}`;
  const job: VkToolsJob = {
    id,
    workspaceId,
    channelId,
    tool,
    status: 'running',
    filters: (body.filters ?? {}) as VkToolsJob['filters'],
    matchedCount: matched,
    processedCount: 1,
    deletedCount: 1,
    failedCount: 0,
    cancelRequested: false,
    createdAt: new Date().toISOString(),
    startedAt: new Date().toISOString(),
  };
  jobs.set(id, job);
  return job;
}

export function resetVkToolsStore() {
  jobs.clear();
  seq = 1;
}

export const vkToolsHandlers: HttpHandler[] = [
  http.post('/api/v1/workspaces/:workspaceId/tools/vk/resolve', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.view') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    const body = (await request.json()) as { query?: string };
    const query = body.query?.trim() ?? '';
    if (!query) return problem(400, 'validation_failed', 'Укажите ссылку, имя или id');
    const isGroup = query.includes('club') || query.includes('public') || query.includes('posts_news');
    const isEvent = query.includes('event');
    const type = isEvent ? 'event' : query.includes('public') ? 'page' : isGroup ? 'group' : 'user';
    const id = type === 'user' ? 1 : 123456;
    const screenName =
      type === 'user'
        ? query.replace(/^@/, '').replace(/^https?:\/\/vk\.(?:com|ru)\//, '') || 'durov'
        : 'posts_news';
    const originalUrl =
      type === 'user'
        ? `https://vk.ru/id${id}`
        : type === 'page'
          ? `https://vk.ru/public${id}`
          : type === 'event'
            ? `https://vk.ru/event${id}`
            : `https://vk.ru/club${id}`;
    const response: VkToolsResolveResponse = {
      query,
      type,
      id,
      ownerId: type === 'user' ? id : -id,
      name: type === 'user' ? 'Павел Дуров' : 'Posts новости',
      screenName,
      avatarUrl: 'https://sun.vk.example/a.jpg',
      url: `https://vk.ru/${screenName}`,
      originalUrl,
    };
    return HttpResponse.json(response);
  }),

  http.get('/api/v1/workspaces/:workspaceId/tools/vk/jobs', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.view') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    const items = [...jobs.values()].filter((job) => job.workspaceId === String(params.workspaceId));
    return HttpResponse.json({ items });
  }),

  http.get('/api/v1/workspaces/:workspaceId/tools/vk/jobs/:jobId', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.view') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    const job = jobs.get(String(params.jobId));
    if (!job) return problem(404, 'not_found', 'Job not found');
    if (job.status === 'running' && (job.processedCount ?? 0) < (job.matchedCount ?? 0)) {
      job.processedCount = job.matchedCount;
      job.deletedCount = job.matchedCount;
      job.status = 'succeeded';
      job.finishedAt = new Date().toISOString();
    }
    return HttpResponse.json(job);
  }),

  http.post('/api/v1/workspaces/:workspaceId/tools/vk/jobs/:jobId/cancel', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    const job = jobs.get(String(params.jobId));
    if (!job) return problem(404, 'not_found', 'Job not found');
    job.cancelRequested = true;
    job.status = 'cancelled';
    job.finishedAt = new Date().toISOString();
    return HttpResponse.json(job);
  }),

  http.post('/api/v1/workspaces/:workspaceId/tools/vk/jobs/:jobId/resume', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    const job = jobs.get(String(params.jobId));
    if (!job) return problem(404, 'not_found', 'Job not found');
    job.status = 'queued';
    return HttpResponse.json(job);
  }),

  http.get('/api/v1/workspaces/:workspaceId/tools/vk/groups-export', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.view') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    return HttpResponse.json({ items: exportGroupItems(String(params.workspaceId)) });
  }),

  http.get('/api/v1/workspaces/:workspaceId/tools/vk/groups-export/file', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.view') ?? requireWorkspace(request, String(params.workspaceId));
    if (denied) return denied;
    const format = new URL(request.url).searchParams.get('format') === 'xlsx' ? 'xlsx' : 'csv';
    const items = exportGroupItems(String(params.workspaceId));
    if (format === 'xlsx') {
      const xlsx = xlsxGroupsExport(items);
      return new HttpResponse(xlsx.buffer as ArrayBuffer, {
        status: 200,
        headers: {
          'Content-Type': 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
          'Content-Disposition': 'attachment; filename="vk-groups.xlsx"',
        },
      });
    }
    return new HttpResponse(csvGroupsExport(items), {
      status: 200,
      headers: {
        'Content-Type': 'text/csv; charset=utf-8',
        'Content-Disposition': 'attachment; filename="vk-groups.csv"',
      },
    });
  }),

  http.post('/api/v1/channels/:channelId/tools/vk/wall/preview', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.view');
    if (denied) return denied;
    if (!getChannel(String(params.channelId))) return problem(404, 'not_found', 'Channel not found');
    await request.json().catch(() => ({} as VkToolsScanFilters));
    return HttpResponse.json(preview(3, 'Пост'));
  }),

  http.post('/api/v1/channels/:channelId/tools/vk/wall/delete', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage');
    if (denied) return denied;
    const channel = getChannel(String(params.channelId));
    if (!channel) return problem(404, 'not_found', 'Channel not found');
    const body = (await request.json()) as VkToolsDeleteRequest;
    const job = startJob(channel.workspaceId ?? PERSONAL_WORKSPACE_ID, String(params.channelId), 'wall_delete', body);
    return job instanceof Response ? job : HttpResponse.json(job);
  }),

  http.get('/api/v1/channels/:channelId/tools/vk/photo-albums', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.view');
    if (denied) return denied;
    if (!getChannel(String(params.channelId))) return problem(404, 'not_found', 'Channel not found');
    const albums: VkToolsAlbumList = {
      items: [
        { id: 'wall', title: 'Фотографии со стены', size: 12 },
        { id: 'profile', title: 'Фотографии профиля', size: 4 },
        { id: '100', title: 'Обложка', size: 8 },
      ],
    };
    return HttpResponse.json(albums);
  }),

  http.post('/api/v1/channels/:channelId/tools/vk/photos/preview', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.view');
    if (denied) return denied;
    if (!getChannel(String(params.channelId))) return problem(404, 'not_found', 'Channel not found');
    return HttpResponse.json(preview(3, 'Фото'));
  }),

  http.post('/api/v1/channels/:channelId/tools/vk/photos/delete', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage');
    if (denied) return denied;
    const channel = getChannel(String(params.channelId));
    if (!channel) return problem(404, 'not_found', 'Channel not found');
    const body = (await request.json()) as VkToolsDeleteRequest;
    const job = startJob(channel.workspaceId ?? PERSONAL_WORKSPACE_ID, String(params.channelId), 'photos_delete', body);
    return job instanceof Response ? job : HttpResponse.json(job);
  }),

  http.post('/api/v1/channels/:channelId/tools/vk/videos/preview', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.view');
    if (denied) return denied;
    if (!getChannel(String(params.channelId))) return problem(404, 'not_found', 'Channel not found');
    return HttpResponse.json(preview(3, 'Видео'));
  }),

  http.post('/api/v1/channels/:channelId/tools/vk/videos/delete', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage');
    if (denied) return denied;
    const channel = getChannel(String(params.channelId));
    if (!channel) return problem(404, 'not_found', 'Channel not found');
    const body = (await request.json()) as VkToolsDeleteRequest;
    const job = startJob(channel.workspaceId ?? PERSONAL_WORKSPACE_ID, String(params.channelId), 'videos_delete', body);
    return job instanceof Response ? job : HttpResponse.json(job);
  }),

  http.post('/api/v1/channels/:channelId/tools/vk/members/preview', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.view');
    if (denied) return denied;
    if (!getChannel(String(params.channelId))) return problem(404, 'not_found', 'Channel not found');
    return HttpResponse.json(preview(3, 'Участник'));
  }),

  http.post('/api/v1/channels/:channelId/tools/vk/members/cleanup', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage');
    if (denied) return denied;
    const channel = getChannel(String(params.channelId));
    if (!channel) return problem(404, 'not_found', 'Channel not found');
    const body = (await request.json()) as VkToolsDeleteRequest;
    const job = startJob(channel.workspaceId ?? PERSONAL_WORKSPACE_ID, String(params.channelId), 'members_cleanup', body);
    return job instanceof Response ? job : HttpResponse.json(job);
  }),

  http.get('/api/v1/channels/:channelId/tools/vk/audit', ({ request, params }) => {
    const denied = requirePermission(request, 'channels.view');
    if (denied) return denied;
    const channel = getChannel(String(params.channelId));
    if (!channel) return problem(404, 'not_found', 'Channel not found');
    const audit: VkToolsAuditResponse = {
      channelId: channel.id,
      title: channel.title,
      screenName: channel.username,
      ownerId: -123456,
      membersCount: 1200,
      wallCount: 84,
      photoCount: 40,
      videoCount: 6,
      verified: false,
      description: 'Демо сообщество',
      notes: ['Проверка выполнена токеном подключённого аккаунта VK.'],
    };
    return HttpResponse.json(audit);
  }),
];
