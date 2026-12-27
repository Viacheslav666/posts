import type {
  CommunityChatHistory,
  CommunityChatMessage,
  CommunityConversation,
  CommunityConversationList,
  CommunityMessageConnection,
  CommunityMessageConnectionList,
  ProblemDetail,
} from '@posts/api-client';
import { http, HttpResponse, type HttpHandler } from 'msw';

import { can, type WorkspaceRole } from '@/shared/lib/permissions';
import { INSUFFICIENT_PERMISSIONS_CODE } from '@/shared/lib/errors';

import { PERSONAL_WORKSPACE_ID } from './workspace-store';

export const COMMUNITY_CONNECTION_ID = '019a0000-cmsg-7000-8000-000000000001';

type StoreConversation = CommunityConversation & { messages: CommunityChatMessage[] };

const now = Date.now();

function seedConversations(): StoreConversation[] {
  return [
    {
      peerId: 42,
      title: 'Анна Иванова',
      avatarUrl: 'https://example.test/anna.png',
      lastMessage: 'Здравствуйте, подскажите по заказу',
      lastMessageAt: new Date(now - 120_000).toISOString(),
      unreadCount: 1,
      messages: [
        {
          id: 1,
          peerId: 42,
          fromId: 42,
          outgoing: false,
          text: 'Здравствуйте, подскажите по заказу',
          sentAt: new Date(now - 120_000).toISOString(),
          senderName: 'Анна Иванова',
        },
      ],
    },
    {
      peerId: 43,
      title: 'Иван Петров',
      lastMessage: 'Спасибо, всё получила',
      lastMessageAt: new Date(now - 30_000).toISOString(),
      unreadCount: 0,
      messages: [
        {
          id: 2,
          peerId: 43,
          fromId: 43,
          outgoing: false,
          text: 'Спасибо, всё получила',
          sentAt: new Date(now - 30_000).toISOString(),
          senderName: 'Иван Петров',
        },
      ],
    },
  ];
}

const state: {
  connections: CommunityMessageConnection[];
  conversations: Record<string, StoreConversation[]>;
} = {
  connections: [],
  conversations: {},
};

export function resetCommunityMessagesStore() {
  state.connections = [];
  state.conversations = {};
}

export function seedCommunityMessagesStore() {
  state.connections = [
    {
      id: COMMUNITY_CONNECTION_ID,
      workspaceId: PERSONAL_WORKSPACE_ID,
      vkGroupId: 501,
      title: 'Сообщество Posts',
      screenName: 'posts_community',
      status: 'active',
      createdAt: new Date(now - 86_400_000).toISOString(),
      updatedAt: new Date(now - 86_400_000).toISOString(),
    },
  ];
  state.conversations[COMMUNITY_CONNECTION_ID] = seedConversations();
}

seedCommunityMessagesStore();

function problem(status: number, code: string, detail: string) {
  const body: ProblemDetail = {
    type: `https://posts.ru/problems/${code}`,
    title: code,
    status,
    detail,
    code,
    instance: '/api/v1/community-messages',
  };
  return HttpResponse.json(body, {
    status,
    headers: { 'Content-Type': 'application/problem+json' },
  });
}

function roleFromAuth(request: Request): WorkspaceRole {
  const auth = request.headers.get('Authorization') ?? '';
  const token = auth.replace(/^Bearer\s+/i, '');
  if (token.includes('viewer')) return 'viewer';
  if (token.includes('author')) return 'author';
  if (token.includes('editor')) return 'editor';
  if (token.includes('admin')) return 'admin';
  return 'owner';
}

function requirePermission(request: Request, action: Parameters<typeof can>[1]) {
  const auth = request.headers.get('Authorization');
  if (!auth?.startsWith('Bearer ')) {
    return problem(401, 'unauthorized', 'Missing bearer token');
  }
  const role = roleFromAuth(request);
  if (!can(role, action)) {
    return problem(403, INSUFFICIENT_PERMISSIONS_CODE, 'Insufficient permissions');
  }
  return null;
}

function listPayload(): CommunityMessageConnectionList {
  const unreadCount = Object.values(state.conversations)
    .flat()
    .reduce((sum, item) => sum + (item.unreadCount ?? 0), 0);
  return { items: state.connections, unreadCount };
}

function conversationList(connectionId: string, filter: string | null): CommunityConversationList {
  const items = (state.conversations[connectionId] ?? [])
    .filter((item) => (filter === 'unread' ? (item.unreadCount ?? 0) > 0 : true))
    .map(({ messages: _messages, ...rest }) => rest)
    .sort((left, right) => {
      const unreadDelta = Number((right.unreadCount ?? 0) > 0) - Number((left.unreadCount ?? 0) > 0);
      if (unreadDelta !== 0) {
        return unreadDelta;
      }
      return Date.parse(right.lastMessageAt ?? '') - Date.parse(left.lastMessageAt ?? '');
    });
  const unreadCount = (state.conversations[connectionId] ?? []).reduce(
    (sum, item) => sum + (item.unreadCount ?? 0),
    0,
  );
  return { items, unreadCount, totalCount: items.length };
}

export const communityMessagesHandlers: HttpHandler[] = [
  http.get('/api/v1/workspaces/:workspaceId/community-messages/communities', ({ request }) => {
    const denied = requirePermission(request, 'channels.view');
    if (denied) return denied;
    return HttpResponse.json(listPayload());
  }),

  http.post('/api/v1/workspaces/:workspaceId/community-messages/communities', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage');
    if (denied) return denied;
    const body = (await request.json()) as { accessToken?: string };
    if (!body.accessToken?.trim()) {
      return problem(400, 'validation_failed', 'Вставьте ключ сообщества');
    }
    if (body.accessToken.trim() === 'vk-access-admin') {
      return problem(400, 'invalid_token', 'Нужен ключ доступа сообщества VK с правом messages.');
    }
    const created: CommunityMessageConnection = {
      id: COMMUNITY_CONNECTION_ID,
      workspaceId: String(params.workspaceId),
      vkGroupId: 501,
      title: 'Сообщество Posts',
      screenName: 'posts_community',
      status: 'active',
      createdAt: new Date().toISOString(),
      updatedAt: new Date().toISOString(),
    };
    state.connections = [created];
    state.conversations[COMMUNITY_CONNECTION_ID] = seedConversations();
    return HttpResponse.json(created, { status: 201 });
  }),

  http.delete(
    '/api/v1/workspaces/:workspaceId/community-messages/communities/:connectionId',
    ({ request, params }) => {
      const denied = requirePermission(request, 'channels.manage');
      if (denied) return denied;
      state.connections = state.connections.filter((item) => item.id !== String(params.connectionId));
      delete state.conversations[String(params.connectionId)];
      return HttpResponse.json({ message: 'ok' });
    },
  ),

  http.post('/api/v1/workspaces/:workspaceId/community-messages/oauth/start', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage');
    if (denied) return denied;
    const body = (await request.json()) as { redirectUri?: string; vkGroupId?: number; vkGroupIds?: number[] };
    const groupIds = [...new Set([...(body.vkGroupIds ?? []), body.vkGroupId].filter((id): id is number => Boolean(id && id > 0)))];
    if (groupIds.length === 0) {
      return problem(400, 'validation_failed', 'Укажите ID сообщества VK для входа через OAuth');
    }
    if (groupIds.length > 15) {
      return problem(400, 'validation_failed', 'За один шаг OAuth можно подключить не больше 15 сообществ');
    }
    const fragment = groupIds
      .map((groupId) => `access_token_${groupId}=vk-community-messages${groupId === 501 ? '' : `-${groupId}`}&expires_in_${groupId}=0`)
      .join('&');
    const groupSuffix = `&group_ids=${groupIds.join(',')}`;
    return HttpResponse.json({
      authorizationUrl: `${body.redirectUri ?? `/app/${params.workspaceId}/messages/callback`}#${fragment}${groupSuffix}`,
      state: 'msw-state',
    });
  }),

  http.post('/api/v1/workspaces/:workspaceId/community-messages/oauth/callback', async ({ request, params }) => {
    const denied = requirePermission(request, 'channels.manage');
    if (denied) return denied;
    const body = (await request.json()) as { accessToken?: string; state?: string };
    if (!body.accessToken || !body.state) {
      return problem(400, 'validation_failed', 'OAuth callback is incomplete');
    }
    const created: CommunityMessageConnection = {
      id: COMMUNITY_CONNECTION_ID,
      workspaceId: String(params.workspaceId),
      vkGroupId: 501,
      title: 'Сообщество Posts',
      status: 'active',
    };
    state.connections = [created];
    state.conversations[COMMUNITY_CONNECTION_ID] = seedConversations();
    return HttpResponse.json(created);
  }),

  http.get(
    '/api/v1/workspaces/:workspaceId/community-messages/communities/:connectionId/conversations',
    ({ request, params }) => {
      const denied = requirePermission(request, 'channels.view');
      if (denied) return denied;
      const url = new URL(request.url);
      return HttpResponse.json(conversationList(String(params.connectionId), url.searchParams.get('filter')));
    },
  ),

  http.get(
    '/api/v1/workspaces/:workspaceId/community-messages/communities/:connectionId/conversations/:peerId/messages',
    ({ request, params }) => {
      const denied = requirePermission(request, 'channels.view');
      if (denied) return denied;
      const peerId = Number(params.peerId);
      const conversation = (state.conversations[String(params.connectionId)] ?? []).find(
        (item) => item.peerId === peerId,
      );
      const payload: CommunityChatHistory = {
        items: conversation?.messages ?? [],
        totalCount: conversation?.messages.length ?? 0,
      };
      return HttpResponse.json(payload);
    },
  ),

  http.post(
    '/api/v1/workspaces/:workspaceId/community-messages/communities/:connectionId/conversations/:peerId/messages',
    async ({ request, params }) => {
      const denied = requirePermission(request, 'posts.create');
      if (denied) return denied;
      const body = (await request.json()) as { text?: string };
      const peerId = Number(params.peerId);
      const conversation = (state.conversations[String(params.connectionId)] ?? []).find(
        (item) => item.peerId === peerId,
      );
      if (!conversation) {
        return problem(404, 'not_found', 'Диалог не найден');
      }
      const message: CommunityChatMessage = {
        id: Date.now(),
        peerId,
        fromId: -501,
        outgoing: true,
        text: body.text ?? '',
        sentAt: new Date().toISOString(),
        senderName: 'Сообщество Posts',
      };
      conversation.messages.push(message);
      conversation.lastMessage = message.text;
      conversation.lastMessageAt = message.sentAt;
      conversation.unreadCount = 0;
      return HttpResponse.json({ messageId: message.id, peerId });
    },
  ),

  http.post(
    '/api/v1/workspaces/:workspaceId/community-messages/communities/:connectionId/conversations/:peerId/read',
    ({ request, params }) => {
      const denied = requirePermission(request, 'channels.view');
      if (denied) return denied;
      const peerId = Number(params.peerId);
      const conversation = (state.conversations[String(params.connectionId)] ?? []).find(
        (item) => item.peerId === peerId,
      );
      if (conversation) {
        conversation.unreadCount = 0;
      }
      return HttpResponse.json({ message: 'ok' });
    },
  ),
];
