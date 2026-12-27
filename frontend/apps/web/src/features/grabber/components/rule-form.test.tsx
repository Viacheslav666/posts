import { http, HttpResponse } from 'msw';
import { server } from '@/mocks/server';
import { fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { CHANNEL_IDS } from '@/mocks/channel-store';
import { getRule, listRules, resetGrabberStore, RULE_IDS } from '@/mocks/grabber-store';
import { DEFAULT_PROJECT_ID, PERSONAL_WORKSPACE_ID } from '@/mocks/workspace-store';
import { setAccessToken } from '@/shared/api-client';
import { renderWithProviders } from '@/test/render';

import { AutoModeWarning } from './auto-mode-warning';
import { RuleForm } from './rule-form';

const push = vi.fn();

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push, replace: vi.fn(), prefetch: vi.fn() }),
  useParams: () => ({ workspace: PERSONAL_WORKSPACE_ID }),
}));

const channels = [
  {
    id: CHANNEL_IDS.vkNews,
    workspaceId: PERSONAL_WORKSPACE_ID,
    network: 'vk' as const,
    title: 'Posts — новости',
    status: 'active' as const,
  },
];

describe('RuleForm (FE-14)', () => {
  beforeEach(() => {
    resetGrabberStore();
    setAccessToken('msw.access.token');
    push.mockReset();
  });

  it('defaults publish_mode to moderate and requires legal checkbox (TC-GRAB-08b/07)', async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <RuleForm
        workspaceId={PERSONAL_WORKSPACE_ID}
        project={{ id: DEFAULT_PROJECT_ID, workspaceId: PERSONAL_WORKSPACE_ID, name: 'Основной' }}
        channels={channels}
      />,
    );

    expect(screen.getByTestId('grabber-publish-mode')).toHaveTextContent(/модерац/i);

    await user.type(screen.getByTestId('grabber-rule-name'), 'Тест правило');
    await user.type(screen.getByTestId('grabber-source-ids'), '-123, club_demo');
    await user.click(screen.getByTestId('grabber-rule-submit'));

    await waitFor(() => {
      expect(screen.getByText(/Нужно подтвердить ответственность/i)).toBeInTheDocument();
    });
  });

  it('creates rule after responsibility checkbox (TC-GRAB-01)', async () => {
    const user = userEvent.setup();
    const before = listRules({
      workspaceId: PERSONAL_WORKSPACE_ID,
      projectId: DEFAULT_PROJECT_ID,
    }).length;

    renderWithProviders(
      <RuleForm
        workspaceId={PERSONAL_WORKSPACE_ID}
        project={{ id: DEFAULT_PROJECT_ID, workspaceId: PERSONAL_WORKSPACE_ID, name: 'Основной' }}
        channels={channels}
      />,
    );

    await user.type(screen.getByTestId('grabber-rule-name'), 'VK grabber');
    await user.type(screen.getByTestId('grabber-source-ids'), '-123456');
    await user.click(screen.getByTestId('grabber-responsibility'));
    await user.click(screen.getByTestId('grabber-rule-submit'));

    await waitFor(() => {
      const after = listRules({
        workspaceId: PERSONAL_WORKSPACE_ID,
        projectId: DEFAULT_PROJECT_ID,
      }).length;
      expect(after).toBeGreaterThan(before);
    });
  });

  it('submits one grabber with 30 groups and three sources when enabled', async () => {
    const requests: unknown[] = [];
    server.use(
      http.get('*/api/v1/ingest/mode-matrix', () =>
        HttpResponse.json({ multiTargetEnabled: true, modes: [], intervalDisables: [] }),
      ),
      http.post('*/api/v1/workspaces/:workspace/projects/:project/ingest/rules', async ({ request }) => {
        requests.push(await request.json());
        return HttpResponse.json({ id: 'saved' }, { status: 201 });
      }),
    );
    const groups = Array.from({ length: 30 }, (_, index) => ({
      ...channels[0]!,
      id: '019a0000-0001-7000-8000-' + String(index).padStart(12, '0'),
      title: 'Группа ' + index,
    }));
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(true);
    try {
      renderWithProviders(
        <RuleForm
          workspaceId={PERSONAL_WORKSPACE_ID}
          project={{ id: DEFAULT_PROJECT_ID, workspaceId: PERSONAL_WORKSPACE_ID, name: 'Основной' }}
          channels={groups}
        />,
      );
      fireEvent.click(await screen.findByText(/Группы для публикации/));
      fireEvent.click(screen.getByText('Выбрать все найденные (30)'));
      expect(screen.getByText(/Выбрано 30/)).toBeInTheDocument();
      fireEvent.change(screen.getByTestId('grabber-rule-name'), { target: { value: 'Новости' } });
      fireEvent.change(screen.getByTestId('grabber-source-ids'), { target: { value: '-123456, -123457, -123458' } });
      fireEvent.click(screen.getByTestId('grabber-responsibility'));
      fireEvent.click(screen.getByTestId('grabber-rule-submit'));
      await waitFor(() => expect(requests).toHaveLength(1));
      expect(requests[0]).toMatchObject({
        targetChannelIds: groups.map((group) => group.id),
        config: { sourceIds: ['-123456', '-123457', '-123458'] },
      });
      expect(requests[0]).not.toHaveProperty('targetChannelId');
    } finally {
      confirm.mockRestore();
    }
  });

  it('renders auto-publish warning component when visible', () => {
    const { rerender } = renderWithProviders(<AutoModeWarning visible={false} />);
    expect(screen.queryByTestId('grabber-auto-warning')).not.toBeInTheDocument();
    rerender(<AutoModeWarning visible />);
    expect(screen.getByTestId('grabber-auto-warning')).toBeInTheDocument();
  });

  it('renders FE-17 settings groups including VK publish options and copyright warning', async () => {
    renderWithProviders(
      <RuleForm
        workspaceId={PERSONAL_WORKSPACE_ID}
        project={{ id: DEFAULT_PROJECT_ID, workspaceId: PERSONAL_WORKSPACE_ID, name: 'Основной' }}
        channels={channels}
      />,
    );

    expect(screen.getByTestId('grabber-section-filters')).toBeInTheDocument();
    expect(screen.getByTestId('grabber-section-strip')).toBeInTheDocument();
    expect(screen.getByTestId('grabber-section-replacements')).toBeInTheDocument();
    expect(screen.getByTestId('grabber-section-schedule')).toBeInTheDocument();
    expect(screen.getByText('Разброс между группами (мин)')).toBeInTheDocument();
    expect(screen.getByTestId('grabber-group-stagger-min')).toHaveValue(3);
    expect(screen.getByTestId('grabber-group-stagger-max')).toHaveValue(5);
    expect(screen.getByTestId('grabber-section-limits')).toBeInTheDocument();
    expect(screen.getByTestId('grabber-section-first-comment')).toBeInTheDocument();
    expect(screen.getByTestId('grabber-section-attached')).toBeInTheDocument();
    expect(screen.getByTestId('grabber-section-vk-publish')).toBeInTheDocument();
    expect(screen.getByTestId('grabber-only-these')).toBeInTheDocument();
    expect(screen.getByTestId('grabber-copyright-warning')).toHaveTextContent(/авторск/i);
    expect(screen.getByTestId('grabber-action-button-title')).toBeDisabled();
    expect(screen.getByTestId('grabber-action-button-hint')).toHaveTextContent(
      'Скоро: требует проверки на VK',
    );
    expect(screen.queryByTestId('pending-feature-notice')).not.toBeInTheDocument();
  });

  it('shows the group-id help link and disables interval in postponed mode', async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <RuleForm
        workspaceId={PERSONAL_WORKSPACE_ID}
        project={{ id: DEFAULT_PROJECT_ID, workspaceId: PERSONAL_WORKSPACE_ID, name: 'Основной' }}
        channels={channels}
      />,
    );

    expect(screen.getByTestId('grabber-postponed-repost-unavailable')).toHaveTextContent(
      'Скоро: требует проверки на VK',
    );
    expect(screen.getByTestId('grabber-source-id-help')).toHaveTextContent('Как узнать ID группы?');
    expect(screen.getByTestId('grabber-target-mode')).toHaveTextContent(/Сразу на стену \(пост\)/);
    expect(screen.getByTestId('grabber-mode-capabilities')).toHaveAttribute('data-interval', 'true');
    expect(screen.getByTestId('grabber-max-age-days')).toHaveValue(60);
    expect(screen.getByTestId('grabber-notify-on-error')).toBeChecked();

    await user.click(screen.getByTestId('grabber-target-mode'));
    await user.click(await screen.findByRole('option', { name: 'В отложенные записи VK (пост)' }));

    expect(screen.getByTestId('grabber-min-interval')).toBeDisabled();
    expect(screen.getByTestId('grabber-min-interval-hint')).toHaveTextContent(
      'Интервал между постами недоступен в отложенных записях VK',
    );
    expect(screen.getByTestId('grabber-mode-capabilities')).toHaveAttribute('data-interval', 'false');
    expect(screen.getByTestId('grabber-mode-capabilities')).toHaveAttribute('data-action-button', 'false');
    expect(screen.getByTestId('grabber-mode-capabilities')).toHaveAttribute('data-first-comment', 'false');
    expect(screen.getByTestId('grabber-mode-capabilities')).toHaveAttribute(
      'data-comment-attachments',
      'false',
    );
    expect(screen.getByTestId('grabber-mode-capabilities')).toHaveAttribute('data-scheduled-delete', 'false');
  });

  it('validates user attachments syntax and saves media settings', async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <RuleForm
        workspaceId={PERSONAL_WORKSPACE_ID}
        project={{ id: DEFAULT_PROJECT_ID, workspaceId: PERSONAL_WORKSPACE_ID, name: 'Основной' }}
        channels={channels}
      />,
    );

    expect(screen.getByText(/Публичные видео до 50 МБ/i)).toBeInTheDocument();
    await user.type(screen.getByTestId('grabber-rule-name'), 'Media rule');
    await user.type(screen.getByTestId('grabber-source-ids'), '-123456');
    await user.click(screen.getByTestId('grabber-responsibility'));
    await user.type(screen.getByTestId('grabber-user-attachments'), 'photo-1_2, picture');
    await user.click(screen.getByTestId('grabber-rule-submit'));

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/Некорректное вложение/i);
    });
    expect(push).not.toHaveBeenCalled();

    await user.clear(screen.getByTestId('grabber-user-attachments'));
    await user.type(screen.getByTestId('grabber-user-attachments'), 'photo-1_2');
    await user.click(screen.getByTestId('grabber-reupload-video'));
    await user.click(screen.getByTestId('grabber-skip-no-visual-media'));
    await user.click(screen.getByTestId('grabber-rule-submit'));

    await waitFor(() => expect(push).toHaveBeenCalled());
    const saved = listRules({ workspaceId: PERSONAL_WORKSPACE_ID, projectId: DEFAULT_PROJECT_ID }).find(
      (rule) => rule.name === 'Media rule',
    );
    expect(saved?.config?.transform).toMatchObject({
      user_attachments: 'photo-1_2',
      reupload_video: true,
    });
    expect(saved?.config?.filters).toMatchObject({ skip_if_no_visual_media: true });
  });

  it('saves with configVersion after a background grabber run bumped JPA version', async () => {
    const user = userEvent.setup();
    const stored = getRule(RULE_IDS.vkActive);
    expect(stored).toBeDefined();
    stored!.version = 9;
    stored!.configVersion = 3;

    const patches: Array<{ version?: number }> = [];
    server.use(
      http.patch('*/api/v1/ingest/rules/:ruleId', async ({ request }) => {
        const body = (await request.json()) as { version?: number };
        patches.push(body);
        stored!.configVersion = (stored!.configVersion ?? 1) + 1;
        stored!.version = (stored!.version ?? 1) + 1;
        return HttpResponse.json(stored);
      }),
    );

    renderWithProviders(
      <RuleForm
        workspaceId={PERSONAL_WORKSPACE_ID}
        project={{ id: DEFAULT_PROJECT_ID, workspaceId: PERSONAL_WORKSPACE_ID, name: 'Основной' }}
        channels={channels}
        rule={stored}
      />,
    );

    await user.click(screen.getByTestId('grabber-rule-submit'));

    await waitFor(() => expect(patches).toHaveLength(1));
    expect(patches[0]?.version).toBe(3);
    expect(push).toHaveBeenCalled();
  });

  it('shows a Russian toast and refreshes configVersion after 409', async () => {
    const user = userEvent.setup();
    const stored = getRule(RULE_IDS.vkActive);
    expect(stored).toBeDefined();
    stored!.version = 4;
    stored!.configVersion = 1;

    let patchCount = 0;
    let conflictOnce = true;
    server.use(
      http.get('*/api/v1/ingest/rules/:ruleId', () => HttpResponse.json(stored)),
      http.patch('*/api/v1/ingest/rules/:ruleId', async ({ request }) => {
        const body = (await request.json()) as { version?: number };
        patchCount += 1;
        if (conflictOnce) {
          conflictOnce = false;
          stored!.configVersion = 2;
          stored!.version = 5;
          return HttpResponse.json(
            {
              title: 'Conflict',
              detail: 'Rule version mismatch',
              status: 409,
              code: 'optimistic_lock_conflict',
            },
            { status: 409, headers: { 'Content-Type': 'application/problem+json' } },
          );
        }
        expect(body.version).toBe(2);
        stored!.configVersion = (stored!.configVersion ?? 1) + 1;
        return HttpResponse.json(stored);
      }),
    );

    renderWithProviders(
      <RuleForm
        workspaceId={PERSONAL_WORKSPACE_ID}
        project={{ id: DEFAULT_PROJECT_ID, workspaceId: PERSONAL_WORKSPACE_ID, name: 'Основной' }}
        channels={channels}
        rule={{ ...stored!, configVersion: 1, version: 4 }}
      />,
    );

    await user.click(screen.getByTestId('grabber-rule-submit'));

    expect(
      await screen.findByText('Настройки правила обновились. Страница обновлена, попробуйте сохранить ещё раз.'),
    ).toBeInTheDocument();
    expect(screen.queryByText('Rule version mismatch')).not.toBeInTheDocument();

    await waitFor(() => expect(stored!.configVersion).toBe(2));
    await waitFor(async () => {
      if (push.mock.calls.length === 0) {
        await user.click(screen.getByTestId('grabber-rule-submit'));
      }
      expect(push).toHaveBeenCalled();
    });
    expect(patchCount).toBeGreaterThanOrEqual(2);
  });
});
