export type VkBotType = {
  id: string;
  title: string;
  description: string;
  combinable: boolean;
  keyboardBadge: boolean;
  eventTypes: string[];
  defaultConfig: Record<string, unknown>;
};

export type VkBotConfig = {
  id: string;
  workspaceId: string;
  channelId: string;
  channelTitle?: string | null;
  botType: string;
  botTitle: string;
  enabled: boolean;
  config: Record<string, unknown>;
  hasCommunityToken: boolean;
  confirmationCode?: string | null;
  webhookUrl?: string | null;
  lastEventAt?: string | null;
  lastError?: string | null;
  createdAt: string;
  updatedAt: string;
};

export type VkBotEventLog = {
  id: string;
  configId?: string | null;
  eventId?: string | null;
  eventType: string;
  botType?: string | null;
  status: string;
  message?: string | null;
  createdAt: string;
};

export const BOT_TYPE_ORDER = [
  'first_comment',
  'vk_stories',
  'ai_assistant',
  'commentator',
  'chatbot',
  'anon_chat',
  'wikipedia',
  'weather_bot',
  'voice_bot',
  'fact_bot',
  'meme_bot',
] as const;
