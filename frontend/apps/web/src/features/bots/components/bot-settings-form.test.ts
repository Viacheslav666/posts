import { describe, expect, it } from 'vitest';

import { configFromDraft } from './bot-settings-form';

const draft = {
  text: 'ignored',
  rules: 'цена | Прайс в закрепе',
  commands: 'привет | Здравствуйте',
  buttons: 'Помощь\nКонтакты',
  provider: 'openai',
  model: 'gpt-4o-mini',
  systemPrompt: 'Отвечай кратко',
  apiKey: 'secret-key',
  defaultCity: 'Казань',
  ttsProvider: 'free',
  donorGroupIds: '111, 222',
  communityToken: '',
};

describe('configFromDraft', () => {
  it('writes commentator rules and drops unused text', () => {
    expect(configFromDraft('commentator', { text: 'лишнее', rules: [] }, draft)).toEqual({
      rules: [{ keyword: 'цена', reply: 'Прайс в закрепе' }],
    });
  });

  it('writes chatbot commands and buttons without text', () => {
    expect(configFromDraft('chatbot', { text: 'лишнее' }, draft)).toEqual({
      commands: [{ command: 'привет', reply: 'Здравствуйте' }],
      buttons: ['Помощь', 'Контакты'],
    });
  });
});
