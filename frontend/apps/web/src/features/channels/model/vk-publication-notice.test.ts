import { expect, it } from 'vitest';

import { vkPublicationNotice } from './vk-publication-notice';

it('separates missing data, unconfirmed permissions, suspension and old waiting posts', () => {
  expect(vkPublicationNotice()).toBe('vkUnknown');
  expect(vkPublicationNotice({ scopesConfirmed: false })).toBe('vkUnconfirmed');
  expect(vkPublicationNotice({ publishingPaused: true, scopesConfirmed: false })).toBe('vkPaused');
  expect(vkPublicationNotice({ reauthRecommended: true, publishingPaused: true })).toBe(
    'vkReconnect',
  );
  expect(vkPublicationNotice({ scopesConfirmed: true, waitingPermissionsCount: 3 })).toBeNull();
});
