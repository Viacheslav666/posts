'use client';

import {
  Button,
  EmptyState,
  Input,
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
  Skeleton,
} from '@posts/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Image as ImageIcon, ShieldOff } from 'lucide-react';
import { useEffect, useMemo, useRef, useState } from 'react';
import { useTranslations } from 'next-intl';

import { ChannelEventStatus } from '@/features/automations-common';
import { listChannels } from '@/features/channels/api/channels-api';
import { queryKeys } from '@/shared/api-client';
import { useCan } from '@/shared/hooks/use-can';
import { getErrorMessage } from '@/shared/lib/errors';

import {
  createCover,
  deleteCover,
  listCoverTemplates,
  listCovers,
  patchCover,
  previewCover,
  publishCover,
} from '../api/covers-api';
import { clampWidget, scaleToCanvas } from '../model/canvas';
import {
  COVER_HEIGHT,
  COVER_INTERVALS,
  COVER_SAFE_INSET_X,
  COVER_WIDGET_TYPES,
  COVER_WIDTH,
  emptyDocument,
  newWidget,
  widgetLabel,
  type CoverConfig,
  type CoverDocument,
  type CoverWidget,
  type CoverWidgetType,
} from '../model/types';

type CoversPageProps = {
  workspaceId: string;
};

export function CoversPage({ workspaceId }: CoversPageProps) {
  const t = useTranslations('covers');
  const canView = useCan('automations.view', workspaceId);
  const canManage = useCan('automations.manage', workspaceId);
  const queryClient = useQueryClient();
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [draft, setDraft] = useState<CoverConfig | null>(null);
  const [selectedWidgetId, setSelectedWidgetId] = useState<string | null>(null);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const coversQuery = useQuery({
    queryKey: queryKeys.covers.list(workspaceId),
    queryFn: () => listCovers(workspaceId),
    enabled: canView,
  });
  const templatesQuery = useQuery({
    queryKey: queryKeys.covers.templates(workspaceId),
    queryFn: () => listCoverTemplates(workspaceId),
    enabled: canView,
  });
  const channelsQuery = useQuery({
    queryKey: queryKeys.channels.list(workspaceId),
    queryFn: () => listChannels({ workspaceId }),
    enabled: canView,
  });

  const vkChannels = useMemo(
    () =>
      (channelsQuery.data?.items ?? []).filter((channel) => channel.network === 'vk' && channel.status !== 'disabled'),
    [channelsQuery.data],
  );

  useEffect(() => {
    const items = coversQuery.data ?? [];
    if (!selectedId && items[0]) {
      setSelectedId(items[0].id);
    }
  }, [coversQuery.data, selectedId]);

  useEffect(() => {
    const current = (coversQuery.data ?? []).find((item) => item.id === selectedId) ?? null;
    setDraft(current ? structuredClone(current) : null);
    setSelectedWidgetId(null);
  }, [coversQuery.data, selectedId]);

  useEffect(() => {
    setPreviewUrl(null);
  }, [selectedId]);

  const saveMutation = useMutation({
    mutationFn: async () => {
      if (!draft) {
        throw new Error('no draft');
      }
      return patchCover(draft.id, {
        channelId: draft.channelId,
        name: draft.name,
        enabled: draft.enabled,
        updateIntervalMinutes: draft.updateIntervalMinutes,
        backgroundUrl: draft.backgroundUrl ?? null,
        widgets: draft.widgets,
      });
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: queryKeys.covers.all(workspaceId) });
    },
    onError: (err) => setError(getErrorMessage(err)),
  });

  if (!canView) {
    return (
      <EmptyState
        icon={<ShieldOff className="h-6 w-6" aria-hidden />}
        title={t('forbiddenTitle')}
        description={t('forbiddenBody')}
      />
    );
  }

  const createNew = async () => {
    const channelId = vkChannels[0]?.id;
    if (!channelId) {
      setError(t('needChannel'));
      return;
    }
    const created = await createCover({
      workspaceId,
      channelId,
      name: t('untitled'),
      enabled: false,
      updateIntervalMinutes: 15,
      widgets: emptyDocument(),
    });
    await queryClient.invalidateQueries({ queryKey: queryKeys.covers.all(workspaceId) });
    setSelectedId(created.id);
  };

  return (
    <div className="space-y-4" data-testid="covers-page">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold">{t('title')}</h1>
          <p className="text-sm text-muted-foreground">{t('description')}</p>
        </div>
        {canManage ? (
          <Button type="button" onClick={() => void createNew()} data-testid="covers-create">
            {t('create')}
          </Button>
        ) : null}
      </div>

      {coversQuery.isLoading ? <Skeleton className="h-40 w-full" /> : null}
      {error ? <p className="text-sm text-destructive">{error}</p> : null}

      {(coversQuery.data ?? []).length === 0 && !coversQuery.isLoading ? (
        <EmptyState
          icon={<ImageIcon className="h-6 w-6" aria-hidden />}
          title={t('emptyTitle')}
          description={t('emptyBody')}
        />
      ) : (
        <div className="grid gap-4 xl:grid-cols-[220px_minmax(0,1fr)_280px]">
          <aside className="space-y-2" data-testid="covers-list">
            {(coversQuery.data ?? []).map((cover) => (
              <button
                key={cover.id}
                type="button"
                data-testid={`cover-item-${cover.id}`}
                className={`w-full rounded-md border px-3 py-2 text-left text-sm ${
                  cover.id === selectedId ? 'border-primary bg-primary/10' : 'border-border'
                }`}
                onClick={() => setSelectedId(cover.id)}
              >
                <div className="font-medium">{cover.name}</div>
                <div className="text-xs text-muted-foreground">
                  {cover.enabled ? t('statusOn') : t('statusOff')}
                </div>
              </button>
            ))}
          </aside>

          {draft ? (
            <CoverEditor
              workspaceId={workspaceId}
              draft={draft}
              canManage={canManage}
              vkChannels={vkChannels.map((channel) => ({ id: channel.id ?? '', title: channel.title ?? channel.id ?? '' }))}
              selectedWidgetId={selectedWidgetId}
              previewUrl={previewUrl}
              templates={templatesQuery.data ?? []}
              onChange={setDraft}
              onSelectWidget={setSelectedWidgetId}
              onSave={() => saveMutation.mutate()}
              onDisable={async () => {
                const saved = await patchCover(draft.id, { enabled: false });
                setDraft(saved);
                await queryClient.invalidateQueries({ queryKey: queryKeys.covers.all(workspaceId) });
              }}
              onPreview={async () => {
                try {
                  await saveMutation.mutateAsync();
                  const blob = await previewCover(draft.id);
                  setPreviewUrl(URL.createObjectURL(blob));
                } catch (err) {
                  setError(getErrorMessage(err));
                }
              }}
              onPublish={async () => {
                await saveMutation.mutateAsync();
                await publishCover(draft.id);
                await queryClient.invalidateQueries({ queryKey: queryKeys.covers.all(workspaceId) });
              }}
              onDelete={async () => {
                await deleteCover(draft.id);
                setSelectedId(null);
                await queryClient.invalidateQueries({ queryKey: queryKeys.covers.all(workspaceId) });
              }}
            />
          ) : null}
        </div>
      )}
    </div>
  );
}

type ChannelOption = { id: string; title: string };

function CoverEditor({
  workspaceId,
  draft,
  canManage,
  vkChannels,
  selectedWidgetId,
  previewUrl,
  templates,
  onChange,
  onSelectWidget,
  onSave,
  onDisable,
  onPreview,
  onPublish,
  onDelete,
}: {
  workspaceId: string;
  draft: CoverConfig;
  canManage: boolean;
  vkChannels: ChannelOption[];
  selectedWidgetId: string | null;
  previewUrl: string | null;
  templates: { id: string; name: string; description: string; document: CoverDocument }[];
  onChange: (next: CoverConfig) => void;
  onSelectWidget: (id: string | null) => void;
  onSave: () => void;
  onDisable: () => Promise<void>;
  onPreview: () => Promise<void>;
  onPublish: () => Promise<void>;
  onDelete: () => Promise<void>;
}) {
  const t = useTranslations('covers');
  const canvasRef = useRef<HTMLDivElement>(null);
  const drag = useRef<{ id: string; dx: number; dy: number } | null>(null);
  const selected = draft.widgets.widgets.find((widget) => widget.id === selectedWidgetId) ?? null;

  const updateWidgets = (widgets: CoverWidget[], gridEnabled = draft.widgets.gridEnabled) => {
    onChange({ ...draft, widgets: { gridEnabled, widgets } });
  };

  const updateSelectedProps = (patch: Record<string, unknown>) => {
    if (!selected) {
      return;
    }
    updateWidgets(
      draft.widgets.widgets.map((item) =>
        item.id === selected.id ? { ...item, props: { ...item.props, ...patch } } : item,
      ),
    );
  };

  const addWidget = (type: CoverWidgetType) => {
    const widget = newWidget(type, draft.widgets.widgets.length);
    updateWidgets([...draft.widgets.widgets, widget]);
    onSelectWidget(widget.id);
  };

  return (
    <>
      <section className="space-y-3">
        <div className="flex flex-wrap items-center gap-2" data-testid="covers-top-controls">
          <Select
            value={String(draft.updateIntervalMinutes)}
            onValueChange={(value) => onChange({ ...draft, updateIntervalMinutes: Number(value) })}
          >
            <SelectTrigger className="w-40" data-testid="covers-interval">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {COVER_INTERVALS.map((minutes) => (
                <SelectItem key={minutes} value={String(minutes)}>
                  {t('interval', { minutes })}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
          <Select value={draft.channelId} onValueChange={(value) => onChange({ ...draft, channelId: value })}>
            <SelectTrigger className="w-56" data-testid="covers-channel">
              <SelectValue placeholder={t('community')} />
            </SelectTrigger>
            <SelectContent>
              {vkChannels.map((channel) => (
                <SelectItem key={channel.id} value={channel.id}>
                  {channel.title}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
          <div data-testid="covers-callback-status">
            <ChannelEventStatus workspaceId={workspaceId} channelId={draft.channelId} compact />
          </div>
        </div>

        <div className="flex flex-wrap gap-2" data-testid="covers-action-bar">
          <label className="inline-flex">
            <input
              type="file"
              accept="image/*"
              className="hidden"
              data-testid="covers-background-input"
              onChange={(event) => {
                const file = event.target.files?.[0];
                if (!file) {
                  return;
                }
                const reader = new FileReader();
                reader.onload = () => onChange({ ...draft, backgroundUrl: String(reader.result) });
                reader.readAsDataURL(file);
              }}
            />
            <Button type="button" variant="outline" asChild>
              <span>{t('changeBackground')}</span>
            </Button>
          </label>
          <Button type="button" onClick={onSave} disabled={!canManage} data-testid="covers-save">
            {t('save')}
          </Button>
          <Button type="button" variant="outline" onClick={() => void onDisable()} disabled={!canManage} data-testid="covers-disable">
            {t('disable')}
          </Button>
          <Button type="button" variant="outline" onClick={() => void onPreview()} data-testid="covers-preview">
            {t('preview')}
          </Button>
          <Select onValueChange={(value) => addWidget(value as CoverWidgetType)}>
            <SelectTrigger className="w-52" data-testid="covers-add-widget">
              <SelectValue placeholder={t('addWidget')} />
            </SelectTrigger>
            <SelectContent>
              {COVER_WIDGET_TYPES.map((type) => (
                <SelectItem key={type} value={type}>
                  {widgetLabel({ ...newWidget(type, 0), type })}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </div>

        <div
          ref={canvasRef}
          data-testid="covers-canvas"
          className="relative w-full overflow-hidden rounded-md border border-border bg-slate-900"
          style={{ aspectRatio: `${COVER_WIDTH} / ${COVER_HEIGHT}` }}
          onPointerMove={(event) => {
            if (!drag.current || !canvasRef.current) {
              return;
            }
            const rect = canvasRef.current.getBoundingClientRect();
            const point = scaleToCanvas(event.clientX - rect.left, event.clientY - rect.top, rect);
            updateWidgets(
              draft.widgets.widgets.map((widget) =>
                widget.id === drag.current?.id
                  ? clampWidget({ ...widget, x: point.x - drag.current.dx, y: point.y - drag.current.dy })
                  : widget,
              ),
            );
          }}
          onPointerUp={() => {
            drag.current = null;
          }}
        >
          {draft.backgroundUrl ? (
            // eslint-disable-next-line @next/next/no-img-element
            <img src={draft.backgroundUrl} alt="" className="absolute inset-0 h-full w-full object-cover" />
          ) : null}
          <div
            className="pointer-events-none absolute inset-y-0 border-x border-dashed border-amber-300/80"
            style={{
              left: `${(COVER_SAFE_INSET_X / COVER_WIDTH) * 100}%`,
              right: `${(COVER_SAFE_INSET_X / COVER_WIDTH) * 100}%`,
            }}
            data-testid="covers-safe-zone"
          />
          {draft.widgets.gridEnabled ? (
            <div
              className="pointer-events-none absolute inset-0 opacity-30"
              style={{
                backgroundImage:
                  'linear-gradient(to right, rgba(255,255,255,.35) 1px, transparent 1px), linear-gradient(to bottom, rgba(255,255,255,.35) 1px, transparent 1px)',
                backgroundSize: '5% 12.5%',
              }}
              data-testid="covers-grid"
            />
          ) : null}
          {draft.widgets.widgets
            .slice()
            .sort((a, b) => a.z - b.z)
            .map((widget) => (
              <button
                key={widget.id}
                type="button"
                data-testid={`cover-widget-${widget.id}`}
                className={`absolute overflow-hidden rounded border text-left text-xs text-white ${
                  widget.id === selectedWidgetId ? 'border-amber-300' : 'border-white/40'
                }`}
                style={{
                  left: `${(widget.x / COVER_WIDTH) * 100}%`,
                  top: `${(widget.y / COVER_HEIGHT) * 100}%`,
                  width: `${(widget.width / COVER_WIDTH) * 100}%`,
                  height: `${(widget.height / COVER_HEIGHT) * 100}%`,
                  background:
                    widget.type === 'shape'
                      ? String(widget.props.fill ?? '#2563EB')
                      : 'rgba(15,23,42,.55)',
                }}
                onPointerDown={(event) => {
                  const rect = canvasRef.current?.getBoundingClientRect();
                  if (!rect) {
                    return;
                  }
                  const point = scaleToCanvas(event.clientX - rect.left, event.clientY - rect.top, rect);
                  drag.current = { id: widget.id, dx: point.x - widget.x, dy: point.y - widget.y };
                  onSelectWidget(widget.id);
                }}
              >
                {widgetLabel(widget)}
              </button>
            ))}
        </div>
        {previewUrl ? (
          // eslint-disable-next-line @next/next/no-img-element
          <img
            src={previewUrl}
            alt={t('preview')}
            className="w-full rounded-md border object-contain"
            style={{ aspectRatio: `${COVER_WIDTH} / ${COVER_HEIGHT}` }}
            data-testid="covers-preview-image"
          />
        ) : null}
      </section>

      <aside className="space-y-4">
        <section data-testid="covers-layers">
          <h2 className="mb-2 text-sm font-semibold">{t('myWidgets')}</h2>
          <ul className="space-y-1">
            {draft.widgets.widgets
              .slice()
              .sort((a, b) => b.z - a.z)
              .map((widget) => (
                <li key={widget.id} className="flex items-center gap-1">
                  <button
                    type="button"
                    className="flex-1 rounded border px-2 py-1 text-left text-xs"
                    onClick={() => onSelectWidget(widget.id)}
                  >
                    {widgetLabel(widget)}
                  </button>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    onClick={() =>
                      updateWidgets(
                        draft.widgets.widgets.map((item) =>
                          item.id === widget.id ? { ...item, z: item.z + 1 } : item,
                        ),
                      )
                    }
                  >
                    ↑
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    onClick={() =>
                      updateWidgets(
                        draft.widgets.widgets.map((item) =>
                          item.id === widget.id ? { ...item, z: Math.max(0, item.z - 1) } : item,
                        ),
                      )
                    }
                  >
                    ↓
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    data-testid={`cover-delete-widget-${widget.id}`}
                    onClick={() => updateWidgets(draft.widgets.widgets.filter((item) => item.id !== widget.id))}
                  >
                    ×
                  </Button>
                </li>
              ))}
          </ul>
        </section>

        {selected ? (
          <section className="space-y-2" data-testid="covers-widget-editor">
            <h2 className="text-sm font-semibold">{t('widgetSettings')}</h2>
            {selected.type === 'text' ? (
              <>
                <Input
                  value={String(selected.props.text ?? '')}
                  onChange={(event) => updateSelectedProps({ text: event.target.value })}
                />
                <Input
                  value={String(selected.props.font ?? 'SansSerif')}
                  onChange={(event) => updateSelectedProps({ font: event.target.value })}
                />
                <Input
                  type="number"
                  value={String(selected.props.fontSize ?? 36)}
                  onChange={(event) => updateSelectedProps({ fontSize: Number(event.target.value) })}
                />
                <Input
                  value={String(selected.props.color ?? '#FFFFFF')}
                  onChange={(event) => updateSelectedProps({ color: event.target.value })}
                />
                <Select
                  value={String(selected.props.align ?? 'left')}
                  onValueChange={(value) => updateSelectedProps({ align: value })}
                >
                  <SelectTrigger>
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem value="left">{t('alignLeft')}</SelectItem>
                    <SelectItem value="center">{t('alignCenter')}</SelectItem>
                    <SelectItem value="right">{t('alignRight')}</SelectItem>
                  </SelectContent>
                </Select>
              </>
            ) : null}
            {selected.type === 'weather' ? (
              <Input
                value={String(selected.props.city ?? '')}
                onChange={(event) => updateSelectedProps({ city: event.target.value })}
              />
            ) : null}
            {selected.type === 'countdown' ? (
              <Input
                value={String(selected.props.targetAt ?? '')}
                onChange={(event) => updateSelectedProps({ targetAt: event.target.value })}
              />
            ) : null}
            {selected.type === 'shape' ? (
              <>
                <Select
                  value={String(selected.props.shape ?? 'rounded')}
                  onValueChange={(value) => updateSelectedProps({ shape: value })}
                >
                  <SelectTrigger>
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem value="rect">{t('shapeRect')}</SelectItem>
                    <SelectItem value="rounded">{t('shapeRounded')}</SelectItem>
                    <SelectItem value="circle">{t('shapeCircle')}</SelectItem>
                  </SelectContent>
                </Select>
                <Input
                  value={String(selected.props.fill ?? '#2563EB')}
                  onChange={(event) => updateSelectedProps({ fill: event.target.value })}
                />
                <Input
                  type="number"
                  min={0}
                  max={1}
                  step={0.05}
                  value={String(selected.props.opacity ?? 0.8)}
                  onChange={(event) => updateSelectedProps({ opacity: Number(event.target.value) })}
                />
              </>
            ) : null}
            {selected.type === 'icon' ? (
              <Select
                value={String(selected.props.icon ?? 'star')}
                onValueChange={(value) => updateSelectedProps({ icon: value })}
              >
                <SelectTrigger>
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value="star">{t('iconStar')}</SelectItem>
                  <SelectItem value="heart">{t('iconHeart')}</SelectItem>
                  <SelectItem value="check">{t('iconCheck')}</SelectItem>
                  <SelectItem value="clock">{t('iconClock')}</SelectItem>
                </SelectContent>
              </Select>
            ) : null}
            {selected.type === 'json_text' || selected.type === 'rss_news' || selected.type === 'image' ? (
              <Input
                value={String(selected.props.url ?? '')}
                onChange={(event) => updateSelectedProps({ url: event.target.value })}
              />
            ) : null}
            {selected.type === 'json_text' ? (
              <Input
                value={String(selected.props.path ?? '')}
                onChange={(event) => updateSelectedProps({ path: event.target.value })}
              />
            ) : null}
            {selected.type === 'image' ? (
              <input
                type="file"
                accept="image/*"
                data-testid="covers-image-input"
                onChange={(event) => {
                  const file = event.target.files?.[0];
                  if (!file) {
                    return;
                  }
                  const reader = new FileReader();
                  reader.onload = () => updateSelectedProps({ url: String(reader.result) });
                  reader.readAsDataURL(file);
                }}
              />
            ) : null}
            {selected.type === 'youtube_latest' ? (
              <Input
                value={String(selected.props.channelId ?? '')}
                onChange={(event) => updateSelectedProps({ channelId: event.target.value })}
              />
            ) : null}
          </section>
        ) : null}

        <section className="space-y-2" data-testid="covers-settings">
          <h2 className="text-sm font-semibold">{t('coverSettings')}</h2>
          <label className="flex items-center gap-2 text-sm">
            <input
              type="checkbox"
              checked={draft.widgets.gridEnabled}
              data-testid="covers-grid-toggle"
              onChange={(event) => updateWidgets(draft.widgets.widgets, event.target.checked)}
            />
            {t('enableGrid')}
          </label>
          <label className="flex items-center gap-2 text-sm">
            <input
              type="checkbox"
              checked={draft.enabled}
              data-testid="covers-status-toggle"
              onChange={(event) => onChange({ ...draft, enabled: event.target.checked })}
            />
            {t('coverStatus')}
          </label>
          <Input value={draft.name} onChange={(event) => onChange({ ...draft, name: event.target.value })} />
          {canManage ? (
            <Button type="button" variant="outline" onClick={() => void onPublish()} data-testid="covers-publish">
              {t('publishNow')}
            </Button>
          ) : null}
          {canManage ? (
            <Button type="button" variant="outline" onClick={() => void onDelete()}>
              {t('delete')}
            </Button>
          ) : null}
        </section>

        <section data-testid="covers-templates">
          <h2 className="mb-2 text-sm font-semibold">{t('templates')}</h2>
          <div className="space-y-2">
            {templates.map((template) => (
              <button
                key={template.id}
                type="button"
                className="w-full rounded-md border px-3 py-2 text-left text-sm"
                data-testid={`cover-template-${template.id}`}
                onClick={() => onChange({ ...draft, widgets: template.document, name: template.name })}
              >
                <div className="font-medium">{template.name}</div>
                <div className="text-xs text-muted-foreground">{template.description}</div>
              </button>
            ))}
          </div>
        </section>
      </aside>
    </>
  );
}
