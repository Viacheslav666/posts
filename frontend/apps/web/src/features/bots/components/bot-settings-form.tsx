'use client';

import { Button } from '@posts/ui';
import { useMemo, useState } from 'react';

import type { VkBotConfig } from '../model/types';

type BotSettingsFormProps = {
  config: VkBotConfig;
  saving: boolean;
  onSave: (payload: { config: Record<string, unknown>; communityToken?: string }) => void;
};

export function BotSettingsForm({ config, saving, onSave }: BotSettingsFormProps) {
  const initial = useMemo(() => draftFromConfig(config), [config]);
  const [draft, setDraft] = useState(initial);

  return (
    <form
      className="mt-3 space-y-3"
      data-testid={`bots-settings-${config.id}`}
      onSubmit={(event) => {
        event.preventDefault();
        onSave({
          config: configFromDraft(config.botType, config.config, draft),
          communityToken: draft.communityToken.trim() || undefined,
        });
      }}
    >
      {config.botType === 'first_comment' ? (
        <label className="block text-sm">
          Текст первого комментария
          <textarea
            className="mt-1 w-full rounded-md border border-border bg-background px-2 py-2 text-sm"
            rows={3}
            data-testid={`bots-settings-text-${config.id}`}
            value={draft.text}
            onChange={(event) => setDraft({ ...draft, text: event.target.value })}
          />
        </label>
      ) : null}
      {config.botType === 'commentator' ? (
        <label className="block text-sm">
          Правила: ключевое слово | ответ, по одному в строке
          <textarea
            className="mt-1 w-full rounded-md border border-border bg-background px-2 py-2 text-sm"
            rows={4}
            data-testid={`bots-settings-rules-${config.id}`}
            value={draft.rules}
            onChange={(event) => setDraft({ ...draft, rules: event.target.value })}
          />
        </label>
      ) : null}
      {config.botType === 'chatbot' ? (
        <>
          <label className="block text-sm">
            Команды: команда | ответ, по одной в строке
            <textarea
              className="mt-1 w-full rounded-md border border-border bg-background px-2 py-2 text-sm"
              rows={4}
              data-testid={`bots-settings-commands-${config.id}`}
              value={draft.commands}
              onChange={(event) => setDraft({ ...draft, commands: event.target.value })}
            />
          </label>
          <label className="block text-sm">
            Кнопки, по одной в строке
            <textarea
              className="mt-1 w-full rounded-md border border-border bg-background px-2 py-2 text-sm"
              rows={3}
              data-testid={`bots-settings-buttons-${config.id}`}
              value={draft.buttons}
              onChange={(event) => setDraft({ ...draft, buttons: event.target.value })}
            />
          </label>
        </>
      ) : null}
      {config.botType === 'ai_assistant' ? (
        <>
          <label className="block text-sm">
            Провайдер
            <input
              className="mt-1 w-full rounded-md border border-border bg-background px-2 py-2 text-sm"
              data-testid={`bots-settings-provider-${config.id}`}
              value={draft.provider}
              onChange={(event) => setDraft({ ...draft, provider: event.target.value })}
            />
          </label>
          <label className="block text-sm">
            Модель
            <input
              className="mt-1 w-full rounded-md border border-border bg-background px-2 py-2 text-sm"
              data-testid={`bots-settings-model-${config.id}`}
              value={draft.model}
              onChange={(event) => setDraft({ ...draft, model: event.target.value })}
            />
          </label>
          <label className="block text-sm">
            Системный промпт
            <textarea
              className="mt-1 w-full rounded-md border border-border bg-background px-2 py-2 text-sm"
              rows={3}
              data-testid={`bots-settings-prompt-${config.id}`}
              value={draft.systemPrompt}
              onChange={(event) => setDraft({ ...draft, systemPrompt: event.target.value })}
            />
          </label>
          <label className="block text-sm">
            API ключ
            <input
              type="password"
              autoComplete="off"
              className="mt-1 w-full rounded-md border border-border bg-background px-2 py-2 text-sm"
              data-testid={`bots-settings-apikey-${config.id}`}
              placeholder={config.config.hasApiKey ? 'Ключ сохранён, оставьте пустым чтобы не менять' : 'Необязательно'}
              value={draft.apiKey}
              onChange={(event) => setDraft({ ...draft, apiKey: event.target.value })}
            />
          </label>
        </>
      ) : null}
      {config.botType === 'weather_bot' ? (
        <label className="block text-sm">
          Город по умолчанию
          <input
            className="mt-1 w-full rounded-md border border-border bg-background px-2 py-2 text-sm"
            data-testid={`bots-settings-city-${config.id}`}
            value={draft.defaultCity}
            onChange={(event) => setDraft({ ...draft, defaultCity: event.target.value })}
          />
        </label>
      ) : null}
      {config.botType === 'voice_bot' ? (
        <label className="block text-sm">
          TTS провайдер
          <input
            className="mt-1 w-full rounded-md border border-border bg-background px-2 py-2 text-sm"
            data-testid={`bots-settings-tts-${config.id}`}
            value={draft.ttsProvider}
            onChange={(event) => setDraft({ ...draft, ttsProvider: event.target.value })}
          />
        </label>
      ) : null}
      {config.botType === 'meme_bot' ? (
        <label className="block text-sm">
          ID сообществ-доноров, через запятую
          <input
            className="mt-1 w-full rounded-md border border-border bg-background px-2 py-2 text-sm"
            data-testid={`bots-settings-donors-${config.id}`}
            value={draft.donorGroupIds}
            onChange={(event) => setDraft({ ...draft, donorGroupIds: event.target.value })}
          />
        </label>
      ) : null}
      <label className="block text-sm">
        Токен сообщества
        <input
          type="password"
          autoComplete="off"
          className="mt-1 w-full rounded-md border border-border bg-background px-2 py-2 text-sm"
          data-testid={`bots-settings-token-${config.id}`}
          placeholder={config.hasCommunityToken ? 'Токен сохранён, оставьте пустым чтобы не менять' : 'Необязательно'}
          value={draft.communityToken}
          onChange={(event) => setDraft({ ...draft, communityToken: event.target.value })}
        />
      </label>
      <Button type="submit" disabled={saving} data-testid={`bots-settings-save-${config.id}`}>
        Сохранить
      </Button>
    </form>
  );
}

type SettingsDraft = {
  text: string;
  rules: string;
  commands: string;
  buttons: string;
  provider: string;
  model: string;
  systemPrompt: string;
  apiKey: string;
  defaultCity: string;
  ttsProvider: string;
  donorGroupIds: string;
  communityToken: string;
};

function draftFromConfig(config: VkBotConfig): SettingsDraft {
  return {
    text: String(config.config.text ?? ''),
    rules: pairsToText(config.config.rules, 'keyword', 'reply'),
    commands: pairsToText(config.config.commands, 'command', 'reply'),
    buttons: listToLines(config.config.buttons),
    provider: String(config.config.provider ?? 'openai'),
    model: String(config.config.model ?? 'gpt-4o-mini'),
    systemPrompt: String(config.config.systemPrompt ?? ''),
    apiKey: '',
    defaultCity: String(config.config.defaultCity ?? 'Москва'),
    ttsProvider: String(config.config.ttsProvider ?? 'free'),
    donorGroupIds: listToCsv(config.config.donorGroupIds),
    communityToken: '',
  };
}

export function configFromDraft(
  botType: string,
  previous: Record<string, unknown>,
  draft: SettingsDraft,
): Record<string, unknown> {
  const next: Record<string, unknown> = { ...previous };
  delete next.apiKey;
  delete next.communityToken;
  if (botType !== 'first_comment') {
    delete next.text;
  }
  switch (botType) {
    case 'first_comment':
      next.text = draft.text;
      break;
    case 'commentator':
      next.rules = textToPairs(draft.rules, 'keyword', 'reply');
      break;
    case 'chatbot':
      next.commands = textToPairs(draft.commands, 'command', 'reply');
      next.buttons = linesToList(draft.buttons);
      break;
    case 'ai_assistant':
      next.provider = draft.provider.trim() || 'openai';
      next.model = draft.model.trim() || 'gpt-4o-mini';
      next.systemPrompt = draft.systemPrompt;
      if (draft.apiKey.trim()) {
        next.apiKey = draft.apiKey.trim();
      }
      break;
    case 'weather_bot':
      next.defaultCity = draft.defaultCity.trim() || 'Москва';
      break;
    case 'voice_bot':
      next.ttsProvider = draft.ttsProvider.trim() || 'free';
      break;
    case 'meme_bot':
      next.donorGroupIds = csvToList(draft.donorGroupIds);
      break;
    default:
      break;
  }
  return next;
}

function pairsToText(value: unknown, leftKey: string, rightKey: string): string {
  if (!Array.isArray(value)) {
    return '';
  }
  return value
    .map((item) => {
      if (!item || typeof item !== 'object') {
        return '';
      }
      const row = item as Record<string, unknown>;
      return `${String(row[leftKey] ?? '')} | ${String(row[rightKey] ?? '')}`;
    })
    .filter((line) => line !== ' | ')
    .join('\n');
}

function textToPairs(text: string, leftKey: string, rightKey: string): Array<Record<string, string>> {
  return text
    .split('\n')
    .map((line) => line.trim())
    .filter(Boolean)
    .map((line) => {
      const [left, ...rest] = line.split('|');
      return { [leftKey]: left.trim(), [rightKey]: rest.join('|').trim() };
    })
    .filter((row) => row[leftKey] && row[rightKey]);
}

function listToLines(value: unknown): string {
  if (!Array.isArray(value)) {
    return '';
  }
  return value.map((item) => String(item)).filter(Boolean).join('\n');
}

function linesToList(text: string): string[] {
  return text
    .split('\n')
    .map((line) => line.trim())
    .filter(Boolean);
}

function listToCsv(value: unknown): string {
  if (Array.isArray(value)) {
    return value.map((item) => String(item)).filter(Boolean).join(', ');
  }
  return typeof value === 'string' ? value : '';
}

function csvToList(text: string): string[] {
  return text
    .split(/[,\s]+/)
    .map((item) => item.trim())
    .filter(Boolean);
}
