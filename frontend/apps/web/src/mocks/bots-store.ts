import { http, HttpResponse, type HttpHandler } from 'msw';

import { CHANNEL_IDS } from './channel-store';
import { PERSONAL_WORKSPACE_ID } from './workspace-store';
import type { VkBotConfig, VkBotEventLog, VkBotType } from '@/features/bots/model/types';

export const BOT_CONFIG_IDS = {
  firstComment: '019a0000-botc-7000-8000-000000000001',
  commentator: '019a0000-botc-7000-8000-000000000002',
  chatbot: '019a0000-botc-7000-8000-000000000003',
  weather: '019a0000-botc-7000-8000-000000000004',
  meme: '019a0000-botc-7000-8000-000000000005',
  voice: '019a0000-botc-7000-8000-000000000006',
  ai: '019a0000-botc-7000-8000-000000000007',
} as const;

const TYPES: VkBotType[] = [
  {
    id: 'first_comment',
    title: 'Первокоммент Бот',
    description: 'Автоматически публикует первый комментарий от имени сообщества под каждым новым постом на стене.',
    combinable: false,
    keyboardBadge: false,
    eventTypes: ['wall_post_new'],
    defaultConfig: { text: 'Спасибо, что вы с нами!' },
  },
  {
    id: 'vk_stories',
    title: 'VK Истории Бот',
    description: 'Автоматически публикует новые записи сообщества в истории VK.',
    combinable: false,
    keyboardBadge: false,
    eventTypes: ['wall_post_new'],
    defaultConfig: {},
  },
  {
    id: 'ai_assistant',
    title: 'AI Ассистент Бот',
    description: 'Отвечает в сообщениях и комментариях сообщества.',
    combinable: false,
    keyboardBadge: false,
    eventTypes: ['message_new', 'wall_reply_new'],
    defaultConfig: { provider: 'openai', model: 'gpt-4o-mini' },
  },
  {
    id: 'commentator',
    title: 'Комментатор Бот',
    description: 'Автоответы на комментарии стены по ключевым словам.',
    combinable: false,
    keyboardBadge: false,
    eventTypes: ['wall_reply_new'],
    defaultConfig: {},
  },
  {
    id: 'chatbot',
    title: 'Чат-бот',
    description: 'Пользовательские команды, ответы и интерактивные кнопки VK.',
    combinable: false,
    keyboardBadge: true,
    eventTypes: ['message_new'],
    defaultConfig: {},
  },
  {
    id: 'anon_chat',
    title: 'Анонимный чат',
    description: 'Анонимный чат пользователей через сообщения сообщества.',
    combinable: false,
    keyboardBadge: true,
    eventTypes: ['message_new'],
    defaultConfig: {},
  },
  {
    id: 'wikipedia',
    title: 'Wikipedia Бот',
    description: 'Команда /wiki ищет справку в русской Википедии.',
    combinable: true,
    keyboardBadge: false,
    eventTypes: ['message_new'],
    defaultConfig: {},
  },
  {
    id: 'weather_bot',
    title: 'Погода Бот',
    description: 'Команда /weather показывает погоду в городе.',
    combinable: true,
    keyboardBadge: true,
    eventTypes: ['message_new'],
    defaultConfig: { defaultCity: 'Москва' },
  },
  {
    id: 'voice_bot',
    title: 'Голосовой Бот',
    description: 'Преобразует текстовые сообщения в голосовые.',
    combinable: false,
    keyboardBadge: false,
    eventTypes: ['message_new'],
    defaultConfig: { ttsProvider: 'free' },
  },
  {
    id: 'fact_bot',
    title: 'Факт Бот',
    description: 'Команда /fact возвращает случайный факт.',
    combinable: true,
    keyboardBadge: true,
    eventTypes: ['message_new'],
    defaultConfig: {},
  },
  {
    id: 'meme_bot',
    title: 'Мем Бот',
    description: 'Кнопка «Хочу мем» присылает случайный мем.',
    combinable: true,
    keyboardBadge: true,
    eventTypes: ['message_new'],
    defaultConfig: { donorGroupIds: [] },
  },
];

let configs: VkBotConfig[] = [];
let logs: Record<string, VkBotEventLog[]> = {};

function seed(): void {
  configs = [
    {
      id: BOT_CONFIG_IDS.firstComment,
      workspaceId: PERSONAL_WORKSPACE_ID,
      channelId: CHANNEL_IDS.vkNews,
      channelTitle: 'Новости VK',
      botType: 'first_comment',
      botTitle: 'Первокоммент Бот',
      enabled: true,
      config: { text: 'Спасибо, что вы с нами!' },
      hasCommunityToken: false,
      confirmationCode: 'abcd',
      webhookUrl: `http://127.0.0.1:8080/api/v1/webhooks/vk-bots/${CHANNEL_IDS.vkNews}`,
      lastEventAt: null,
      lastError: null,
      createdAt: '2026-12-01T10:00:00Z',
      updatedAt: '2026-12-01T10:00:00Z',
    },
    seededConfig(BOT_CONFIG_IDS.commentator, 'commentator', 'Комментатор Бот', {
      rules: [{ keyword: 'цена', reply: 'Актуальные цены указаны в описании сообщества.' }],
      text: 'лишнее поле',
    }),
    seededConfig(BOT_CONFIG_IDS.chatbot, 'chatbot', 'Чат-бот', {
      commands: [{ command: 'привет', reply: 'Здравствуйте! Чем помочь?' }],
      buttons: ['Помощь', 'Контакты'],
    }),
    seededConfig(BOT_CONFIG_IDS.weather, 'weather_bot', 'Погода Бот', { defaultCity: 'Москва' }),
    seededConfig(BOT_CONFIG_IDS.meme, 'meme_bot', 'Мем Бот', { donorGroupIds: ['123'] }),
    seededConfig(BOT_CONFIG_IDS.voice, 'voice_bot', 'Голосовой Бот', { ttsProvider: 'free' }),
    seededConfig(BOT_CONFIG_IDS.ai, 'ai_assistant', 'AI Ассистент Бот', {
      provider: 'openai',
      model: 'gpt-4o-mini',
      systemPrompt: 'Ты вежливый ассистент сообщества.',
    }),
  ];
  logs = {
    [BOT_CONFIG_IDS.firstComment]: [
      {
        id: '019a0000-botl-7000-8000-000000000001',
        configId: BOT_CONFIG_IDS.firstComment,
        eventType: 'wall_post_new',
        botType: 'first_comment',
        status: 'processed',
        message: 'ok',
        createdAt: '2026-12-01T10:05:00Z',
      },
    ],
  };
}

function seededConfig(
  id: string,
  botType: string,
  botTitle: string,
  config: Record<string, unknown>,
): VkBotConfig {
  return {
    id,
    workspaceId: PERSONAL_WORKSPACE_ID,
    channelId: CHANNEL_IDS.vkNews,
    channelTitle: 'Новости VK',
    botType,
    botTitle,
    enabled: true,
    config,
    hasCommunityToken: false,
    confirmationCode: 'abcd',
    webhookUrl: `http://127.0.0.1:8080/api/v1/webhooks/vk-bots/${CHANNEL_IDS.vkNews}`,
    lastEventAt: null,
    lastError: null,
    createdAt: '2026-12-01T10:00:00Z',
    updatedAt: '2026-12-01T10:00:00Z',
  };
}

seed();

export function resetBotsStore(): void {
  seed();
}

function requireBearer(request: Request): Response | null {
  const header = request.headers.get('Authorization');
  if (!header?.startsWith('Bearer ')) {
    return HttpResponse.json({ code: 'unauthorized', detail: 'Unauthorized' }, { status: 401 });
  }
  return null;
}

export const botsHandlers: HttpHandler[] = [
  http.get('/api/v1/bots/types', ({ request }) => {
    const unauthorized = requireBearer(request);
    if (unauthorized) return unauthorized;
    return HttpResponse.json({ items: TYPES });
  }),
  http.get('/api/v1/bots/configs', ({ request }) => {
    const unauthorized = requireBearer(request);
    if (unauthorized) return unauthorized;
    const workspaceId = new URL(request.url).searchParams.get('workspaceId');
    return HttpResponse.json({
      items: configs.filter((item) => item.workspaceId === workspaceId),
    });
  }),
  http.post('/api/v1/bots/configs', async ({ request }) => {
    const unauthorized = requireBearer(request);
    if (unauthorized) return unauthorized;
    const body = (await request.json()) as {
      workspaceId: string;
      channelId: string;
      botType: string;
      config?: Record<string, unknown>;
    };
    const type = TYPES.find((item) => item.id === body.botType);
    const created: VkBotConfig = {
      id: `019a0000-botc-7000-8000-${String(configs.length + 2).padStart(12, '0')}`,
      workspaceId: body.workspaceId,
      channelId: body.channelId,
      channelTitle: 'Сообщество VK',
      botType: body.botType,
      botTitle: type?.title ?? body.botType,
      enabled: true,
      config: body.config ?? type?.defaultConfig ?? {},
      hasCommunityToken: false,
      confirmationCode: 'abcd',
      webhookUrl: `http://127.0.0.1:8080/api/v1/webhooks/vk-bots/${body.channelId}`,
      lastEventAt: null,
      lastError: null,
      createdAt: new Date().toISOString(),
      updatedAt: new Date().toISOString(),
    };
    configs = [created, ...configs];
    logs[created.id] = [];
    return HttpResponse.json(created, { status: 201 });
  }),
  http.patch('/api/v1/bots/configs/:id', async ({ request, params }) => {
    const unauthorized = requireBearer(request);
    if (unauthorized) return unauthorized;
    const body = (await request.json()) as {
      enabled?: boolean;
      config?: Record<string, unknown>;
      communityToken?: string;
    };
    const current = configs.find((item) => item.id === params.id);
    if (!current) {
      return HttpResponse.json({ code: 'not_found', detail: 'Not found' }, { status: 404 });
    }
    const nextConfig = body.config ? { ...body.config } : { ...current.config };
    delete nextConfig.apiKey;
    if (current.botType !== 'first_comment') {
      delete nextConfig.text;
    }
    const next = {
      ...current,
      enabled: body.enabled ?? current.enabled,
      config: nextConfig,
      hasCommunityToken: Boolean(body.communityToken) || current.hasCommunityToken,
      updatedAt: new Date().toISOString(),
    };
    configs = configs.map((item) => (item.id === next.id ? next : item));
    return HttpResponse.json(next);
  }),
  http.delete('/api/v1/bots/configs/:id', ({ request, params }) => {
    const unauthorized = requireBearer(request);
    if (unauthorized) return unauthorized;
    configs = configs.filter((item) => item.id !== params.id);
    return new HttpResponse(null, { status: 204 });
  }),
  http.get('/api/v1/bots/configs/:id/logs', ({ request, params }) => {
    const unauthorized = requireBearer(request);
    if (unauthorized) return unauthorized;
    return HttpResponse.json({ items: logs[String(params.id)] ?? [] });
  }),
];
