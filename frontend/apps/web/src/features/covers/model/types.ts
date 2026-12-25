export const COVER_WIDTH = 1920;
export const COVER_HEIGHT = 768;
export const COVER_SAFE_INSET_X = 360;

export const COVER_INTERVALS = [1, 5, 15, 30, 60] as const;
export type CoverInterval = (typeof COVER_INTERVALS)[number];

export const COVER_WIDGET_TYPES = [
  'subscriber',
  'datetime',
  'weather',
  'currency',
  'text',
  'group_stats',
  'countdown',
  'json_text',
  'shape',
  'icon',
  'image',
  'rss_news',
  'youtube_latest',
] as const;

export type CoverWidgetType = (typeof COVER_WIDGET_TYPES)[number];

export type CoverWidget = {
  id: string;
  type: CoverWidgetType;
  x: number;
  y: number;
  width: number;
  height: number;
  z: number;
  props: Record<string, unknown>;
};

export type CoverDocument = {
  gridEnabled: boolean;
  widgets: CoverWidget[];
};

export type CoverConfig = {
  id: string;
  workspaceId: string;
  channelId: string;
  name: string;
  enabled: boolean;
  updateIntervalMinutes: number;
  backgroundUrl?: string | null;
  widgets: CoverDocument;
  nextRunAt?: string | null;
  lastRenderedAt?: string | null;
  lastStatus?: string | null;
  lastError?: string | null;
  createdAt: string;
  updatedAt: string;
};

export type CoverTemplate = {
  id: string;
  name: string;
  description: string;
  document: CoverDocument;
};

export const WIDGET_LABELS: Record<CoverWidgetType, string> = {
  subscriber: 'Подписчик',
  datetime: 'Дата и время обновления',
  weather: 'Погода',
  currency: 'Курс валют',
  text: 'Текст',
  group_stats: 'Статистика группы',
  countdown: 'Обратный отсчёт',
  json_text: 'JSON / TEXT',
  shape: 'Фигура',
  icon: 'Иконка',
  image: 'Картинка',
  rss_news: 'Последние новости',
  youtube_latest: 'YouTube: Последнее видео на канале',
};

export function emptyDocument(): CoverDocument {
  return { gridEnabled: false, widgets: [] };
}

export function newWidget(type: CoverWidgetType, z: number): CoverWidget {
  const defaults: Record<CoverWidgetType, Record<string, unknown>> = {
    subscriber: { fontSize: 28, color: '#FFFFFF' },
    datetime: { fontSize: 24, color: '#FFFFFF' },
    weather: { city: 'Москва', fontSize: 32, color: '#FFFFFF' },
    currency: { fontSize: 28, color: '#FFFFFF' },
    text: { text: 'Текст', fontSize: 36, color: '#FFFFFF', align: 'left', font: 'SansSerif' },
    group_stats: { fontSize: 32, color: '#FFFFFF' },
    countdown: { targetAt: '2027-01-01T00:00:00Z', label: 'До события', fontSize: 32, color: '#FFFFFF' },
    json_text: { url: 'https://example.com/data.json', path: 'title', fontSize: 28, color: '#FFFFFF' },
    shape: { shape: 'rounded', fill: '#2563EB', opacity: 0.8, radius: 24 },
    icon: { icon: 'star', color: '#FBBF24' },
    image: { url: '' },
    rss_news: { url: 'https://lenta.ru/rss', fontSize: 28, color: '#FFFFFF' },
    youtube_latest: { channelId: '', fontSize: 28, color: '#FFFFFF' },
  };
  return {
    id: `w-${Date.now()}-${Math.random().toString(16).slice(2, 8)}`,
    type,
    x: 80,
    y: 80,
    width: type === 'shape' || type === 'image' ? 320 : 420,
    height: type === 'icon' ? 96 : 140,
    z,
    props: defaults[type],
  };
}

export function widgetLabel(widget: CoverWidget): string {
  return WIDGET_LABELS[widget.type] ?? widget.type;
}
