import type { ProblemDetail } from '@posts/api-client';
import { http, HttpResponse, type HttpHandler } from 'msw';

import { can, type WorkspaceRole } from '@/shared/lib/permissions';
import { INSUFFICIENT_PERMISSIONS_CODE } from '@/shared/lib/errors';

import { CHANNEL_IDS, getChannel } from './channel-store';
import { PERSONAL_WORKSPACE_ID } from './workspace-store';

export type AutopubModuleDto = {
  type: string;
  title: string;
  description: string;
  icon: string;
  configSchema: Record<string, unknown>;
  exampleText: string;
  exampleAttachments: string[];
};

export type AutopubRuleDto = {
  id: string;
  workspaceId: string;
  channelId: string;
  channelTitle: string;
  moduleType: string;
  enabled: boolean;
  scheduleType: string;
  scheduleTime: string | null;
  scheduleTimezone: string;
  intervalMinutes: number | null;
  config: Record<string, unknown>;
  nextRunAt: string | null;
  lastRunAt: string | null;
  lastStatus: string | null;
  lastError: string | null;
  createdAt: string;
  updatedAt: string;
};

const MODULES: AutopubModuleDto[] = [
  {
    type: 'weather',
    title: 'Погода',
    description: 'Прогноз по городу: короткий текст, подробный текст, карточка или расширенный прогноз на 3 дня.',
    icon: 'cloud-sun',
    configSchema: { city: 'Москва', format: 'short' },
    exampleText: 'Погода в Москве: +4°, облачно, ветер 3 м/с.',
    exampleAttachments: [],
  },
  {
    type: 'birthdays',
    title: 'Дни рождения',
    description: 'Поздравление участников сообщества, у которых сегодня день рождения.',
    icon: 'cake',
    configSchema: { template: 'С днём рождения, {mentions}!' },
    exampleText: 'С днём рождения, [id1|Анна]!',
    exampleAttachments: [],
  },
  {
    type: 'rss',
    title: 'RSS-лента',
    description: 'Публикация новых записей из RSS или Atom без повторов.',
    icon: 'rss',
    configSchema: { feedUrl: 'https://example.com/feed.xml' },
    exampleText: 'Новая статья из ленты.',
    exampleAttachments: [],
  },
  {
    type: 'facts',
    title: 'Факты',
    description: 'Интересный факт из встроенной базы без недавних повторов.',
    icon: 'lightbulb',
    configSchema: {},
    exampleText: 'У осьминога три сердца и голубая кровь из-за гемоцианина.',
    exampleAttachments: [],
  },
  {
    type: 'holidays',
    title: 'Праздники',
    description: 'Список праздников и памятных дат на сегодня.',
    icon: 'calendar',
    configSchema: {},
    exampleText: 'Сегодня, 25.12.2026:\n• Католическое Рождество',
    exampleAttachments: [],
  },
  {
    type: 'horoscope',
    title: 'Гороскоп',
    description: 'Ежедневный гороскоп для 12 знаков зодиака.',
    icon: 'sparkles',
    configSchema: {},
    exampleText: 'Овен: день подходит для коротких решительных шагов.',
    exampleAttachments: [],
  },
  {
    type: 'movies',
    title: 'Кино',
    description: 'Фильм дня из встроенного каталога. Ключ Kinopoisk подключается отдельно, если он задан.',
    icon: 'clapperboard',
    configSchema: { withPoll: true },
    exampleText: 'Фильм дня: Брат (1997)',
    exampleAttachments: [],
  },
  {
    type: 'wisdom',
    title: 'Мудрость',
    description: 'Цитата или мудрое изречение без недавних повторов.',
    icon: 'quote',
    configSchema: {},
    exampleText: 'Дорогу осилит идущий.',
    exampleAttachments: [],
  },
  {
    type: 'questions',
    title: 'Вопросы',
    description: 'Вопрос сообществу и нативный опрос VK.',
    icon: 'help-circle',
    configSchema: {},
    exampleText: 'Какой сезон вам ближе всего?',
    exampleAttachments: [],
  },
  {
    type: 'memes',
    title: 'Мемы',
    description: 'Свежий пост с картинкой из указанных сообществ-доноров.',
    icon: 'smile',
    configSchema: { donorIds: '-1' },
    exampleText: 'Свежий мем из сообщества-донора.',
    exampleAttachments: [],
  },
  {
    type: 'omens',
    title: 'Приметы',
    description: 'Народная примета из встроенной базы без недавних повторов.',
    icon: 'leaf',
    configSchema: {},
    exampleText: 'Если ласточки летают низко, жди дождя.',
    exampleAttachments: [],
  },
  {
    type: 'stats',
    title: 'Статистика',
    description: 'Сводка сообщества: просмотры, лайки, репосты, комментарии и число участников.',
    icon: 'bar-chart',
    configSchema: {},
    exampleText: 'Статистика за 25.12.2026: просмотры 1200, лайки 84.',
    exampleAttachments: [],
  },
  {
    type: 'random_album_photo',
    title: 'Рандомное фото с альбома',
    description: 'Случайные фото из выбранного альбома VK, от 1 до 10 штук.',
    icon: 'image',
    configSchema: { album: 'album-1_1', count: 1 },
    exampleText: 'Фото дня',
    exampleAttachments: [],
  },
  {
    type: 'json',
    title: 'Json',
    description: 'Публикация текста и вложений из JSON по HTTP(S) адресу.',
    icon: 'braces',
    configSchema: { url: 'https://example.com/post.json' },
    exampleText: 'Текст из внешнего JSON.',
    exampleAttachments: [],
  },
];

let rules: AutopubRuleDto[] = [];
let seq = 1;

function seed(): AutopubRuleDto[] {
  const now = '2026-12-25T06:00:00Z';
  return [
    {
      id: '019a0000-apub-7000-8000-000000000001',
      workspaceId: PERSONAL_WORKSPACE_ID,
      channelId: CHANNEL_IDS.vkNews,
      channelTitle: getChannel(CHANNEL_IDS.vkNews)?.title ?? 'Новости',
      moduleType: 'facts',
      enabled: true,
      scheduleType: 'daily',
      scheduleTime: '09:00',
      scheduleTimezone: 'Europe/Moscow',
      intervalMinutes: null,
      config: {},
      nextRunAt: '2026-12-26T06:00:00Z',
      lastRunAt: now,
      lastStatus: 'ok',
      lastError: null,
      createdAt: now,
      updatedAt: now,
    },
  ];
}

export function resetAutopubStore(): void {
  rules = seed();
  seq = 2;
}

resetAutopubStore();

function problem(status: number, code: string, detail: string) {
  const body: ProblemDetail = {
    type: `https://posts.ru/problems/${code}`,
    title: code,
    status,
    detail,
    code,
    instance: '/api/v1/autopub',
  };
  return HttpResponse.json(body, {
    status,
    headers: { 'Content-Type': 'application/problem+json' },
  });
}

function requireBearer(request: Request) {
  const auth = request.headers.get('Authorization');
  if (!auth?.startsWith('Bearer ')) {
    return problem(401, 'unauthorized', 'Missing bearer token');
  }
  return null;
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
  const unauthorized = requireBearer(request);
  if (unauthorized) return unauthorized;
  if (!can(roleFromAuth(request), action)) {
    return problem(403, INSUFFICIENT_PERMISSIONS_CODE, 'Insufficient permissions');
  }
  return null;
}

export const autopubHandlers: HttpHandler[] = [
  http.get('/api/v1/autopub/modules', ({ request }) => {
    const denied = requirePermission(request, 'automations.view');
    if (denied) return denied;
    return HttpResponse.json({ items: MODULES });
  }),

  http.post('/api/v1/autopub/modules/:type/preview', async ({ request, params }) => {
    const denied = requirePermission(request, 'automations.view');
    if (denied) return denied;
    const found = MODULES.find((item) => item.type === String(params.type));
    if (!found) return problem(400, 'validation_failed', 'Unknown module');
    return HttpResponse.json({
      text: found.exampleText,
      attachments: found.exampleAttachments,
      poll:
        found.type === 'movies' || found.type === 'questions'
          ? { question: 'Смотрели этот фильм?', answers: ['Да', 'Нет'] }
          : null,
    });
  }),

  http.get('/api/v1/autopub/rules', ({ request }) => {
    const denied = requirePermission(request, 'automations.view');
    if (denied) return denied;
    const url = new URL(request.url);
    const workspaceId = url.searchParams.get('workspaceId');
    const moduleType = url.searchParams.get('moduleType');
    const channelId = url.searchParams.get('channelId');
    const items = rules.filter((rule) => {
      if (workspaceId && rule.workspaceId !== workspaceId) return false;
      if (moduleType && rule.moduleType !== moduleType) return false;
      if (channelId && rule.channelId !== channelId) return false;
      return true;
    });
    return HttpResponse.json({ items });
  }),

  http.post('/api/v1/autopub/rules', async ({ request }) => {
    const denied = requirePermission(request, 'automations.manage');
    if (denied) return denied;
    const body = (await request.json()) as {
      workspaceId: string;
      channelIds: string[];
      moduleType: string;
      scheduleTime?: string;
      scheduleTimezone?: string;
      config?: Record<string, unknown>;
    };
    const now = new Date().toISOString();
    const created: AutopubRuleDto[] = [];
    for (const channelId of body.channelIds ?? []) {
      const rule: AutopubRuleDto = {
        id: `019a0000-apub-7000-8000-${String(seq++).padStart(12, '0')}`,
        workspaceId: body.workspaceId,
        channelId,
        channelTitle: getChannel(channelId)?.title ?? '',
        moduleType: body.moduleType,
        enabled: true,
        scheduleType: 'daily',
        scheduleTime: body.scheduleTime ?? '09:00',
        scheduleTimezone: body.scheduleTimezone ?? 'Europe/Moscow',
        intervalMinutes: null,
        config: body.config ?? {},
        nextRunAt: now,
        lastRunAt: null,
        lastStatus: null,
        lastError: null,
        createdAt: now,
        updatedAt: now,
      };
      rules = [rule, ...rules];
      created.push(rule);
    }
    return HttpResponse.json({ items: created }, { status: 201 });
  }),

  http.patch('/api/v1/autopub/rules/:id', async ({ request, params }) => {
    const denied = requirePermission(request, 'automations.manage');
    if (denied) return denied;
    const rule = rules.find((item) => item.id === String(params.id));
    if (!rule) return problem(404, 'not_found', 'Rule not found');
    const body = (await request.json()) as Partial<AutopubRuleDto>;
    Object.assign(rule, body, { updatedAt: new Date().toISOString() });
    return HttpResponse.json(rule);
  }),

  http.delete('/api/v1/autopub/rules/:id', ({ request, params }) => {
    const denied = requirePermission(request, 'automations.manage');
    if (denied) return denied;
    rules = rules.filter((item) => item.id !== String(params.id));
    return new HttpResponse(null, { status: 204 });
  }),

  http.post('/api/v1/autopub/rules/:id/run', ({ request, params }) => {
    const denied = requirePermission(request, 'automations.manage');
    if (denied) return denied;
    const rule = rules.find((item) => item.id === String(params.id));
    if (!rule) return problem(404, 'not_found', 'Rule not found');
    rule.lastRunAt = new Date().toISOString();
    rule.lastStatus = 'ok';
    rule.lastError = null;
    return HttpResponse.json({ rule });
  }),
];
