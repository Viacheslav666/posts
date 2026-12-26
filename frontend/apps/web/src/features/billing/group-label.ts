const plural = new Intl.PluralRules('ru');

const LEGACY_PLAN_NAMES: Record<string, string> = {
  free: 'Попробуй',
  start: 'Старт',
  pro: 'Про',
  agency: 'Агентство',
  trial: 'Тестовый режим',
};

export function groupCount(count: number) {
  const form = plural.select(count);
  const noun = form === 'one' ? 'группа' : form === 'few' ? 'группы' : 'групп';
  return count.toLocaleString('ru-RU') + ' ' + noun;
}

export function displayPlanName(name?: string) {
  // After «до» Russian always requires the genitive.
  return name?.replace(/^До ([\d\s]+) каналов?$/u, 'До $1 групп');
}

/** Единое русское название тарифа для шапки, кабинета и карточек. */
export function planDisplayName(code?: string | null, name?: string | null) {
  const normalized = (code ?? '').trim().toLowerCase();
  const daily = /^daily_(\d+)$/.exec(normalized);
  if (daily) {
    return `До ${daily[1]} групп`;
  }
  if (normalized && LEGACY_PLAN_NAMES[normalized]) {
    return LEGACY_PLAN_NAMES[normalized];
  }
  const fromName = displayPlanName(name ?? undefined);
  if (fromName) {
    return fromName;
  }
  if (name?.trim()) {
    return name.trim();
  }
  return normalized || 'Попробуй';
}
