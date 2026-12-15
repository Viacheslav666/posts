const plural = new Intl.PluralRules('ru');

export function groupCount(count: number) {
  const form = plural.select(count);
  const noun = form === 'one' ? 'группа' : form === 'few' ? 'группы' : 'групп';
  return count.toLocaleString('ru-RU') + ' ' + noun;
}

export function displayPlanName(name?: string) {
  // After «до» Russian always requires the genitive.
  return name?.replace(/^До ([\d\s]+) каналов?$/u, 'До $1 групп');
}
