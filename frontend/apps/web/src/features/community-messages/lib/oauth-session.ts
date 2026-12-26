const STORAGE_KEY = 'posts.community-messages.oauth';

export type CommunityMessagesOauthSession = {
  workspaceId: string;
  state: string;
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
    return parsed;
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

export function readImplicitOauthParams(): { accessToken: string | null; state: string | null } {
  if (typeof window === 'undefined') {
    return { accessToken: null, state: null };
  }
  const hash = new URLSearchParams(window.location.hash.replace(/^#/, ''));
  const query = new URLSearchParams(window.location.search);
  return {
    accessToken: hash.get('access_token') ?? query.get('access_token'),
    state: hash.get('state') ?? query.get('state'),
  };
}
