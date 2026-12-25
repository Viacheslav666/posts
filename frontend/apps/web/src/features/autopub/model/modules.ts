export const AUTOPUB_MODULE_TITLES: Record<string, string> = {
  weather: 'Погода',
  birthdays: 'Дни рождения',
  rss: 'RSS-лента',
  facts: 'Факты',
  holidays: 'Праздники',
  horoscope: 'Гороскоп',
  movies: 'Кино',
  wisdom: 'Мудрость',
  questions: 'Вопросы',
  memes: 'Мемы',
  omens: 'Приметы',
  stats: 'Статистика',
  random_album_photo: 'Рандомное фото с альбома',
  json: 'Json',
};

export const AUTOPUB_CONFIG_FIELDS: Record<string, Array<{ key: string; label: string; placeholder?: string }>> = {
  weather: [
    { key: 'city', label: 'Город', placeholder: 'Москва' },
    { key: 'format', label: 'Формат: short, detailed, card или extended', placeholder: 'short' },
  ],
  birthdays: [{ key: 'template', label: 'Шаблон поздравления', placeholder: 'С днём рождения, {mentions}!' }],
  rss: [
    { key: 'feedUrl', label: 'Адрес RSS или Atom', placeholder: 'https://example.com/feed.xml' },
    { key: 'template', label: 'Шаблон', placeholder: '{title}\\n\\n{description}\\n{link}' },
  ],
  movies: [{ key: 'withPoll', label: 'Опрос: true или false', placeholder: 'true' }],
  memes: [{ key: 'donorIds', label: 'ID сообществ-доноров через запятую', placeholder: '-123456' }],
  stats: [
    {
      key: 'template',
      label: 'Шаблон',
      placeholder: 'Статистика за {date}: просмотры {views}, лайки {likes}',
    },
  ],
  random_album_photo: [
    { key: 'album', label: 'Альбом (ссылка или album-1_2)', placeholder: 'album-1_123' },
    { key: 'count', label: 'Сколько фото, от 1 до 10', placeholder: '1' },
    { key: 'caption', label: 'Подпись', placeholder: 'Фото дня' },
  ],
  json: [
    { key: 'url', label: 'Адрес JSON', placeholder: 'https://example.com/post.json' },
    { key: 'textPath', label: 'Путь к тексту', placeholder: 'text' },
    { key: 'attachmentsPath', label: 'Путь к вложениям', placeholder: 'attachments' },
  ],
  holidays: [{ key: 'template', label: 'Шаблон', placeholder: 'Сегодня, {date}:\\n{holidays}' }],
};

export function moduleTitle(type: string): string {
  return AUTOPUB_MODULE_TITLES[type] ?? type;
}

export function formatSchedule(rule: {
  scheduleType: string;
  scheduleTime: string | null;
  intervalMinutes: number | null;
  scheduleTimezone: string;
}): string {
  if (rule.scheduleType === 'interval') {
    return `каждые ${rule.intervalMinutes ?? 60} мин`;
  }
  if (rule.scheduleType === 'cron') {
    return `cron, ${rule.scheduleTimezone}`;
  }
  return `ежедневно в ${rule.scheduleTime ?? '09:00'} (${rule.scheduleTimezone})`;
}

export function formatWhen(value: string | null): string {
  if (!value) return 'ещё не было';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString('ru-RU');
}
