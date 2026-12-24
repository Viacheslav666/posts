import { describe, expect, it } from 'vitest';

import { postToDraft, textToDoc } from './post-to-draft';

describe('postToDraft', () => {
  it('maps a scheduled post into the editor draft', () => {
    const draft = postToDraft(
      {
        id: 'post-1',
        workspaceId: 'ws-1',
        title: 'Дайджест',
        status: 'scheduled',
        scheduledAt: '2026-12-25T10:00:00.000Z',
        timezone: 'Europe/Moscow',
        version: 3,
        ad: false,
        baseContent: { text: 'Привет', mediaIds: ['media-1'], stringAttachments: ['photo-1_2'] },
        variants: [
          {
            id: 'v1',
            channelId: 'ch-1',
            network: 'vk',
            content: { text: 'Привет VK' },
          },
        ],
      },
      'ws-1',
    );

    expect(draft.options.title).toBe('Дайджест');
    expect(draft.baseHtml).toBe('Привет');
    expect(draft.selectedChannelIds).toEqual(['ch-1']);
    expect(draft.media[0]?.mediaId).toBe('media-1');
    expect(draft.stringAttachments).toEqual(['photo-1_2']);
    expect(draft.variants[0]?.overridden).toBe(true);
  });

  it('builds a paragraph doc from plain text', () => {
    expect(textToDoc('строка')).toEqual({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text: 'строка' }] }],
    });
  });

  it('drops markup, including an incomplete tag, when building the editor doc', () => {
    expect(textToDoc('hello <b>world</b>')).toEqual({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text: 'hello world' }] }],
    });
    expect(textToDoc('safe <script')).toEqual({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text: 'safe ' }] }],
    });
  });
});
