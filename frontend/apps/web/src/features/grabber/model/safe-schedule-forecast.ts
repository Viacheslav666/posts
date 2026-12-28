/** Daily budget of the safe auto-scheduling mode for one VK account. */
export const SAFE_SCHEDULE_DAILY_BUDGET = 400;

function plural(n: number, one: string, few: string, many: string): string {
  const mod10 = n % 10;
  const mod100 = n % 100;
  if (mod10 === 1 && mod100 !== 11) return one;
  if (mod10 >= 2 && mod10 <= 4 && (mod100 < 12 || mod100 > 14)) return few;
  return many;
}

function formatNumber(value: number): string {
  const rounded = Math.round(value * 10) / 10;
  return Number.isInteger(rounded) ? String(rounded) : String(rounded).replace('.', ',');
}

/**
 * Forecast text: how many groups take part, the daily budget and the average frequency per group.
 * Never contains an em dash.
 */
export function safeScheduleForecast(
  groupCount: number,
  budget: number = SAFE_SCHEDULE_DAILY_BUDGET,
): string {
  const groups = Math.max(0, Math.floor(groupCount));
  if (groups === 0) {
    return `Выберите группы, чтобы увидеть прогноз. Бюджет: до ${budget} постов в сутки на аккаунт.`;
  }
  const head = `Участвует групп: ${groups}. До ${budget} постов в сутки на аккаунт.`;
  if (groups <= budget) {
    const perDay = budget / groups;
    const rounded = Math.round(perDay * 10) / 10;
    const word = Number.isInteger(rounded) ? plural(rounded, 'поста', 'поста', 'постов') : 'поста';
    return `${head} В среднем на группу: около ${formatNumber(perDay)} ${word} в сутки.`;
  }
  const days = groups / budget;
  return `${head} В среднем на группу: около 1 поста раз в ${formatNumber(days)} дня.`;
}
