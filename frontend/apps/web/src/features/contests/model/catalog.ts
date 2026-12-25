export const CONTEST_SUBTITLE = 'Увеличиваем продажи в группах ВКонтакте с помощью конкурсов.';

export type ContestMechanicId =
  | 'roulette'
  | 'guess_number'
  | 'rps'
  | 'battleship'
  | 'mystery_box'
  | 'safe'
  | 'puzzle'
  | 'find_prize'
  | 'predictions'
  | 'winner_picker';

export type CatalogMechanic = {
  id: ContestMechanicId;
  title: string;
  description: string;
  example: string;
};

export type CatalogBanner = {
  id: string;
  title: string;
  description: string;
  contestType: ContestMechanicId;
  themePreset: string;
};

export const CORE_MECHANICS: CatalogMechanic[] = [
  {
    id: 'roulette',
    title: 'Рулетка',
    description: 'Игроки крутят рулетку, шанс выиграть приз.',
    example: 'Комментарий: «Крутить». Бот отвечает, выпал приз или нет.',
  },
  {
    id: 'guess_number',
    title: 'Угадай число',
    description: 'Кто первым отгадает загаданное число, получает приз.',
    example: 'Комментарий: «17». Если число совпало, участник получает приз.',
  },
  {
    id: 'rps',
    title: 'Камень, ножницы, бумага',
    description: 'Игроки обыгрывают бота.',
    example: 'Комментарий: «камень». Бот выбирает ход и объявляет результат.',
  },
  {
    id: 'battleship',
    title: 'Морской бой',
    description: 'Игроки стреляют в ячейки поля, где спрятаны призы.',
    example: 'Комментарий: «B2». Попадание в клетку с призом приносит победу.',
  },
  {
    id: 'mystery_box',
    title: 'Коробка с сюрпризом',
    description: 'Игроки открывают коробки.',
    example: 'Комментарий: «3». Бот открывает коробку и пишет, есть ли приз.',
  },
  {
    id: 'safe',
    title: 'Сейф',
    description: 'Игроки подбирают код к сейфу.',
    example: 'Комментарий: «2580». Верный код открывает сейф.',
  },
  {
    id: 'puzzle',
    title: 'Собери пазл',
    description: 'Игроки собирают пазл.',
    example: 'Комментарий: «подарок». Верное слово закрывает пазл.',
  },
  {
    id: 'find_prize',
    title: 'Угадай где приз',
    description: 'Поиск приза на игровом поле.',
    example: 'Комментарий: «C3». Если клетка верная, приз найден.',
  },
  {
    id: 'predictions',
    title: 'Предсказания',
    description: 'Выбор предмета с предсказанием или призом.',
    example: 'Комментарий: «звезда». Бот присылает предсказание и сообщает о призе.',
  },
  {
    id: 'winner_picker',
    title: 'Выбрать победителя конкурса VK',
    description:
      'Рандомайзер розыгрыша по ссылке на пост VK: проверка лайка, репоста, комментария, подписки на группу, выбор N победителей с протоколом.',
    example: 'Вставьте ссылку вида https://vk.com/wall-1_2, отметьте условия и получите протокол выбора.',
  },
];

export const CURRENT_BANNERS: CatalogBanner[] = [
  {
    id: 'winter_roulette',
    title: 'Зимняя рулетка',
    description: 'Крутите зимнюю рулетку и ловите призы сезона.',
    contestType: 'roulette',
    themePreset: 'winter_roulette',
  },
  {
    id: 'new_year_predictions',
    title: 'Новогодние предсказания',
    description: 'Выберите предмет и получите новогоднее предсказание или приз.',
    contestType: 'predictions',
    themePreset: 'new_year_predictions',
  },
  {
    id: 'gift_hunt',
    title: 'Поиск новогодних подарков',
    description: 'Ищите спрятанные подарки на праздничном поле.',
    contestType: 'find_prize',
    themePreset: 'gift_hunt',
  },
];

export const THEME_PRESETS: CatalogBanner[] = [
  {
    id: 'shooting_range',
    title: 'Конкурс «Тир»',
    description: 'Тир: попадите в цель и заберите приз.',
    contestType: 'battleship',
    themePreset: 'shooting_range',
  },
  {
    id: 'squid_game',
    title: 'Игра в кальмара',
    description: 'Пройдите поле и найдите спрятанный приз.',
    contestType: 'find_prize',
    themePreset: 'squid_game',
  },
  {
    id: 'family_day',
    title: 'День любви, семьи и верности',
    description: 'Семейные предсказания и тёплые призы.',
    contestType: 'predictions',
    themePreset: 'family_day',
  },
  {
    id: 'dice',
    title: 'Кидай кости',
    description: 'Бросок костей решает, кому достанется приз.',
    contestType: 'roulette',
    themePreset: 'dice',
  },
  {
    id: 'spring_predictions',
    title: 'Предсказания на весну',
    description: 'Весенние предсказания для подписчиков.',
    contestType: 'predictions',
    themePreset: 'spring_predictions',
  },
  {
    id: 'may_roulette',
    title: 'Майская рулетка',
    description: 'Майская рулетка с сезонными призами.',
    contestType: 'roulette',
    themePreset: 'may_roulette',
  },
];

export function mechanicById(id: string): CatalogMechanic | undefined {
  return CORE_MECHANICS.find((item) => item.id === id);
}
