import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';

import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { PostRewriteControls } from './post-rewrite-controls';

describe('PostRewriteControls', () => {
  it('rewrites text, shows undo and restores the previous version', async () => {
    setAccessToken('msw.access.token');
    const user = userEvent.setup();
    const onRewritten = vi.fn();
    const onUndo = vi.fn();

    const { rerender } = renderWithProviders(
      <PostRewriteControls
        workspaceId={PERSONAL_WORKSPACE_ID}
        text="Исходный текст"
        onRewritten={onRewritten}
        onUndo={onUndo}
        canUndo={false}
      />,
    );

    await user.click(screen.getByTestId('post-rewrite-button'));
    await waitFor(() => {
      expect(onRewritten).toHaveBeenCalled();
    });
    expect(String(onRewritten.mock.calls[0]?.[0])).toContain('Исходный текст');

    rerender(
      <PostRewriteControls
        workspaceId={PERSONAL_WORKSPACE_ID}
        text="Исходный текст"
        onRewritten={onRewritten}
        onUndo={onUndo}
        canUndo
      />,
    );
    await user.click(screen.getByTestId('post-rewrite-undo'));
    expect(onUndo).toHaveBeenCalled();
  });
});
