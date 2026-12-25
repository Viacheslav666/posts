import { describe, expect, it } from 'vitest';

import { VK_PUBLISH_BLOCKED_MESSAGE, vkPublishBlockReason } from './vk-publish-block';

describe('vkPublishBlockReason', () => {
  it('returns the Russian reason for a VK channel that cannot post', () => {
    const reason = vkPublishBlockReason(
      [
        {
          id: 'ch-1',
          network: 'vk',
          type: 'profile',
          status: 'no_permissions',
          statusReason: 'VK не разрешает публикацию с этим типом подключения. Переподключите канал.',
        },
      ],
      ['ch-1'],
    );
    expect(reason).toBe(VK_PUBLISH_BLOCKED_MESSAGE);
    expect(reason).not.toContain('—');
    expect(reason).not.toContain('Переподключите канал');
  });

  it('keeps the community reason when a group cannot post', () => {
    expect(
      vkPublishBlockReason(
        [
          {
            id: 'group',
            network: 'vk',
            type: 'group',
            status: 'no_permissions',
            statusReason: 'Missing admin rights on the community',
          },
        ],
        ['group'],
      ),
    ).toBe('Missing admin rights on the community');
  });

  it('does not block a classic or community VK channel', () => {
    expect(
      vkPublishBlockReason(
        [{ id: 'group', network: 'vk', status: 'active', statusReason: undefined }],
        ['group'],
      ),
    ).toBeNull();
  });
});
