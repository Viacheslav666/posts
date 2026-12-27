import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { CHANNEL_IDS } from '@/mocks/channel-store';
import { failNextCreativeUpdate } from '@/mocks/ord-store';
import { getPost, POST_IDS } from '@/mocks/post-store';
import { PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { clearDraft, loadDraft } from '../model/draft-db';
import { createDefaultPostOptions } from '../model/defaults';
import { EMPTY_DOC } from '../model/types';
import { PostEditor } from './post-editor';

vi.mock('./tip-tap-editor', async () => {
  const { forwardRef, useImperativeHandle } = await import('react');
  return {
    TipTapEditor: forwardRef(function MockTipTapEditor(
      {
        onChange,
        'aria-label': ariaLabel,
      }: {
        onChange: (payload: { html: string; doc: { type: string; content: unknown[] } }) => void;
        'aria-label'?: string;
      },
      ref,
    ) {
      useImperativeHandle(ref, () => ({
        replaceContent: () => undefined,
      }));
      return (
        <textarea
          aria-label={ariaLabel}
          data-testid="mock-tiptap"
          onChange={(event) =>
            onChange({
              html: event.target.value,
              doc: {
                type: 'doc',
                content: [{ type: 'paragraph', content: [{ type: 'text', text: event.target.value }] }],
              },
            })
          }
        />
      );
    }),
  };
});

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
}));

vi.mock('../model/draft-db', async () => {
  const actual = await vi.importActual<typeof import('../model/draft-db')>('../model/draft-db');
  return {
    ...actual,
    loadDraft: vi.fn(actual.loadDraft),
  };
});

describe('PostEditor', () => {
  beforeEach(async () => {
    setAccessToken('msw.access.token');
    await clearDraft(PERSONAL_WORKSPACE_ID, 'test-draft');
    await clearDraft(PERSONAL_WORKSPACE_ID, 'test-draft-ad');
    await clearDraft(PERSONAL_WORKSPACE_ID, 'test-draft-saved');
    await clearDraft(PERSONAL_WORKSPACE_ID, 'new');
    vi.mocked(loadDraft).mockReset();
    vi.mocked(loadDraft).mockImplementation(async () => undefined);
  });

  it('loads channel picker from /channels, variants and preview', async () => {
    renderWithProviders(
      <PostEditor workspaceId={PERSONAL_WORKSPACE_ID} draftId="test-draft" />,
    );

    expect(await screen.findByRole('heading', { name: 'Редактор поста' })).toBeInTheDocument();
    expect(screen.getByLabelText('Сообщества')).toBeInTheDocument();
    expect(screen.getByText('Куда публиковать')).toBeInTheDocument();
    expect(screen.getByLabelText('Предпросмотр')).toBeInTheDocument();
    expect(screen.getByLabelText('Текст поста')).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: 'Общий текст' })).toBeInTheDocument();
    expect(screen.getByTestId('post-editor-columns')).toHaveClass('lg:grid-cols-12');
    expect(screen.getByTestId('editor-main-column')).toBeInTheDocument();
    expect(screen.getByTestId('editor-side-column')).toBeInTheDocument();

    await waitFor(() => {
      expect(screen.getByText('Posts — новости')).toBeInTheDocument();
    });
  });

  it('opens a new post with zero communities selected', async () => {
    renderWithProviders(
      <PostEditor workspaceId={PERSONAL_WORKSPACE_ID} draftId="new" />,
    );

    await waitFor(() => {
      expect(screen.getByText('Posts — новости')).toBeInTheDocument();
    });
    expect(screen.getByText('Выбрано: 0')).toBeInTheDocument();
    const picker = screen.getByLabelText('Сообщества');
    const boxes = picker.querySelectorAll('input[type="checkbox"]');
    expect([...boxes].some((box) => (box as HTMLInputElement).checked)).toBe(false);
    expect(screen.getByPlaceholderText('Поиск сообществ')).toBeInTheDocument();
    expect(screen.queryByPlaceholderText('Поиск каналов')).not.toBeInTheDocument();
    expect(screen.queryByText('Каналы')).not.toBeInTheDocument();
  });

  it('ignores a leftover new-post draft selection and unmatched channel ids', async () => {
    vi.mocked(loadDraft).mockResolvedValue({
      id: 'new',
      workspaceId: PERSONAL_WORKSPACE_ID,
      updatedAt: new Date().toISOString(),
      baseHtml: 'Черновик',
      baseDoc: EMPTY_DOC,
      selectedChannelIds: [CHANNEL_IDS.vkNews, 'missing-channel-id'],
      variants: [],
      previewNetwork: 'tg',
      activeVariant: 'base',
      media: [],
      stringAttachments: [],
      publicationKind: 'post',
      options: createDefaultPostOptions(),
    });

    renderWithProviders(
      <PostEditor workspaceId={PERSONAL_WORKSPACE_ID} draftId="new" />,
    );

    await waitFor(() => {
      expect(screen.getByText('Posts — новости')).toBeInTheDocument();
    });
    expect(screen.getByText('Выбрано: 0')).toBeInTheDocument();
    const picker = screen.getByLabelText('Сообщества');
    const boxes = picker.querySelectorAll('input[type="checkbox"]');
    expect([...boxes].some((box) => (box as HTMLInputElement).checked)).toBe(false);
  });

  it('keeps saved communities when opening an existing draft', async () => {
    vi.mocked(loadDraft).mockResolvedValue({
      id: 'test-draft-saved',
      workspaceId: PERSONAL_WORKSPACE_ID,
      updatedAt: new Date().toISOString(),
      baseHtml: '',
      baseDoc: EMPTY_DOC,
      selectedChannelIds: [CHANNEL_IDS.vkNews],
      variants: [],
      previewNetwork: 'tg',
      activeVariant: 'base',
      media: [],
      stringAttachments: [],
      publicationKind: 'post',
      options: createDefaultPostOptions(),
    });

    renderWithProviders(
      <PostEditor workspaceId={PERSONAL_WORKSPACE_ID} draftId="test-draft-saved" />,
    );

    await waitFor(() => {
      expect(screen.getByText('Выбрано: 1')).toBeInTheDocument();
    });
    const news = screen.getByText('Posts — новости').closest('label')?.querySelector('input');
    expect(news).toBeChecked();
  });

  it('supports keyboard navigation across toolbar and channel search', async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <PostEditor workspaceId={PERSONAL_WORKSPACE_ID} draftId="test-draft" />,
    );

    await screen.findByLabelText('Текст поста');
    await waitFor(() => {
      expect(screen.getByText('Posts — новости')).toBeInTheDocument();
    });
    const search = screen.getByPlaceholderText('Поиск сообществ');
    search.focus();
    expect(search).toHaveFocus();

    await user.tab();
    expect(document.activeElement).toHaveAttribute('type', 'checkbox');

    await user.keyboard(' ');
    await waitFor(() => {
      expect(screen.getByText(/Выбрано:/)).toBeInTheDocument();
    });
  });

  it('blocks publish when text exceeds Telegram limit', async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <PostEditor workspaceId={PERSONAL_WORKSPACE_ID} draftId="test-draft" />,
    );

    await waitFor(() => {
      expect(screen.getByText('Posts — новости')).toBeInTheDocument();
    });
    await user.click(screen.getByText('@posts_news'));
    await screen.findByText('Ошибок нет — можно планировать.');

    const editor = screen.getByTestId('mock-tiptap');
    await user.clear(editor);
    await user.paste('T'.repeat(4097));

    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Опубликовать сейчас' })).toBeDisabled();
  });

  it('shows post options and ad block; blocks schedule without erid (TC-AD-03)', async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <PostEditor workspaceId={PERSONAL_WORKSPACE_ID} draftId="test-draft-ad" />,
    );

    expect(await screen.findByTestId('ad-marking-form')).toBeInTheDocument();
    expect(screen.getByTestId('editor-extra-attachments-toggle')).toHaveAttribute(
      'aria-expanded',
      'false',
    );
    await user.click(screen.getByTestId('editor-extra-attachments-toggle'));
    expect(screen.getByTestId('post-options-panel')).toBeInTheDocument();
    expect(screen.getByTestId('option-donut')).toBeInTheDocument();

    await user.click(screen.getByTestId('ad-is-ad-toggle'));
    expect(await screen.findByTestId('ad-schedule-block')).toBeInTheDocument();
    expect(screen.getByTestId('editor-schedule')).toBeDisabled();
    await user.click(screen.getByTestId('preview-toggle'));
    expect(screen.getByTestId('ad-marking-slot')).toBeInTheDocument();
  });

  it('shows rewrite controls, delete-task-at field and attachment toolbar', async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <PostEditor workspaceId={PERSONAL_WORKSPACE_ID} draftId="test-draft" />,
    );

    expect(await screen.findByTestId('post-rewrite-button')).toHaveTextContent('Рерайт');
    expect(screen.getByTestId('attachment-quick-toolbar')).toBeInTheDocument();
    expect(screen.getByTestId('attachment-quick-photo')).toHaveAttribute('aria-label', 'Фото');
    expect(screen.queryByTestId('option-delete-task-at')).not.toBeInTheDocument();
    await user.click(screen.getByTestId('editor-extra-attachments-toggle'));
    expect(screen.getByTestId('option-delete-task-at')).toBeInTheDocument();
    expect(screen.getByLabelText('Удалить задание в конкретную дату')).toBeInTheDocument();
  });

  it('keeps repost fields above a collapsed extras accordion', async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <PostEditor workspaceId={PERSONAL_WORKSPACE_ID} draftId="test-draft" />,
    );

    await waitFor(() => {
      expect(screen.getByText('Posts — новости')).toBeInTheDocument();
    });
    await user.click(screen.getByText('Posts — новости'));

    const repostUrl = await screen.findByLabelText('Ссылка для репоста');
    const repostComment = screen.getByLabelText('Комментарий к репосту');
    const toggle = screen.getByTestId('editor-extra-attachments-toggle');
    expect(screen.getByText('Ссылка для репоста')).toHaveClass('text-base', 'font-semibold', 'text-primary');
    expect(screen.getByText('Комментарий к репосту')).toHaveClass(
      'text-base',
      'font-semibold',
      'text-primary',
    );
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    expect(screen.getByText('Дополнительные вложения и параметры')).toBeInTheDocument();
    expect(repostUrl.compareDocumentPosition(toggle) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(repostComment.compareDocumentPosition(toggle) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(screen.queryByTestId('vk-string-attachments')).not.toBeInTheDocument();
    expect(screen.queryByTestId('option-poll')).not.toBeInTheDocument();
    expect(screen.queryByTestId('option-buttons')).not.toBeInTheDocument();
    expect(screen.queryByTestId('option-geo')).not.toBeInTheDocument();
    expect(screen.queryByTestId('option-action-button')).not.toBeInTheDocument();

    await user.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByTestId('vk-string-attachments')).toBeInTheDocument();
    expect(screen.getByTestId('option-poll')).toBeInTheDocument();
    expect(screen.getByTestId('option-buttons')).toBeInTheDocument();
    expect(screen.getByTestId('option-geo')).toBeInTheDocument();
    expect(screen.getByTestId('option-action-button')).toBeInTheDocument();
  });

  it('shows the ORD update checkbox checked by default when editing a marked post', async () => {
    const post = getPost(POST_IDS.paused);
    if (!post) throw new Error('paused post missing');
    post.ad = true;
    post.adMarking = { enabled: true, erid: 'test-erid-mock-paused', advertiserName: 'ООО Посты' };

    renderWithProviders(
      <PostEditor workspaceId={PERSONAL_WORKSPACE_ID} postId={POST_IDS.paused} />,
    );

    const checkbox = await screen.findByTestId('ad-update-ord-on-save');
    expect(checkbox.querySelector('input')).toBeChecked();
    expect(screen.getByText('Обновить креатив в ОРД при сохранении')).toBeInTheDocument();
  });

  it('syncs the ORD creative after saving when the checkbox stays checked', async () => {
    const user = userEvent.setup();
    const post = getPost(POST_IDS.paused);
    if (!post) throw new Error('paused post missing');
    post.ad = true;
    post.adMarking = { enabled: true, erid: 'test-erid-mock-paused', advertiserName: 'ООО Посты' };
    const { registerCreative } = await import('@/mocks/ord-store');
    registerCreative({
      workspaceId: PERSONAL_WORKSPACE_ID,
      postId: POST_IDS.paused,
      provider: 'vk_ord',
      ad: {
        advertiserName: 'ООО Посты',
        inn: '7707083893',
        kktuCodes: ['1.1.1'],
        orgType: 'juridical',
        address: 'Москва, ул. Примерная, 1',
        amount: 1500,
        contractAmount: 1500,
      },
    });

    renderWithProviders(
      <PostEditor workspaceId={PERSONAL_WORKSPACE_ID} postId={POST_IDS.paused} />,
    );

    await screen.findByTestId('ad-update-ord-on-save');
    await user.click(screen.getByRole('button', { name: 'Сохранить черновик' }));
    await waitFor(() => {
      expect(screen.getByText('Креатив обновлён в ОРД')).toBeInTheDocument();
    });
  });

  it('shows the ORD error after save when creative update is rejected', async () => {
    const user = userEvent.setup();
    const post = getPost(POST_IDS.paused);
    if (!post) throw new Error('paused post missing');
    post.ad = true;
    post.adMarking = { enabled: true, erid: 'test-erid-mock-paused', advertiserName: 'ООО Посты' };
    const { registerCreative } = await import('@/mocks/ord-store');
    registerCreative({
      workspaceId: PERSONAL_WORKSPACE_ID,
      postId: POST_IDS.paused,
      provider: 'vk_ord',
      ad: {
        advertiserName: 'ООО Посты',
        inn: '7707083893',
        kktuCodes: ['1.1.1'],
        orgType: 'juridical',
        address: 'Москва, ул. Примерная, 1',
        amount: 1500,
        contractAmount: 1500,
      },
    });
    failNextCreativeUpdate('VK ORD HTTP 400: {"error":"kktu is required"}');

    renderWithProviders(
      <PostEditor workspaceId={PERSONAL_WORKSPACE_ID} postId={POST_IDS.paused} />,
    );

    await screen.findByTestId('ad-update-ord-on-save');
    await user.click(screen.getByRole('button', { name: 'Сохранить черновик' }));
    await waitFor(() => {
      expect(screen.getByText('Не удалось обновить креатив в ОРД')).toBeInTheDocument();
    });
    expect(screen.getByText('VK ORD HTTP 400: {"error":"kktu is required"}')).toBeInTheDocument();
  });
});
