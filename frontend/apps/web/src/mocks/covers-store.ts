import { http, HttpResponse, type HttpHandler } from 'msw';

import { CHANNEL_IDS } from './channel-store';
import { PERSONAL_WORKSPACE_ID } from './workspace-store';

export const COVER_IDS = {
  demo: '019a0000-c0ve-7000-8000-000000000001',
} as const;

type CoverRecord = {
  id: string;
  workspaceId: string;
  channelId: string;
  name: string;
  enabled: boolean;
  updateIntervalMinutes: number;
  backgroundUrl?: string | null;
  widgets: { gridEnabled: boolean; widgets: unknown[] };
  nextRunAt?: string | null;
  lastRenderedAt?: string | null;
  lastStatus?: string | null;
  lastError?: string | null;
  createdAt: string;
  updatedAt: string;
};

const templates = [
  {
    id: 'classic',
    name: 'Классика',
    description: 'Фон, приветствие, дата и последний подписчик',
    document: {
      gridEnabled: false,
      widgets: [
        {
          id: 't2',
          type: 'text',
          x: 110,
          y: 545,
          width: 640,
          height: 70,
          z: 1,
          props: { text: 'Добро пожаловать', fontSize: 42, color: '#FFFFFF' },
        },
      ],
    },
  },
  {
    id: 'stats',
    name: 'Статистика',
    description: 'Участники, курсы валют и погода',
    document: { gridEnabled: true, widgets: [] },
  },
  {
    id: 'news',
    name: 'Новости',
    description: 'Лента RSS и обратный отсчёт',
    document: { gridEnabled: false, widgets: [] },
  },
];

function seed(): CoverRecord[] {
  const now = new Date().toISOString();
  return [
    {
      id: COVER_IDS.demo,
      workspaceId: PERSONAL_WORKSPACE_ID,
      channelId: CHANNEL_IDS.vkNews,
      name: 'Обложка сообщества',
      enabled: false,
      updateIntervalMinutes: 15,
      backgroundUrl: null,
      widgets: {
        gridEnabled: false,
        widgets: [
          {
            id: 'demo-text',
            type: 'text',
            x: 120,
            y: 520,
            width: 640,
            height: 80,
            z: 0,
            props: { text: 'Добро пожаловать', fontSize: 42, color: '#FFFFFF' },
          },
        ],
      },
      createdAt: now,
      updatedAt: now,
    },
  ];
}

let covers = seed();

export function resetCoversStore(): void {
  covers = seed();
}

const PNG_1X1 = Uint8Array.from(
  atob('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=='),
  (c) => c.charCodeAt(0),
);

export const coversHandlers: HttpHandler[] = [
  http.get('*/api/v1/covers/templates', () => HttpResponse.json({ items: templates })),
  http.get('*/api/v1/covers', ({ request }) => {
    const url = new URL(request.url);
    const workspaceId = url.searchParams.get('workspaceId');
    return HttpResponse.json({ items: covers.filter((item) => item.workspaceId === workspaceId) });
  }),
  http.post('*/api/v1/covers', async ({ request }) => {
    const body = (await request.json()) as Partial<CoverRecord>;
    const now = new Date().toISOString();
    const created: CoverRecord = {
      id: `019a0000-c0ve-7000-8000-${String(covers.length + 2).padStart(12, '0')}`,
      workspaceId: String(body.workspaceId),
      channelId: String(body.channelId),
      name: String(body.name ?? 'Обложка'),
      enabled: Boolean(body.enabled),
      updateIntervalMinutes: Number(body.updateIntervalMinutes ?? 15),
      backgroundUrl: body.backgroundUrl ?? null,
      widgets: (body.widgets as CoverRecord['widgets']) ?? { gridEnabled: false, widgets: [] },
      createdAt: now,
      updatedAt: now,
    };
    covers = [created, ...covers];
    return HttpResponse.json(created, { status: 201 });
  }),
  http.patch('*/api/v1/covers/:id', async ({ params, request }) => {
    const body = (await request.json()) as Partial<CoverRecord>;
    const current = covers.find((item) => item.id === params.id);
    if (!current) {
      return HttpResponse.json({ title: 'Not found', status: 404, code: 'not_found' }, { status: 404 });
    }
    Object.assign(current, body, { updatedAt: new Date().toISOString() });
    return HttpResponse.json(current);
  }),
  http.delete('*/api/v1/covers/:id', ({ params }) => {
    covers = covers.filter((item) => item.id !== params.id);
    return new HttpResponse(null, { status: 204 });
  }),
  http.post('*/api/v1/covers/:id/preview', () => {
    return new HttpResponse(PNG_1X1, { headers: { 'Content-Type': 'image/png' } });
  }),
  http.post('*/api/v1/covers/:id/publish', ({ params }) => {
    const current = covers.find((item) => item.id === params.id);
    if (!current) {
      return HttpResponse.json({ title: 'Not found', status: 404, code: 'not_found' }, { status: 404 });
    }
    current.lastStatus = 'ok';
    current.lastRenderedAt = new Date().toISOString();
    return HttpResponse.json({ cover: current, status: 'ok' });
  }),
];
