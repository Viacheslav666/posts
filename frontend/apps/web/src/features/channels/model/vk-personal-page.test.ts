import { describe, expect, it } from 'vitest';

import {
  isVkPersonalPage,
  isVkPersonalPagePublishBlocked,
  needsCommunityAttention,
} from './vk-personal-page';

describe('isVkPersonalPage', () => {
  it('detects a VK profile by type', () => {
    expect(
      isVkPersonalPage({
        network: 'vk',
        type: 'profile',
        externalId: '123',
      }),
    ).toBe(true);
  });

  it('detects a VK personal owner id when type is missing', () => {
    expect(isVkPersonalPage({ network: 'vk', externalId: '12345' })).toBe(true);
  });

  it('does not treat VK communities as personal pages', () => {
    expect(
      isVkPersonalPage({
        network: 'vk',
        type: 'group',
        externalId: '-100',
      }),
    ).toBe(false);
    expect(
      isVkPersonalPage({
        network: 'vk',
        type: 'page',
        externalId: '-200',
      }),
    ).toBe(false);
  });

  it('does not treat other networks as VK personal pages', () => {
    expect(isVkPersonalPage({ network: 'tg', type: 'channel', externalId: '123' })).toBe(false);
  });
});

describe('needsCommunityAttention', () => {
  it('ignores a blocked VK personal page', () => {
    expect(
      needsCommunityAttention({
        network: 'vk',
        type: 'profile',
        status: 'no_permissions',
      }),
    ).toBe(false);
  });

  it('keeps a personal page that needs a real token reconnect', () => {
    expect(
      needsCommunityAttention({
        network: 'vk',
        type: 'profile',
        status: 'reauth_required',
      }),
    ).toBe(true);
  });

  it('still flags a community without publishing rights', () => {
    expect(
      needsCommunityAttention({
        network: 'vk',
        type: 'group',
        status: 'no_permissions',
      }),
    ).toBe(true);
  });
});

describe('isVkPersonalPagePublishBlocked', () => {
  it('is true only for a personal page without publishing rights', () => {
    expect(
      isVkPersonalPagePublishBlocked({
        network: 'vk',
        type: 'profile',
        status: 'no_permissions',
      }),
    ).toBe(true);
    expect(
      isVkPersonalPagePublishBlocked({
        network: 'vk',
        type: 'group',
        status: 'no_permissions',
      }),
    ).toBe(false);
  });
});
