const STORAGE_KEY = 'posts.community-messages.oauth';
const GROUP_TOKEN_KEY = /^access_token_(\d+)$/;

export type CommunityMessagesOauthSession = {
  workspaceId: string;
  state: string;
  vkGroupId?: number;
  vkGroupIds?: number[];
};

export type ImplicitGroupToken = {
  vkGroupId: number;
  accessToken: string;
};

export type ImplicitOauthParams = {
  accessToken: string | null;
  vkGroupId: number | null;
  groupTokens: ImplicitGroupToken[];
  state: string | null;
  error: string | null;
  errorDescription: string | null;
};

export type ResolvedCommunityMessagesOauthCallback = ImplicitOauthParams & {
  fragmentState: string | null;
  stateMismatch: boolean;
  session: CommunityMessagesOauthSession | null;
};

export function saveCommunityMessagesOauthSession(session: CommunityMessagesOauthSession): void {
  if (typeof window === 'undefined') {
    return;
  }
  window.sessionStorage.setItem(STORAGE_KEY, JSON.stringify(session));
}

export function readCommunityMessagesOauthSession(): CommunityMessagesOauthSession | null {
  if (typeof window === 'undefined') {
    return null;
  }
  const raw = window.sessionStorage.getItem(STORAGE_KEY);
  if (!raw) {
    return null;
  }
  try {
    const parsed = JSON.parse(raw) as CommunityMessagesOauthSession;
    if (!parsed.workspaceId || !parsed.state) {
      return null;
    }
    const vkGroupId =
      typeof parsed.vkGroupId === 'number' && Number.isFinite(parsed.vkGroupId) && parsed.vkGroupId > 0
        ? parsed.vkGroupId
        : undefined;
    const vkGroupIds = Array.isArray(parsed.vkGroupIds)
      ? parsed.vkGroupIds.filter((id) => typeof id === 'number' && Number.isFinite(id) && id > 0)
      : undefined;
    return {
      workspaceId: parsed.workspaceId,
      state: parsed.state,
      vkGroupId,
      vkGroupIds: vkGroupIds && vkGroupIds.length > 0 ? vkGroupIds : undefined,
    };
  } catch {
    return null;
  }
}

export function clearCommunityMessagesOauthSession(): void {
  if (typeof window === 'undefined') {
    return;
  }
  window.sessionStorage.removeItem(STORAGE_KEY);
}

function readParamSources(): URLSearchParams[] {
  if (typeof window === 'undefined') {
    return [];
  }
  return [
    new URLSearchParams(window.location.hash.replace(/^#/, '')),
    new URLSearchParams(window.location.search),
  ];
}

function firstParam(sources: URLSearchParams[], key: string): string | null {
  for (const source of sources) {
    const value = source.get(key);
    if (value) {
      return value;
    }
  }
  return null;
}

function collectGroupTokens(sources: URLSearchParams[]): ImplicitGroupToken[] {
  const tokens: ImplicitGroupToken[] = [];
  const seen = new Set<number>();
  for (const source of sources) {
    for (const [key, value] of source.entries()) {
      const match = GROUP_TOKEN_KEY.exec(key);
      if (!match || !value) {
        continue;
      }
      const vkGroupId = Number.parseInt(match[1] ?? '', 10);
      if (!Number.isFinite(vkGroupId) || vkGroupId <= 0 || seen.has(vkGroupId)) {
        continue;
      }
      seen.add(vkGroupId);
      tokens.push({ vkGroupId, accessToken: value });
    }
  }
  return tokens;
}

export function readImplicitOauthParams(preferredGroupId?: number | null): ImplicitOauthParams {
  const sources = readParamSources();
  if (sources.length === 0) {
    return {
      accessToken: null,
      vkGroupId: null,
      groupTokens: [],
      state: null,
      error: null,
      errorDescription: null,
    };
  }

  const groupTokens = collectGroupTokens(sources);
  const preferred =
    preferredGroupId != null && preferredGroupId > 0
      ? groupTokens.find((item) => item.vkGroupId === preferredGroupId)
      : undefined;
  const selectedGroup = preferred ?? groupTokens[0];
  const accessToken = selectedGroup?.accessToken ?? firstParam(sources, 'access_token');

  return {
    accessToken,
    vkGroupId: selectedGroup?.vkGroupId ?? null,
    groupTokens,
    state: firstParam(sources, 'state'),
    error: firstParam(sources, 'error'),
    errorDescription: firstParam(sources, 'error_description'),
  };
}

export function oauthCallbackAccessTokens(
  resolved: Pick<ResolvedCommunityMessagesOauthCallback, 'accessToken' | 'groupTokens'>,
): string[] {
  const tokens: string[] = [];
  const seen = new Set<string>();
  for (const item of resolved.groupTokens) {
    if (!item.accessToken || seen.has(item.accessToken)) {
      continue;
    }
    seen.add(item.accessToken);
    tokens.push(item.accessToken);
  }
  if (resolved.accessToken && !seen.has(resolved.accessToken)) {
    tokens.unshift(resolved.accessToken);
  }
  return tokens;
}

export function resolveCommunityMessagesOauthCallback(): ResolvedCommunityMessagesOauthCallback {
  const session = readCommunityMessagesOauthSession();
  const implicit = readImplicitOauthParams(session?.vkGroupId ?? null);
  const fragmentState = implicit.state;
  const sessionState = session?.state ?? null;
  const stateMismatch = Boolean(fragmentState && sessionState && fragmentState !== sessionState);
  return {
    ...implicit,
    fragmentState,
    state: fragmentState ?? sessionState,
    stateMismatch,
    session,
  };
}

export function isCommunityMessagesOauthCallback(
  resolved: ResolvedCommunityMessagesOauthCallback = resolveCommunityMessagesOauthCallback(),
): boolean {
  if (resolved.accessToken || resolved.vkGroupId != null) {
    return true;
  }
  if (resolved.error && (resolved.session || resolved.vkGroupId != null)) {
    return true;
  }
  if (resolved.stateMismatch) {
    return true;
  }
  return Boolean(resolved.session && typeof window !== 'undefined' && window.location.hash.replace(/^#/, ''));
}
