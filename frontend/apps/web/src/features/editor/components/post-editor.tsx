'use client';

import type { CreatePostRequest, OrdProvider, UpdatePostRequest } from '@posts/api-client';
import {
  hasBlockingValidationErrors,
  stripTags,
  unicodeLength,
  validateCanonicalHtml,
  type NetworkId,
  type TiptapNode,
} from '@posts/domain';
import { Button, toast } from '@posts/ui';
import { useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useRouter } from 'next/navigation';
import { useTranslations } from 'next-intl';

import {
  useWorkspaceChannels,
  type EditorChannelOption,
} from '@/features/channels/hooks/use-workspace-channels';
import { vkPublishBlockReason } from '@/features/channels/model/vk-publish-block';
import { useOrdConnections } from '@/features/ord/hooks/use-ord-queries';
import {
  type AdFieldErrors,
  mapServerAdErrors,
} from '@/features/ord/lib/ad-marking-validation';
import {
  EditorMediaBlock,
  type EditorMediaBlockHandle,
} from '@/features/media/components/editor-media-block';
import { PlanLimitPaywall } from '@/features/billing/components/plan-limit-paywall';
import { isValidInn } from '@/shared/lib/inn';
import { isBillingFrozen, isPlanLimitExceeded } from '@/shared/lib/errors';
import { useCan } from '@/shared/hooks/use-can';
import { queryKeys } from '@/shared/api-client';

import { postStatusLabelRu } from '@/features/posts/model/status-labels';
import { getPost } from '@/features/posts/api/posts-api';
import { createPost, registerPostOrd, updatePost, updatePostOrdCreative } from '../api/posts-api';
import { publishPostNow } from '@/features/posts/api/posts-api';
import { postToDraft } from '../lib/post-to-draft';

async function pollPublicationStatus(postId: string, onTerminal: (status: string) => void) {
  for (let attempt = 0; attempt < 8; attempt += 1) {
    await new Promise((resolve) => setTimeout(resolve, 2000));
    try {
      const fresh = await getPost(postId);
      if (
        fresh.status === 'published' ||
        fresh.status === 'partially_published' ||
        fresh.status === 'failed'
      ) {
        onTerminal(fresh.status);
        return;
      }
    } catch {
      return;
    }
  }
}

import { toTextCapabilities, useNetworkCapabilities } from '../hooks/use-network-capabilities';
import { useDraftAutosave } from '../hooks/use-draft-autosave';
import { shouldClearDeleteAfterOnAdAutoOff } from '../lib/ad-delete-after-manual';
import {
  publishAtForUnpinCheck,
  resolvePublishAtIso,
  sanitizeVariantOptions,
  validateUnpinAt,
} from '../lib/post-variant-options';
import { validateRecurrenceTimes } from '../lib/recurrence-times';
import { invalidVkStringAttachments } from '../lib/vk-string-attachments';
import { createDefaultPostOptions } from '../model/defaults';
import { loadDraft } from '../model/draft-db';
import { textToDoc } from '../lib/post-to-draft';
import { EMPTY_DOC, type EditorDraft, type EditorVariant } from '../model/types';

import { AdMarkingForm } from './ad-marking-form';
import {
  AttachmentQuickToolbar,
  focusEditorSection,
  type AttachmentQuickAction,
} from './attachment-quick-toolbar';
import { AutosaveIndicator } from './autosave-indicator';
import { ChannelPicker } from './channel-picker';
import { CollapsiblePreview } from './collapsible-preview';
import { PostOptionsPanel, RepostFields } from './post-options-panel';
import { PostRewriteControls } from './post-rewrite-controls';
import { PreviewPanel } from './preview-panel';
import { TipTapEditor, type TipTapEditorHandle } from './tip-tap-editor';
import { ValidationPanel } from './validation-panel';
import { VariantTabs } from './variant-tabs';
import { VkStringAttachmentsField } from './vk-string-attachments-field';

type PostEditorProps = {
  workspaceId: string;
  draftId?: string;
  postId?: string;
};

function editingVariantDoc(draft: EditorDraft): TiptapNode | null {
  if (draft.activeVariant === 'base') {
    return draft.baseDoc;
  }
  const variant = draft.variants.find((item) => item.network === draft.activeVariant);
  return variant?.overridden ? variant.doc : (draft.baseDoc ?? EMPTY_DOC);
}

function createDraft(workspaceId: string, draftId: string): EditorDraft {
  return {
    id: draftId,
    workspaceId,
    updatedAt: new Date().toISOString(),
    baseHtml: '',
    baseDoc: EMPTY_DOC,
    selectedChannelIds: [],
    variants: [],
    previewNetwork: 'tg',
    activeVariant: 'base',
    media: [],
    stringAttachments: [],
    publicationKind: 'post',
    options: createDefaultPostOptions(),
  };
}

function normalizeDraft(draft: EditorDraft, workspaceId: string, draftId: string): EditorDraft {
  return {
    ...createDraft(workspaceId, draftId),
    ...draft,
    selectedChannelIds: Array.isArray(draft.selectedChannelIds) ? draft.selectedChannelIds : [],
    media: draft.media ?? [],
    stringAttachments: draft.stringAttachments ?? [],
    publicationKind: draft.publicationKind ?? 'post',
    options: {
      ...createDefaultPostOptions(),
      ...(draft.options ?? {}),
      variant: {
        ...createDefaultPostOptions().variant,
        ...(draft.options?.variant ?? {}),
      },
      ad: {
        ...createDefaultPostOptions().ad,
        ...(draft.options?.ad ?? {}),
      },
      recurrence: {
        ...createDefaultPostOptions().recurrence,
        ...(draft.options?.recurrence ?? {}),
      },
    },
  };
}

function networksFromSelection(
  channelIds: string[],
  channels: EditorChannelOption[],
): NetworkId[] {
  const set = new Set<NetworkId>();
  for (const id of channelIds) {
    const channel = channels.find((item) => item.id === id);
    if (channel) {
      set.add(channel.network);
    }
  }
  return [...set];
}

function buildCreateRequest(
  draft: EditorDraft,
  channels: EditorChannelOption[],
  mode: 'draft' | 'schedule' | 'now',
): CreatePostRequest {
  const scheduledAt =
    mode === 'draft'
      ? undefined
      : mode === 'now'
        ? new Date().toISOString()
        : draft.options.scheduledAt;

  const variantOptions = sanitizeVariantOptions(draft.options.variant);

  const variants = draft.selectedChannelIds
    .map((channelId) => {
      const channel = channels.find((item) => item.id === channelId);
      if (!channel || channel.network === 'rutube') {
        return null;
      }
      const overridden = draft.variants.find(
        (item) => item.network === channel.network && item.overridden,
      );
      const mediaIds = draft.media.map((item) => item.mediaId);
      const stringAttachments =
        channel.network === 'vk' && draft.stringAttachments.length
          ? draft.stringAttachments
          : undefined;
      return {
        channelId,
        network: channel.network,
        content: {
          text: overridden?.html ?? draft.baseHtml,
          mediaIds,
          stringAttachments,
        },
        options: variantOptions,
      };
    })
    .filter((item): item is NonNullable<typeof item> => item != null);

  const baseMediaIds = draft.media.map((item) => item.mediaId);
  const vkSelected = draft.selectedChannelIds.some((id) => {
    const channel = channels.find((item) => item.id === id);
    return channel?.network === 'vk';
  });

  return {
    workspaceId: draft.workspaceId,
    title: draft.options.title || stripTags(draft.baseHtml).slice(0, 80),
    baseContent: {
      text: draft.baseHtml,
      mediaIds: baseMediaIds,
      stringAttachments:
        vkSelected && draft.stringAttachments.length ? draft.stringAttachments : undefined,
    },
    scheduledAt,
    timezone: draft.options.timezone,
    recurrence: draft.options.recurrence,
    stopAt: draft.options.stopAt ?? undefined,
    removeAfterPublish: draft.options.removeAfterPublish,
    deleteTaskAt: draft.options.deleteTaskAt ?? undefined,
    repost: draft.options.repost ?? undefined,
    contentKind: 'post',
    ad: draft.options.isAd,
    adMarking: draft.options.isAd ? draft.options.ad : undefined,
    variants,
  };
}

export function PostEditor({ workspaceId, draftId = 'new', postId }: PostEditorProps) {
  const t = useTranslations('editor');
  const router = useRouter();
  const queryClient = useQueryClient();
  const [draft, setDraft] = useState<EditorDraft | null>(null);
  const [hydrated, setHydrated] = useState(false);
  const [postVersion, setPostVersion] = useState<number | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [registering, setRegistering] = useState(false);
  const [updateOrdCreative, setUpdateOrdCreative] = useState(true);
  const [adFieldErrors, setAdFieldErrors] = useState<AdFieldErrors>({});
  const [showPaywall, setShowPaywall] = useState(false);
  const deleteAfterManualRef = useRef(false);
  const prevAdAutoRef = useRef(false);
  const editorRef = useRef<TipTapEditorHandle>(null);
  const mediaRef = useRef<EditorMediaBlockHandle>(null);
  const rewriteUndoRef = useRef<{ html: string; doc: TiptapNode } | null>(null);
  const [canUndoRewrite, setCanUndoRewrite] = useState(false);
  const [extrasOpen, setExtrasOpen] = useState(false);
  const capabilitiesQuery = useNetworkCapabilities();
  const { channels, isLoading: channelsLoading } = useWorkspaceChannels(workspaceId);
  const ordConnections = useOrdConnections(workspaceId, true);
  const canSchedule = useCan('posts.schedule', workspaceId);
  const canScheduleAd = useCan('posts.ad.schedule', workspaceId);

  useEffect(() => {
    if (!draft) return;
    const adAuto = draft.options.isAd && draft.options.ad.autoDeleteAfterPeriod !== false;
    const shouldClear = shouldClearDeleteAfterOnAdAutoOff(
      prevAdAutoRef.current,
      adAuto,
      deleteAfterManualRef.current,
      Boolean(draft.options.variant.deleteAfter),
    );
    prevAdAutoRef.current = adAuto;
    if (!shouldClear) return;
    setDraft((current) =>
      current
        ? {
            ...current,
            options: {
              ...current.options,
              variant: { ...current.options.variant, deleteAfter: undefined },
            },
          }
        : current,
    );
  }, [draft?.options.isAd, draft?.options.ad.autoDeleteAfterPeriod, draft?.options.variant.deleteAfter]);

  useEffect(() => {
    let cancelled = false;
    void (async () => {
      if (postId) {
        try {
          const post = await getPost(postId);
          if (cancelled) {
            return;
          }
          if (post.status !== 'scheduled' && post.status !== 'draft' && post.status !== 'paused') {
            setLoadError(t('notEditableBody'));
            setHydrated(true);
            return;
          }
          setDraft(postToDraft(post, workspaceId));
          setPostVersion(post.version ?? 1);
          setHydrated(true);
        } catch (error) {
          if (!cancelled) {
            setLoadError(error instanceof Error ? error.message : t('notEditableBody'));
            setHydrated(true);
          }
        }
        return;
      }
      const stored = await loadDraft(workspaceId, draftId);
      if (cancelled) {
        return;
      }
      const draftValue = stored
        ? normalizeDraft(stored, workspaceId, draftId)
        : createDraft(workspaceId, draftId);
      // A new post always starts with no communities, even if a leftover "new" draft exists.
      setDraft(draftId === 'new' ? { ...draftValue, selectedChannelIds: [] } : draftValue);
      setHydrated(true);
    })();
    return () => {
      cancelled = true;
    };
  }, [workspaceId, draftId, postId, t]);

  useEffect(() => {
    if (!draft || channelsLoading) {
      return;
    }
    const allowed = new Set(channels.map((channel) => channel.id));
    const nextIds = draft.selectedChannelIds.filter((id) => allowed.has(id));
    if (
      nextIds.length === draft.selectedChannelIds.length &&
      nextIds.every((id, index) => id === draft.selectedChannelIds[index])
    ) {
      return;
    }
    setDraft((current) =>
      current ? { ...current, selectedChannelIds: nextIds } : current,
    );
  }, [channels, channelsLoading, draft]);

  const { status, lastSavedAt } = useDraftAutosave(draft, hydrated);

  const selectedNetworks = useMemo(
    () => (draft ? networksFromSelection(draft.selectedChannelIds, channels) : []),
    [draft, channels],
  );

  const activeHtml = useMemo(() => {
    if (!draft) {
      return '';
    }
    if (draft.activeVariant === 'base') {
      return draft.baseHtml;
    }
    const variant = draft.variants.find((item) => item.network === draft.activeVariant);
    return variant?.overridden ? variant.html : draft.baseHtml;
  }, [draft]);

  const textCapabilities = useMemo(
    () => toTextCapabilities(capabilitiesQuery.data),
    [capabilitiesQuery.data],
  );

  const issues = useMemo(
    () =>
      validateCanonicalHtml(activeHtml, textCapabilities, {
        selectedNetworks,
      }),
    [activeHtml, textCapabilities, selectedNetworks],
  );

  const charCount = unicodeLength(stripTags(activeHtml));
  const blocked = hasBlockingValidationErrors(issues);

  const hasOrdConnection = Boolean(
    ordConnections.data?.items?.some(
      (item) => item.hasApiKey && (item.status === 'active' || item.status === 'ok'),
    ),
  );

  const erid = draft?.options.ad.erid;
  const eridStatus: 'idle' | 'missing' | 'ready' | 'error' = !draft?.options.isAd
    ? 'idle'
    : erid
      ? 'ready'
      : 'missing';

  const publishBlockedReason = useMemo(() => {
    if (!draft) return null;
    if (blocked) return t('actions.blockedValidation');
    if (draft.selectedChannelIds.length === 0) return t('actions.blockedChannels');
    const vkBlock = vkPublishBlockReason(channels, draft.selectedChannelIds);
    if (vkBlock) return vkBlock;
    if (draft.options.isAd) {
      if (!canScheduleAd) return t('ad.noPermission');
      if (!hasOrdConnection) return t('ad.ordNotConfigured');
      if (!isValidInn(draft.options.ad.inn ?? '')) return t('ad.innInvalid');
      if (!(draft.options.ad.kktuCodes?.length)) return t('ad.kktuRequired');
      if (!erid) return t('ad.eridMissingBlock');
    }
    return null;
  }, [blocked, canScheduleAd, channels, draft, erid, hasOrdConnection, t]);

  const previewChannel = useMemo(() => {
    if (!draft) {
      return undefined;
    }
    return channels.find(
      (channel) =>
        draft.selectedChannelIds.includes(channel.id) &&
        (channel.network === draft.previewNetwork ||
          (draft.previewNetwork === 'tg' && channel.network === 'tg')),
    );
  }, [draft, channels]);

  const hasVkChannel = selectedNetworks.includes('vk');

  const overriddenMap = useMemo(() => {
    const map: Partial<Record<NetworkId, boolean>> = {};
    for (const variant of draft?.variants ?? []) {
      map[variant.network] = variant.overridden;
    }
    return map;
  }, [draft]);

  const updateBase = useCallback((payload: { html: string; doc: TiptapNode }) => {
    setDraft((current) =>
      current
        ? {
            ...current,
            baseHtml: payload.html,
            baseDoc: payload.doc,
            updatedAt: new Date().toISOString(),
          }
        : current,
    );
  }, []);

  const updateVariantContent = useCallback(
    (network: NetworkId, payload: { html: string; doc: TiptapNode }) => {
      setDraft((current) => {
        if (!current) {
          return current;
        }
        const existing = current.variants.find((item) => item.network === network);
        const nextVariant: EditorVariant = {
          network,
          overridden: true,
          html: payload.html,
          doc: payload.doc,
        };
        const variants = existing
          ? current.variants.map((item) => (item.network === network ? nextVariant : item))
          : [...current.variants, nextVariant];
        return {
          ...current,
          variants,
          updatedAt: new Date().toISOString(),
        };
      });
    },
    [],
  );

  const submit = async (mode: 'draft' | 'schedule' | 'now') => {
    if (!draft) return;
    if (mode !== 'draft' && publishBlockedReason) {
      toast({
        title: t('actions.blockedTitle'),
        description: publishBlockedReason,
        variant: 'destructive',
      });
      return;
    }
    if (mode !== 'draft' && !canSchedule) {
      toast({
        title: t('actions.blockedTitle'),
        description: t('actions.noSchedulePermission'),
        variant: 'destructive',
      });
      return;
    }
    const timesCheck = validateRecurrenceTimes(draft.options.recurrence.times);
    if (!timesCheck.ok) {
      toast({
        title: t('actions.blockedTitle'),
        description: t('options.times.invalidError', {
          times: [...timesCheck.invalid, ...timesCheck.duplicates].join(', ') || '—',
        }),
        variant: 'destructive',
      });
      return;
    }
    const publishAt = publishAtForUnpinCheck(
      mode,
      draft.options.publishMode,
      draft.options.scheduledAt,
    );
    if (
      publishAt &&
      draft.options.variant.pin &&
      draft.options.variant.unpinAt &&
      !validateUnpinAt(draft.options.variant.unpinAt, publishAt)
    ) {
      toast({
        title: t('actions.blockedTitle'),
        description: t('options.unpinAtInvalid'),
        variant: 'destructive',
      });
      return;
    }
    if (selectedNetworks.includes('vk')) {
      const bad = invalidVkStringAttachments(draft.stringAttachments);
      if (bad.length) {
        toast({
          title: t('actions.blockedTitle'),
          description: t('stringAttachments.invalid', { tokens: bad.join(', ') }),
          variant: 'destructive',
        });
        return;
      }
    }

    setSubmitting(true);
    try {
      const body = buildCreateRequest(draft, channels, mode);
      let post;
      if (postId && postVersion != null) {
        const updateBody: UpdatePostRequest = {
          title: body.title,
          baseContent: body.baseContent,
          // Keep the original slot on save; publish-now is the only call that moves this post to now.
          scheduledAt: mode === 'now' ? draft.options.scheduledAt : body.scheduledAt,
          timezone: body.timezone,
          recurrence: body.recurrence,
          stopAt: body.stopAt,
          removeAfterPublish: body.removeAfterPublish,
          deleteTaskAt: body.deleteTaskAt,
          repost: body.repost,
          ad: body.ad,
          adMarking: body.adMarking,
          variants: body.variants,
          version: postVersion,
        };
        post = await updatePost(postId, updateBody);
        setPostVersion(post.version ?? postVersion + 1);
        if (mode === 'now' && post.id && post.version != null) {
          post = await publishPostNow(post.id, { version: post.version });
          setPostVersion(post.version ?? postVersion + 2);
        }
        if (updateOrdCreative && draft.options.isAd && Boolean(erid) && post.id) {
          try {
            const updatedCreative = await updatePostOrdCreative(post.id);
            toast({
              title: t('ad.updateOk'),
              description: updatedCreative.erid ? `erid: ${updatedCreative.erid}` : undefined,
            });
          } catch (ordError) {
            const message = ordError instanceof Error ? ordError.message : t('ad.updateError');
            toast({
              title: t('ad.updateError'),
              description: message,
              variant: 'destructive',
            });
          }
        }
      } else {
        post = await createPost(body);
      }
      toast({
        title:
          postId
            ? mode === 'now'
              ? t('actions.sent')
              : t('editSaved')
            : mode === 'draft'
              ? t('actions.draftSaved')
              : mode === 'now'
                ? t('actions.sent')
                : t('actions.scheduled'),
        description: post.title ?? post.id,
      });
      if (mode === 'now' && post.id) {
        void pollPublicationStatus(post.id, (status) => {
          toast({ title: postStatusLabelRu(status) });
        });
      }
      if (postId && post.id) {
        await queryClient.invalidateQueries({
          queryKey: queryKeys.posts.detail(workspaceId, post.id),
        });
        await queryClient.invalidateQueries({ queryKey: queryKeys.posts.all(workspaceId) });
        await queryClient.invalidateQueries({
          queryKey: queryKeys.publications.byPost(workspaceId, post.id),
        });
        router.push(`/app/${workspaceId}/posts/${post.id}`);
      }
    } catch (error) {
      if (isPlanLimitExceeded(error) || isBillingFrozen(error)) {
        setShowPaywall(true);
      }
      const message = error instanceof Error ? error.message : t('actions.error');
      toast({
        title: t('actions.errorTitle'),
        description: message,
        variant: 'destructive',
      });
    } finally {
      setSubmitting(false);
    }
  };

  const registerErid = async () => {
    if (!draft) return;
    setRegistering(true);
    setAdFieldErrors({});
    try {
      // Persist draft post with ad payload first so ORD register can read it.
      const created = await createPost({
        ...buildCreateRequest(draft, channels, 'draft'),
        ad: true,
        adMarking: draft.options.ad,
      });
      const result = await registerPostOrd(created.id ?? '');
      setDraft((current) =>
        current
          ? {
              ...current,
              options: {
                ...current.options,
                ad: { ...current.options.ad, erid: result.erid },
              },
              updatedAt: new Date().toISOString(),
            }
          : current,
      );
      toast({
        title: t('ad.registerOk'),
        description: result.erid ? `erid: ${result.erid}` : undefined,
      });
    } catch (error) {
      setAdFieldErrors(mapServerAdErrors(error));
      const message = error instanceof Error ? error.message : t('ad.eridError');
      toast({
        title: t('ad.eridError'),
        description: message,
        variant: 'destructive',
      });
    } finally {
      setRegistering(false);
    }
  };

  if (loadError) {
    return (
      <p className="text-sm text-destructive" role="alert">
        {loadError}
      </p>
    );
  }

  if (!draft || !hydrated) {
    return (
      <p className="text-sm text-muted-foreground">{postId ? t('loadingPost') : t('loading')}</p>
    );
  }

  const editingVariant =
    draft.activeVariant !== 'base'
      ? draft.variants.find((item) => item.network === draft.activeVariant)
      : undefined;

  const scheduleDisabled = Boolean(publishBlockedReason) || submitting || !canSchedule;
  const vkPublishBlock = vkPublishBlockReason(channels, draft.selectedChannelIds);

  const publishAtForOptions = resolvePublishAtIso(draft.options.publishMode, draft.options.scheduledAt);
  const unpinAtError =
    draft.options.variant.pin &&
    draft.options.variant.unpinAt &&
    !validateUnpinAt(draft.options.variant.unpinAt, publishAtForOptions)
      ? t('options.unpinAtInvalid')
      : undefined;

  return (
    <div className="flex h-full min-h-[70vh] flex-col gap-4" data-testid="post-editor">
      {showPaywall ? (
        <PlanLimitPaywall workspaceId={workspaceId} variant="hard" limitKey="posts_month" />
      ) : null}
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight">{postId ? t('editTitle') : t('title')}</h1>
          <AutosaveIndicator status={status} lastSavedAt={lastSavedAt} />
        </div>
        <div className="flex flex-wrap gap-2">
          <Button
            type="button"
            variant="outline"
            disabled={blocked || submitting}
            onClick={() => void submit('draft')}
          >
            {t('actions.saveDraft')}
          </Button>
          <Button
            type="button"
            variant="secondary"
            disabled={scheduleDisabled}
            title={publishBlockedReason ?? undefined}
            data-testid="editor-schedule"
            onClick={() => void submit('schedule')}
          >
            {t('actions.schedule')}
          </Button>
          <Button
            type="button"
            disabled={scheduleDisabled}
            title={publishBlockedReason ?? undefined}
            data-testid="editor-publish"
            onClick={() => void submit('now')}
          >
            {t('actions.publish')}
          </Button>
        </div>
      </header>

      {vkPublishBlock && !draft.options.isAd ? (
        <p
          className="rounded-md border border-amber-500/40 bg-amber-500/10 px-3 py-2 text-sm"
          role="status"
          data-testid="vk-publish-block"
        >
          {vkPublishBlock}
        </p>
      ) : null}

      {publishBlockedReason && draft.options.isAd ? (
        <p
          className="rounded-md border border-amber-500/40 bg-amber-500/10 px-3 py-2 text-sm"
          role="status"
          data-testid="ad-schedule-block"
        >
          {publishBlockedReason}
        </p>
      ) : null}

      <div
        className="grid flex-1 grid-cols-1 gap-4 lg:grid-cols-12"
        data-testid="post-editor-columns"
      >
        <div className="flex min-w-0 flex-col gap-4 lg:col-span-7 xl:col-span-8" data-testid="editor-main-column">
          <VariantTabs
            networks={selectedNetworks.filter((network) => network !== 'rutube')}
            active={draft.activeVariant}
            overridden={overriddenMap}
            onChange={(value) =>
              setDraft((current) =>
                current
                  ? { ...current, activeVariant: value, updatedAt: new Date().toISOString() }
                  : current,
              )
            }
          />

          <div className="flex justify-end">
            <PostRewriteControls
              workspaceId={workspaceId}
              text={stripTags(activeHtml)}
              onRewritten={(text) => {
                const doc = textToDoc(text);
                const html = text;
                rewriteUndoRef.current = {
                  html: activeHtml,
                  doc:
                    draft.activeVariant === 'base'
                      ? (draft.baseDoc ?? EMPTY_DOC)
                      : (editingVariantDoc(draft) ?? EMPTY_DOC),
                };
                setCanUndoRewrite(true);
                editorRef.current?.replaceContent(doc);
                if (draft.activeVariant === 'base') {
                  updateBase({ html, doc });
                } else {
                  updateVariantContent(draft.activeVariant as NetworkId, { html, doc });
                }
              }}
              canUndo={canUndoRewrite}
              onUndo={() => {
                const previous = rewriteUndoRef.current;
                if (!previous) return;
                editorRef.current?.replaceContent(previous.doc);
                if (draft.activeVariant === 'base') {
                  updateBase(previous);
                } else {
                  updateVariantContent(draft.activeVariant as NetworkId, previous);
                }
                rewriteUndoRef.current = null;
                setCanUndoRewrite(false);
              }}
            />
          </div>

          {draft.activeVariant === 'base' ? (
            <TipTapEditor
              key={`base-${draft.id}`}
              ref={editorRef}
              initialDoc={draft.baseDoc}
              placeholder={t('placeholder')}
              aria-label={t('editorLabel')}
              onChange={updateBase}
            />
          ) : (
            <div className="space-y-2">
              <div className="flex flex-wrap items-center gap-2">
                <p className="text-sm text-muted-foreground">{t('variants.hint')}</p>
                {!editingVariant?.overridden ? (
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    onClick={() =>
                      updateVariantContent(draft.activeVariant as NetworkId, {
                        html: draft.baseHtml,
                        doc: draft.baseDoc ?? EMPTY_DOC,
                      })
                    }
                  >
                    {t('variants.override')}
                  </Button>
                ) : (
                  <Button
                    type="button"
                    size="sm"
                    variant="ghost"
                    onClick={() =>
                      setDraft((current) =>
                        current
                          ? {
                              ...current,
                              variants: current.variants.map((item) =>
                                item.network === current.activeVariant
                                  ? { ...item, overridden: false, html: '', doc: null }
                                  : item,
                              ),
                              updatedAt: new Date().toISOString(),
                            }
                          : current,
                      )
                    }
                  >
                    {t('variants.reset')}
                  </Button>
                )}
              </div>
              <TipTapEditor
                key={`${draft.activeVariant}-${editingVariant?.overridden ? 'own' : 'base'}`}
                ref={editorRef}
                initialDoc={
                  editingVariant?.overridden
                    ? editingVariant.doc
                    : (draft.baseDoc ?? EMPTY_DOC)
                }
                placeholder={t('placeholder')}
                aria-label={t('editorLabel')}
                editable={Boolean(editingVariant?.overridden)}
                onChange={(payload) =>
                  updateVariantContent(draft.activeVariant as NetworkId, payload)
                }
              />
            </div>
          )}

          {hasVkChannel ? (
            <label
              className="flex flex-col gap-1 text-sm"
              data-testid="publication-kind"
            >
              <span className="font-medium">{t('publicationKind.label')}</span>
              <select
                className="h-10 max-w-xs rounded-md border border-input bg-background px-3 text-sm"
                value={draft.publicationKind}
                aria-label={t('publicationKind.label')}
                aria-describedby="publication-kind-hint"
                onChange={(event) => {
                  const publicationKind = event.target.value as 'post' | 'clip';
                  setDraft((current) => {
                    if (!current) return current;
                    const media =
                      publicationKind === 'clip'
                        ? current.media.map((item) =>
                            item.kind === 'video' || item.kind === 'clip'
                              ? { ...item, kind: 'clip' as const }
                              : item,
                          )
                        : current.media.map((item) =>
                            item.kind === 'clip' ? { ...item, kind: 'video' as const } : item,
                          );
                    return {
                      ...current,
                      publicationKind,
                      media,
                      updatedAt: new Date().toISOString(),
                    };
                  });
                }}
              >
                <option value="post">{t('publicationKind.post')}</option>
                <option value="clip">{t('publicationKind.clip')}</option>
              </select>
              <span id="publication-kind-hint" className="text-xs text-muted-foreground">
                {draft.publicationKind === 'clip'
                  ? t('publicationKind.clipHint')
                  : t('publicationKind.postHint')}
              </span>
            </label>
          ) : null}

          <AttachmentQuickToolbar
            onAction={(action: AttachmentQuickAction) => {
              if (action === 'photo') {
                mediaRef.current?.openFilePicker('image/*');
                return;
              }
              if (action === 'video') {
                mediaRef.current?.openFilePicker('video/mp4,video/quicktime,.mp4,.mov');
                return;
              }
              if (action === 'document') {
                mediaRef.current?.openFilePicker('application/pdf,.pdf');
                return;
              }
              const revealExtra = (elementId: string) => {
                setExtrasOpen(true);
                window.requestAnimationFrame(() => {
                  window.requestAnimationFrame(() => focusEditorSection(elementId));
                });
              };
              if (action === 'audio') {
                mediaRef.current?.openFilePicker('audio/mpeg,audio/mp4,.mp3,.m4a');
                if (hasVkChannel) {
                  revealExtra('editor-vk-string-attachments-input');
                }
                return;
              }
              if (action === 'poll') {
                revealExtra('editor-poll');
                return;
              }
              if (action === 'geo') {
                revealExtra('editor-geo');
                return;
              }
              if (action === 'copyright') {
                revealExtra('editor-copyright-url');
                return;
              }
              if (action === 'firstComment') {
                revealExtra('editor-first-comment');
                return;
              }
              revealExtra('editor-vk-string-attachments-input');
            }}
          />

          <EditorMediaBlock
            ref={mediaRef}
            workspaceId={workspaceId}
            items={draft.media}
            selectedNetworks={selectedNetworks}
            publicationKind={draft.publicationKind}
            onChange={(media) =>
              setDraft((current) =>
                current
                  ? { ...current, media, updatedAt: new Date().toISOString() }
                  : current,
              )
            }
          />

          <RepostFields
            options={draft.options}
            networks={selectedNetworks}
            onChange={(options) =>
              setDraft((current) =>
                current
                  ? { ...current, options, updatedAt: new Date().toISOString() }
                  : current,
              )
            }
          />

          <section
            className="rounded-lg border border-border bg-card/40 p-3"
            data-testid="editor-extra-attachments"
          >
            <button
              type="button"
              className="flex w-full items-center justify-between gap-2 text-left text-sm font-semibold"
              aria-expanded={extrasOpen}
              data-testid="editor-extra-attachments-toggle"
              onClick={() => setExtrasOpen((value) => !value)}
            >
              <span className="min-w-0 text-left">{t('options.extraAttachments')}</span>
              <span className="text-xs font-medium text-primary">
                {extrasOpen ? t('options.extraAttachmentsHide') : t('options.extraAttachmentsShow')}
              </span>
            </button>
            {extrasOpen ? (
              <div className="mt-3 space-y-4">
                <VkStringAttachmentsField
                  visible={hasVkChannel}
                  value={draft.stringAttachments}
                  onChange={(stringAttachments) =>
                    setDraft((current) =>
                      current
                        ? { ...current, stringAttachments, updatedAt: new Date().toISOString() }
                        : current,
                    )
                  }
                />

                <PostOptionsPanel
                  part="task"
                  hideRepost
                  options={draft.options}
                  networks={selectedNetworks}
                  isAd={draft.options.isAd}
                  adAutoDeleteEnabled={draft.options.ad.autoDeleteAfterPeriod !== false}
                  unpinAtError={unpinAtError}
                  onDeleteAfterManualChange={(manual) => {
                    deleteAfterManualRef.current = manual;
                  }}
                  onChange={(options) =>
                    setDraft((current) =>
                      current
                        ? { ...current, options, updatedAt: new Date().toISOString() }
                        : current,
                    )
                  }
                />
              </div>
            ) : null}
          </section>

          <ValidationPanel issues={issues} charCount={charCount} />
        </div>

        <aside
          className="flex min-w-0 flex-col gap-4 lg:col-span-5 xl:col-span-4"
          data-testid="editor-side-column"
        >
          <ChannelPicker
            workspaceId={workspaceId}
            channels={channels}
            loading={channelsLoading}
            selectedIds={draft.selectedChannelIds}
            onChange={(ids) =>
              setDraft((current) =>
                current
                  ? { ...current, selectedChannelIds: ids, updatedAt: new Date().toISOString() }
                  : current,
              )
            }
          />

          <PostOptionsPanel
            part="publish"
            options={draft.options}
            networks={selectedNetworks}
            isAd={draft.options.isAd}
            adAutoDeleteEnabled={draft.options.ad.autoDeleteAfterPeriod !== false}
            unpinAtError={unpinAtError}
            onDeleteAfterManualChange={(manual) => {
              deleteAfterManualRef.current = manual;
            }}
            onChange={(options) =>
              setDraft((current) =>
                current
                  ? { ...current, options, updatedAt: new Date().toISOString() }
                  : current,
              )
            }
          />

          <AdMarkingForm
            workspaceId={workspaceId}
            enabled={draft.options.isAd}
            ad={draft.options.ad}
            provider={draft.options.ordProvider}
            hasOrdConnection={hasOrdConnection}
            eridStatus={eridStatus}
            erid={erid}
            registering={registering}
            fieldErrors={adFieldErrors}
            previewBody={stripTags(draft.baseHtml || '') || 'Текст поста https://example.com/offer'}
            onEnabledChange={(isAd) =>
              setDraft((current) =>
                current
                  ? {
                      ...current,
                      options: { ...current.options, isAd },
                      updatedAt: new Date().toISOString(),
                    }
                  : current,
              )
            }
            onAdChange={(ad) => {
              setAdFieldErrors({});
              setDraft((current) =>
                current
                  ? {
                      ...current,
                      options: { ...current.options, ad },
                      updatedAt: new Date().toISOString(),
                    }
                  : current,
              );
            }}
            onProviderChange={(ordProvider: OrdProvider) =>
              setDraft((current) =>
                current
                  ? {
                      ...current,
                      options: { ...current.options, ordProvider },
                      updatedAt: new Date().toISOString(),
                    }
                  : current,
              )
            }
            onRegister={() => void registerErid()}
          />

          {postId && draft.options.isAd && erid ? (
            <label className="flex items-center gap-2 text-sm" data-testid="ad-update-ord-on-save">
              <input
                type="checkbox"
                checked={updateOrdCreative}
                onChange={(event) => setUpdateOrdCreative(event.target.checked)}
              />
              {t('ad.updateOnSave')}
            </label>
          ) : null}

          <CollapsiblePreview>
            <PreviewPanel
              html={activeHtml}
              network={draft.previewNetwork}
              channelName={previewChannel?.name}
              channelExternalId={previewChannel?.externalId}
              media={draft.media}
              adEnabled={draft.options.isAd}
              erid={erid}
              advertiserName={draft.options.ad.advertiserName}
              timezone={draft.options.timezone}
              scheduledAt={draft.options.scheduledAt}
              onNetworkChange={(network) =>
                setDraft((current) =>
                  current
                    ? { ...current, previewNetwork: network, updatedAt: new Date().toISOString() }
                    : current,
                )
              }
            />
          </CollapsiblePreview>
        </aside>
      </div>
    </div>
  );
}
