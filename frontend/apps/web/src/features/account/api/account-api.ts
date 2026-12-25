import { apiFetch } from '@/shared/api-client';
import { toApiProblemError } from '@/shared/lib/errors';

export type AccountIdentity = {
  provider?: string;
  providerUserId?: string;
  linkedAt?: string;
};

export type AccountSubscription = {
  kind?: string;
  label?: string;
  paidUntil?: string | null;
  daysRemaining?: number | null;
  unlimited?: boolean;
  planCode?: string;
  planName?: string;
  priceDayKopecks?: number;
  balanceKopecks?: number;
  lastChargeKopecks?: number | null;
  lastChargeAt?: string | null;
  paidAccessEnabled?: boolean;
  billingStatus?: string;
};

export type AccountOverview = {
  userId?: string;
  cabinetId?: number;
  vkId?: string | null;
  email?: string;
  name?: string;
  serviceAdmin?: boolean;
  identities?: AccountIdentity[];
  subscription?: AccountSubscription;
  referralCode?: string;
  referralUrl?: string;
};

export type AccountPartnership = {
  referralCode?: string;
  referralUrl?: string;
  invitedCount?: number;
  earnedKopecks?: number;
  invited?: Array<{ userId?: string; cabinetId?: number; name?: string; createdAt?: string }>;
};

export type AccountActivityPage = {
  items?: Array<{
    id?: string;
    createdAt?: string;
    action?: string;
    detail?: string | null;
    ip?: string | null;
    userAgent?: string | null;
    workspaceId?: string | null;
  }>;
  nextCursor?: string | null;
  hasMore?: boolean;
};

export type AdminMembersPage = {
  kpi?: {
    totalUsers?: number;
    activeUsers?: number;
    paidUsers?: number;
    revenueKopecks?: number;
  };
  items?: Array<{
    userId?: string;
    cabinetId?: number;
    vkId?: string | null;
    name?: string;
    email?: string;
    registeredAt?: string;
    planCode?: string;
    status?: string;
    balanceKopecks?: number;
    spentKopecks?: number;
    channelCount?: number;
    lastActivityAt?: string | null;
    serviceAdmin?: boolean;
  }>;
  total?: number;
};

async function readJson<T>(response: Response): Promise<T> {
  if (!response.ok) {
    let problem: unknown = { title: response.statusText };
    try {
      problem = await response.json();
    } catch {
      // ignore
    }
    throw toApiProblemError(problem, response.status);
  }
  return (await response.json()) as T;
}

export async function getAccountOverview(workspaceId: string): Promise<AccountOverview> {
  const response = await apiFetch(`/api/v1/account?workspaceId=${encodeURIComponent(workspaceId)}`);
  return readJson<AccountOverview>(response);
}

export async function getAccountPartnership(): Promise<AccountPartnership> {
  return readJson<AccountPartnership>(await apiFetch('/api/v1/account/partnership'));
}

export async function getAccountActivity(workspaceId: string): Promise<AccountActivityPage> {
  return readJson<AccountActivityPage>(
    await apiFetch(`/api/v1/account/activity?workspaceId=${encodeURIComponent(workspaceId)}&limit=50`),
  );
}

export async function setPaidAccess(workspaceId: string, enabled: boolean): Promise<AccountSubscription> {
  return readJson<AccountSubscription>(
    await apiFetch('/api/v1/account/paid-access', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ workspaceId, enabled }),
    }),
  );
}

export async function listAdminMembers(params: {
  q?: string;
  sort?: string;
  order?: string;
}): Promise<AdminMembersPage> {
  const search = new URLSearchParams();
  if (params.q) search.set('q', params.q);
  if (params.sort) search.set('sort', params.sort);
  if (params.order) search.set('order', params.order);
  const suffix = search.toString() ? `?${search.toString()}` : '';
  return readJson<AdminMembersPage>(await apiFetch(`/api/v1/admin/members${suffix}`));
}

export async function applyPromoCode(workspaceId: string, code: string): Promise<{ code?: string; creditedKopecks?: number | null }> {
  return readJson(
    await apiFetch('/api/v1/billing/promo/apply', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ workspaceId, code }),
    }),
  );
}
