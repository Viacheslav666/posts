import type {
  CommunityChatHistory,
  CommunityConversationList,
  CommunityMessageConnection,
  CommunityMessageConnectionList,
  CommunityMessagesOauthCallbackRequest,
  CommunityMessagesOauthStartRequest,
  CommunityMessagesOauthStartResponse,
  ConnectCommunityMessagesRequest,
  MessageResponse,
  SendCommunityMessageRequest,
  SendCommunityMessageResponse,
} from '@posts/api-client';

import { getApiClient, unwrapApi } from '@/shared/api-client';

export async function listCommunityMessageConnections(
  workspaceId: string,
): Promise<CommunityMessageConnectionList> {
  const client = getApiClient();
  return unwrapApi(
    await client.GET('/api/v1/workspaces/{workspaceId}/community-messages/communities', {
      params: { path: { workspaceId } },
    }),
  );
}

export async function connectCommunityMessages(
  workspaceId: string,
  body: ConnectCommunityMessagesRequest,
): Promise<CommunityMessageConnection> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/community-messages/communities', {
      params: { path: { workspaceId } },
      body,
    }),
  );
}

export async function disconnectCommunityMessages(
  workspaceId: string,
  connectionId: string,
): Promise<MessageResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.DELETE(
      '/api/v1/workspaces/{workspaceId}/community-messages/communities/{connectionId}',
      { params: { path: { workspaceId, connectionId } } },
    ),
  );
}

export async function startCommunityMessagesOauth(
  workspaceId: string,
  body: CommunityMessagesOauthStartRequest,
): Promise<CommunityMessagesOauthStartResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/community-messages/oauth/start', {
      params: { path: { workspaceId } },
      body,
    }),
  );
}

export async function finishCommunityMessagesOauth(
  workspaceId: string,
  body: CommunityMessagesOauthCallbackRequest,
): Promise<CommunityMessageConnection> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST('/api/v1/workspaces/{workspaceId}/community-messages/oauth/callback', {
      params: { path: { workspaceId } },
      body,
    }),
  );
}

export async function listCommunityConversations(params: {
  workspaceId: string;
  connectionId: string;
  filter?: 'all' | 'unread';
}): Promise<CommunityConversationList> {
  const client = getApiClient();
  return unwrapApi(
    await client.GET(
      '/api/v1/workspaces/{workspaceId}/community-messages/communities/{connectionId}/conversations',
      {
        params: {
          path: { workspaceId: params.workspaceId, connectionId: params.connectionId },
          query: { filter: params.filter ?? 'all' },
        },
      },
    ),
  );
}

export async function getCommunityChatHistory(params: {
  workspaceId: string;
  connectionId: string;
  peerId: number;
}): Promise<CommunityChatHistory> {
  const client = getApiClient();
  return unwrapApi(
    await client.GET(
      '/api/v1/workspaces/{workspaceId}/community-messages/communities/{connectionId}/conversations/{peerId}/messages',
      {
        params: {
          path: {
            workspaceId: params.workspaceId,
            connectionId: params.connectionId,
            peerId: params.peerId,
          },
        },
      },
    ),
  );
}

export async function sendCommunityMessage(params: {
  workspaceId: string;
  connectionId: string;
  peerId: number;
  body: SendCommunityMessageRequest;
}): Promise<SendCommunityMessageResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST(
      '/api/v1/workspaces/{workspaceId}/community-messages/communities/{connectionId}/conversations/{peerId}/messages',
      {
        params: {
          path: {
            workspaceId: params.workspaceId,
            connectionId: params.connectionId,
            peerId: params.peerId,
          },
        },
        body: params.body,
      },
    ),
  );
}

export async function markCommunityConversationRead(params: {
  workspaceId: string;
  connectionId: string;
  peerId: number;
}): Promise<MessageResponse> {
  const client = getApiClient();
  return unwrapApi(
    await client.POST(
      '/api/v1/workspaces/{workspaceId}/community-messages/communities/{connectionId}/conversations/{peerId}/read',
      {
        params: {
          path: {
            workspaceId: params.workspaceId,
            connectionId: params.connectionId,
            peerId: params.peerId,
          },
        },
      },
    ),
  );
}
