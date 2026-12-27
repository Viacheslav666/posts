export type PostsSort = 'scheduledAt_asc' | 'scheduledAt_desc' | 'title_asc' | 'updatedAt_desc';

export type PostsFiltersState = {
  status?: string;
  channelId?: string;
  projectId?: string;
  network?: string;
  authorId?: string;
  contentKind?: 'post' | 'story';
  from?: string;
  to?: string;
  q?: string;
  sort: PostsSort;
};

export function defaultPostsFilters(): PostsFiltersState {
  return { sort: 'scheduledAt_desc' };
}

export function postsFiltersFromSearchParams(params: URLSearchParams): PostsFiltersState {
  const base = defaultPostsFilters();
  const status = params.get('status') ?? undefined;
  const network = params.get('network') ?? undefined;
  const q = params.get('q') ?? undefined;
  const channelId = params.get('channelId') ?? undefined;
  const projectId = params.get('projectId') ?? undefined;
  const authorId = params.get('authorId') ?? undefined;
  const from = params.get('from') ?? undefined;
  const to = params.get('to') ?? undefined;
  const contentKind = params.get('contentKind');
  const sort = params.get('sort');
  return {
    ...base,
    ...(status ? { status } : {}),
    ...(network ? { network } : {}),
    ...(q ? { q } : {}),
    ...(channelId ? { channelId } : {}),
    ...(projectId ? { projectId } : {}),
    ...(authorId ? { authorId } : {}),
    ...(from ? { from } : {}),
    ...(to ? { to } : {}),
    ...(contentKind === 'post' || contentKind === 'story' ? { contentKind } : {}),
    ...(sort === 'scheduledAt_asc' ||
    sort === 'scheduledAt_desc' ||
    sort === 'title_asc' ||
    sort === 'updatedAt_desc'
      ? { sort }
      : {}),
  };
}

export function postsFiltersToSearchParams(filters: PostsFiltersState): URLSearchParams {
  const params = new URLSearchParams();
  if (filters.status) params.set('status', filters.status);
  if (filters.network) params.set('network', filters.network);
  if (filters.q?.trim()) params.set('q', filters.q.trim());
  if (filters.channelId) params.set('channelId', filters.channelId);
  if (filters.projectId) params.set('projectId', filters.projectId);
  if (filters.authorId) params.set('authorId', filters.authorId);
  if (filters.from) params.set('from', filters.from);
  if (filters.to) params.set('to', filters.to);
  if (filters.contentKind) params.set('contentKind', filters.contentKind);
  if (filters.sort && filters.sort !== defaultPostsFilters().sort) params.set('sort', filters.sort);
  return params;
}

export function postsFiltersToQuery(filters: PostsFiltersState): Record<string, unknown> {
  const query: Record<string, unknown> = { sort: filters.sort };
  if (filters.status) query.status = filters.status;
  if (filters.channelId) query.channelId = filters.channelId;
  if (filters.projectId) query.projectId = filters.projectId;
  if (filters.network) query.network = filters.network;
  if (filters.authorId) query.authorId = filters.authorId;
  if (filters.contentKind) query.contentKind = filters.contentKind;
  if (filters.from) query.from = filters.from;
  if (filters.to) query.to = filters.to;
  if (filters.q?.trim()) query.q = filters.q.trim();
  return query;
}

export const POST_STATUS_OPTIONS = [
  'draft',
  'pending_approval',
  'approved',
  'scheduled',
  'publishing',
  'published',
  'partially_published',
  'failed',
  'paused',
  'archived',
  'deleted_from_network',
] as const;

export function filterScheduledTabDefault(): PostsFiltersState {
  return {
    sort: 'scheduledAt_asc',
    status: 'scheduled',
  };
}
