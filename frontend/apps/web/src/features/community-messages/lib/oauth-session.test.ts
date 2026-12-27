import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import {
  readImplicitOauthParams,
  resolveCommunityMessagesOauthCallback,
  saveCommunityMessagesOauthSession,
} from './oauth-session';

describe('community messages oauth session', () => {
  beforeEach(() => {
    window.sessionStorage.clear();
    window.location.hash = '';
  });

  afterEach(() => {
    window.sessionStorage.clear();
    window.location.hash = '';
  });

  it('reads a classic implicit access_token', () => {
    window.location.hash = '#access_token=plain-token&state=plain-state';
    expect(readImplicitOauthParams()).toMatchObject({
      accessToken: 'plain-token',
      state: 'plain-state',
      vkGroupId: null,
    });
  });

  it('reads VK community tokens from access_token_<groupId>', () => {
    window.location.hash = '#access_token_501=group-token&expires_in=0';
    expect(readImplicitOauthParams()).toMatchObject({
      accessToken: 'group-token',
      vkGroupId: 501,
      state: null,
    });
  });

  it('selects the saved group token when VK returns several communities', () => {
    saveCommunityMessagesOauthSession({
      workspaceId: 'ws-1',
      state: 'saved-state',
      vkGroupId: 503,
    });
    window.location.hash = '#access_token_501=token-501&access_token_503=token-503&expires_in=0';
    expect(resolveCommunityMessagesOauthCallback()).toMatchObject({
      accessToken: 'token-503',
      vkGroupId: 503,
      state: 'saved-state',
      stateMismatch: false,
    });
  });

  it('falls back to the first group token when the saved group is absent', () => {
    window.location.hash = '#access_token_501=token-501&access_token_777=token-777';
    expect(readImplicitOauthParams(503)).toMatchObject({
      accessToken: 'token-501',
      vkGroupId: 501,
    });
  });

  it('uses session state when VK omits state from the fragment', () => {
    saveCommunityMessagesOauthSession({
      workspaceId: 'ws-1',
      state: 'saved-state',
      vkGroupId: 501,
    });
    window.location.hash = '#access_token_501=group-token&expires_in=0';
    expect(resolveCommunityMessagesOauthCallback()).toMatchObject({
      accessToken: 'group-token',
      state: 'saved-state',
      fragmentState: null,
      stateMismatch: false,
    });
  });

  it('flags a fragment state that does not match the saved session', () => {
    saveCommunityMessagesOauthSession({
      workspaceId: 'ws-1',
      state: 'saved-state',
      vkGroupId: 501,
    });
    window.location.hash = '#access_token_501=group-token&state=other-state';
    expect(resolveCommunityMessagesOauthCallback()).toMatchObject({
      accessToken: 'group-token',
      fragmentState: 'other-state',
      stateMismatch: true,
    });
  });

  it('reads VK fragment errors', () => {
    window.location.hash = '#error=access_denied&error_description=User denied your request';
    expect(readImplicitOauthParams()).toMatchObject({
      error: 'access_denied',
      errorDescription: 'User denied your request',
    });
  });
});
