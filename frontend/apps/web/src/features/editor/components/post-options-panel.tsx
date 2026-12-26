'use client';

import type { PollOptions, PostVariantOptions } from '@posts/api-client';
import type { NetworkId } from '@posts/domain';
import { Input } from '@posts/ui';
import { useTranslations } from 'next-intl';

import { displayPeriodDays } from '../lib/ad-delete-after';
import type { EditorPostOptions, PublishMode } from '../model/types';
import { isOptionSupported } from '../model/option-support';
import {
  presetFromRecurrence,
  recurrenceFromPreset,
  type RecurrencePresetId,
} from '../model/recurrence';
import { FieldLabelTooltip } from './field-label-tooltip';
import { OptionField } from './option-field';
import { RecurrenceTimesField } from './recurrence-times-field';

type PostOptionsPanelProps = {
  options: EditorPostOptions;
  networks: NetworkId[];
  onChange: (next: EditorPostOptions) => void;
  isAd?: boolean;
  adAutoDeleteEnabled?: boolean;
  onDeleteAfterManualChange?: (manual: boolean) => void;
  unpinAtError?: string;
  part?: 'all' | 'publish' | 'task';
  hideRepost?: boolean;
};

const PRESETS: RecurrencePresetId[] = [
  'once',
  'daily',
  'weekdays',
  'weekends',
  'every_n_days',
  'weekly',
  'every_2_weeks',
  'every_3_weeks',
  'monthly',
  'every_2_months',
  'every_3_months',
  'every_6_months',
  'every_12_months',
];

function toLocalInputValue(iso: string): string {
  if (!iso) return '';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '';
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

function fromLocalInputValue(value: string): string {
  const d = new Date(value);
  return Number.isNaN(d.getTime()) ? value : d.toISOString();
}

export function PostOptionsPanel({
  options,
  networks,
  onChange,
  isAd = false,
  adAutoDeleteEnabled = true,
  onDeleteAfterManualChange,
  unpinAtError,
  part = 'all',
  hideRepost = false,
}: PostOptionsPanelProps) {
  const t = useTranslations('editor.options');
  const preset = presetFromRecurrence(options.recurrence);
  const showPublish = part === 'all' || part === 'publish';
  const showTask = part === 'all' || part === 'task';
  const heading =
    part === 'publish' ? t('publishTitle') : part === 'task' ? t('taskTitle') : t('title');

  const patchVariant = (patch: Partial<PostVariantOptions>) => {
    onChange({ ...options, variant: { ...options.variant, ...patch } });
  };

  const unsupported = t('unsupportedNetwork');

  return (
    <section
      aria-label={t('label')}
      className="space-y-4 rounded-lg border border-border bg-card/40 p-4"
      data-testid={part === 'publish' ? 'post-publish-params' : 'post-options-panel'}
    >
      <h2 className="text-sm font-semibold">{heading}</h2>

      {showPublish ? (
      <div className="grid gap-3 sm:grid-cols-2">
        <label className="flex flex-col gap-1 text-sm">
          <span>{t('titleField')}</span>
          <Input
            value={options.title}
            onChange={(event) => onChange({ ...options, title: event.target.value.slice(0, 200) })}
            maxLength={200}
            aria-label={t('titleField')}
          />
        </label>

        <label className="flex flex-col gap-1 text-sm">
          <span>{t('publishMode')}</span>
          <select
            className="h-10 rounded-md border border-input bg-background px-3 text-sm"
            value={options.publishMode}
            aria-label={t('publishMode')}
            onChange={(event) =>
              onChange({ ...options, publishMode: event.target.value as PublishMode })
            }
          >
            <option value="schedule">{t('mode.schedule')}</option>
            <option value="now">{t('mode.now')}</option>
          </select>
        </label>

        <label className="flex flex-col gap-1 text-sm sm:col-span-2">
          <span>{t('scheduledAt')}</span>
          <Input
            type="datetime-local"
            value={toLocalInputValue(options.scheduledAt)}
            aria-label={t('scheduledAt')}
            disabled={options.publishMode === 'now'}
            onChange={(event) =>
              onChange({ ...options, scheduledAt: fromLocalInputValue(event.target.value) })
            }
          />
        </label>

        <label className="flex flex-col gap-1 text-sm">
          <span>{t('recurrence')}</span>
          <select
            className="h-10 rounded-md border border-input bg-background px-3 text-sm"
            value={preset}
            aria-label={t('recurrence')}
            data-testid="recurrence-select"
            onChange={(event) => {
              const next = event.target.value as RecurrencePresetId;
              onChange({
                ...options,
                recurrence: recurrenceFromPreset(
                  next,
                  next === 'every_n_days' ? options.recurrence.interval ?? 2 : undefined,
                  options.recurrence.until,
                  options.recurrence.times,
                ),
              });
            }}
          >
            {PRESETS.map((id) => (
              <option key={id} value={id}>
                {t(`recurrencePreset.${id}`)}
              </option>
            ))}
          </select>
        </label>

        {preset === 'every_n_days' ? (
          <label className="flex flex-col gap-1 text-sm">
            <span>{t('everyNDays')}</span>
            <Input
              type="number"
              min={2}
              max={12}
              value={options.recurrence.interval ?? 2}
              aria-label={t('everyNDays')}
              onChange={(event) =>
                onChange({
                  ...options,
                  recurrence: recurrenceFromPreset(
                    'every_n_days',
                    Number(event.target.value) || 2,
                    options.recurrence.until,
                    options.recurrence.times,
                  ),
                })
              }
            />
          </label>
        ) : null}

        <RecurrenceTimesField
          times={
            options.recurrence.times?.length
              ? options.recurrence.times
              : []
          }
          onChange={(times) => {
            onChange({
              ...options,
              recurrence: {
                ...options.recurrence,
                times: times.length ? times : undefined,
              },
            });
          }}
        />
      </div>
      ) : null}

      {showPublish ? (
      <div className="grid gap-3 sm:grid-cols-2" data-testid="post-options-flags">
        <OptionField supported={isOptionSupported('signed', networks)} unsupportedHint={unsupported}>
          <label className="flex items-center gap-2 text-sm">
            <input
              type="checkbox"
              checked={Boolean(options.variant.signed)}
              onChange={(event) => patchVariant({ signed: event.target.checked })}
              data-testid="option-signed"
            />
            {t('signed')}
          </label>
        </OptionField>

        <OptionField supported={isOptionSupported('mute', networks)} unsupportedHint={unsupported}>
          <label className="flex items-center gap-2 text-sm">
            <input
              type="checkbox"
              checked={Boolean(options.variant.mute)}
              onChange={(event) => patchVariant({ mute: event.target.checked })}
            />
            {t('mute')}
          </label>
        </OptionField>

        <OptionField
          supported={isOptionSupported('closeComments', networks)}
          unsupportedHint={unsupported}
        >
          <label className="flex items-center gap-2 text-sm">
            <input
              type="checkbox"
              checked={Boolean(options.variant.closeComments)}
              onChange={(event) => patchVariant({ closeComments: event.target.checked })}
            />
            {t('closeComments')}
          </label>
        </OptionField>

        <OptionField
          className="sm:col-span-2"
          supported={isOptionSupported('pin', networks)}
          unsupportedHint={unsupported}
        >
          <div className="flex flex-col gap-2 sm:col-span-2">
            <label className="flex items-center gap-2 text-sm">
              <input
                type="checkbox"
                checked={Boolean(options.variant.pin)}
                data-testid="option-pin"
                onChange={(event) => {
                  const pin = event.target.checked;
                  patchVariant(pin ? { pin: true } : { pin: false, unpinAt: undefined });
                }}
              />
              {t('pin')}
            </label>
            {options.variant.pin && isOptionSupported('unpinAt', networks) ? (
              <label className="flex flex-col gap-1 text-sm pl-6" data-testid="option-unpin-at">
                <span>{t('unpinAtLabel')}</span>
                <Input
                  type="datetime-local"
                  value={toLocalInputValue(options.variant.unpinAt ?? '')}
                  aria-label={t('unpinAtLabel')}
                  aria-invalid={Boolean(unpinAtError) || undefined}
                  onChange={(event) =>
                    patchVariant({
                      unpinAt: event.target.value
                        ? fromLocalInputValue(event.target.value)
                        : undefined,
                    })
                  }
                />
                <span className="text-xs text-muted-foreground">{t('unpinAtHint')}</span>
                {unpinAtError ? (
                  <span className="text-xs text-destructive" role="alert">
                    {unpinAtError}
                  </span>
                ) : null}
              </label>
            ) : null}
          </div>
        </OptionField>
      </div>
      ) : null}

      {showTask ? (
      <>
      <label className="flex items-center gap-2 text-sm">
        <input
          type="checkbox"
          checked={options.removeAfterPublish}
          onChange={(event) =>
            onChange({ ...options, removeAfterPublish: event.target.checked })
          }
        />
        {t('removeAfterPublish')}
      </label>

      <label className="flex flex-col gap-1 text-sm" data-testid="option-delete-task-at">
        <span>{t('deleteTaskAt')}</span>
        <Input
          type="datetime-local"
          value={toLocalInputValue(options.deleteTaskAt ?? '')}
          aria-label={t('deleteTaskAt')}
          onChange={(event) =>
            onChange({
              ...options,
              deleteTaskAt: event.target.value ? fromLocalInputValue(event.target.value) : null,
            })
          }
        />
        <span className="text-xs text-muted-foreground">{t('deleteTaskAtHint')}</span>
      </label>

      <div className="grid gap-3 sm:grid-cols-2">
        <OptionField supported={isOptionSupported('donutDays', networks)} unsupportedHint={unsupported}>
          <label className="flex flex-col gap-1 text-sm">
            <FieldLabelTooltip label={t('donutDays')} tooltip={t('donutDaysTooltip')} />
            <Input
              type="number"
              min={0}
              max={7}
              value={options.variant.donutDays ?? 0}
              aria-label={t('donutDays')}
              data-testid="option-donut"
              onChange={(event) =>
                patchVariant({
                  donutDays: Math.min(7, Math.max(0, Number(event.target.value) || 0)),
                })
              }
            />
          </label>
        </OptionField>

        <OptionField
          supported={isOptionSupported('coOwnerIds', networks)}
          unsupportedHint={unsupported}
        >
          <label className="flex flex-col gap-1 text-sm">
            <span>{t('coOwners')}</span>
            <Input
              value={(options.variant.coOwnerIds ?? []).join(',')}
              aria-label={t('coOwners')}
              data-testid="option-coowners"
              placeholder="-123456"
              onChange={(event) =>
                patchVariant({
                  coOwnerIds: event.target.value
                    .split(',')
                    .map((item) => item.trim())
                    .filter(Boolean)
                    .slice(0, 4),
                })
              }
            />
          </label>
        </OptionField>

        <OptionField
          supported={isOptionSupported('firstComment', networks)}
          unsupportedHint={unsupported}
        >
          <label className="flex flex-col gap-1 text-sm sm:col-span-2">
            <span>{t('firstComment')}</span>
            <Input
              id="editor-first-comment"
              value={options.variant.firstComment ?? ''}
              aria-label={t('firstComment')}
              onChange={(event) => patchVariant({ firstComment: event.target.value })}
            />
          </label>
        </OptionField>

        <OptionField
          supported={isOptionSupported('copyrightUrl', networks)}
          unsupportedHint={unsupported}
        >
          <label className="flex flex-col gap-1 text-sm">
            <span>{t('copyrightUrl')}</span>
            <Input
              id="editor-copyright-url"
              type="url"
              value={options.variant.copyrightUrl ?? ''}
              aria-label={t('copyrightUrl')}
              onChange={(event) => patchVariant({ copyrightUrl: event.target.value })}
            />
          </label>
        </OptionField>

      </div>

      <OptionField supported={isOptionSupported('poll', networks)} unsupportedHint={unsupported}>
        <PollEditor
          value={options.variant.poll}
          onChange={(poll) => patchVariant({ poll })}
          label={t('poll')}
          questionLabel={t('pollQuestion')}
          answersLabel={t('pollAnswers')}
        />
      </OptionField>

      {hideRepost ? null : (
        <RepostFields options={options} networks={networks} onChange={onChange} />
      )}

      <OptionField supported={isOptionSupported('buttons', networks)} unsupportedHint={unsupported}>
        <label className="flex flex-col gap-1 text-sm">
          <span>{t('buttons')}</span>
          <Input
            value={(options.variant.buttons ?? [])
              .map((button) => `${button.text ?? ''}|${button.url ?? ''}`)
              .join('; ')}
            aria-label={t('buttons')}
            data-testid="option-buttons"
            placeholder="Купить|https://example.com"
            onChange={(event) => {
              const buttons = event.target.value
                .split(';')
                .map((chunk) => chunk.trim())
                .filter(Boolean)
                .slice(0, 10)
                .map((chunk) => {
                  const [text, url] = chunk.split('|').map((part) => part.trim());
                  return { text: text ?? '', url: url ?? '' };
                });
              patchVariant({ buttons });
            }}
          />
        </label>
      </OptionField>

      <OptionField supported={isOptionSupported('geo', networks)} unsupportedHint={unsupported}>
        <div id="editor-geo" className="grid gap-2 sm:grid-cols-2" data-testid="option-geo">
          <label className="flex flex-col gap-1 text-sm">
            <span>{t('geoLat')}</span>
            <Input
              type="number"
              step="any"
              value={options.variant.geo?.lat ?? ''}
              aria-label={t('geoLat')}
              placeholder="55.751244"
              onChange={(event) => {
                const lat = event.target.value === '' ? undefined : Number(event.target.value);
                const lon = options.variant.geo?.lon;
                if (lat == null && lon == null) {
                  patchVariant({ geo: undefined });
                  return;
                }
                patchVariant({ geo: { lat, lon } });
              }}
            />
          </label>
          <label className="flex flex-col gap-1 text-sm">
            <span>{t('geoLon')}</span>
            <Input
              type="number"
              step="any"
              value={options.variant.geo?.lon ?? ''}
              aria-label={t('geoLon')}
              placeholder="37.618423"
              onChange={(event) => {
                const lon = event.target.value === '' ? undefined : Number(event.target.value);
                const lat = options.variant.geo?.lat;
                if (lat == null && lon == null) {
                  patchVariant({ geo: undefined });
                  return;
                }
                patchVariant({ geo: { lat, lon } });
              }}
            />
          </label>
        </div>
      </OptionField>

      <OptionField
        supported={isOptionSupported('actionButton', networks)}
        unsupportedHint={unsupported}
      >
        <div className="grid gap-2 sm:grid-cols-2" data-testid="option-action-button">
          <label className="flex flex-col gap-1 text-sm">
            <span>{t('actionButtonTitle')}</span>
            <Input
              value={actionButtonField(options.variant.actionButton, 'title')}
              aria-label={t('actionButtonTitle')}
              placeholder={t('actionButtonTitlePlaceholder')}
              onChange={(event) => {
                const title = event.target.value.trim();
                const url = actionButtonField(options.variant.actionButton, 'url');
                if (!title && !url) {
                  patchVariant({ actionButton: undefined });
                  return;
                }
                patchVariant({
                  actionButton: toActionButton(title, url),
                });
              }}
            />
          </label>
          <label className="flex flex-col gap-1 text-sm">
            <span>{t('actionButtonUrl')}</span>
            <Input
              type="url"
              value={actionButtonField(options.variant.actionButton, 'url')}
              aria-label={t('actionButtonUrl')}
              placeholder="https://example.com"
              onChange={(event) => {
                const url = event.target.value.trim();
                const title = actionButtonField(options.variant.actionButton, 'title');
                if (!title && !url) {
                  patchVariant({ actionButton: undefined });
                  return;
                }
                patchVariant({
                  actionButton: toActionButton(title, url),
                });
              }}
            />
          </label>
          <p className="text-xs text-muted-foreground sm:col-span-2">{t('actionButtonHint')}</p>
        </div>
      </OptionField>

      <div className="grid gap-3 sm:grid-cols-2">
        <OptionField
          supported={isOptionSupported('deleteAfter', networks)}
          unsupportedHint={unsupported}
        >
          <label className="flex flex-col gap-1 text-sm">
            <span>{t('deleteAfter')}</span>
            <Input
              type="datetime-local"
              value={toLocalInputValue(options.variant.deleteAfter ?? '')}
              aria-label={t('deleteAfter')}
              data-testid="option-delete-after"
              onChange={(event) => {
                onDeleteAfterManualChange?.(true);
                patchVariant({
                  deleteAfter: event.target.value
                    ? fromLocalInputValue(event.target.value)
                    : undefined,
                });
              }}
            />
            {isAd && adAutoDeleteEnabled && !options.variant.deleteAfter ? (
              <span className="text-xs text-muted-foreground">
                {t('deleteAfterAdHint', { days: displayPeriodDays(options.ad) })}
              </span>
            ) : null}
          </label>
        </OptionField>

        <label className="flex flex-col gap-1 text-sm">
          <span>{t('stopAt')}</span>
          <Input
            type="datetime-local"
            value={toLocalInputValue(options.stopAt ?? '')}
            aria-label={t('stopAt')}
            onChange={(event) =>
              onChange({
                ...options,
                stopAt: event.target.value ? fromLocalInputValue(event.target.value) : null,
              })
            }
          />
        </label>
      </div>
      </>
      ) : null}

      {showPublish ? (
        <OptionField
          supported={isOptionSupported('primaryAttachmentsMode', networks)}
          unsupportedHint={unsupported}
        >
          <label className="flex flex-col gap-1 text-sm">
            <span>{t('attachmentsMode')}</span>
            <select
              className="h-10 rounded-md border border-input bg-background px-3 text-sm"
              value={options.variant.primaryAttachmentsMode ?? 'grid'}
              aria-label={t('attachmentsMode')}
              onChange={(event) => patchVariant({ primaryAttachmentsMode: event.target.value })}
            >
              <option value="grid">{t('attachments.grid')}</option>
              <option value="carousel">{t('attachments.carousel')}</option>
            </select>
          </label>
        </OptionField>
      ) : null}
    </section>
  );
}

export function RepostFields({
  options,
  networks,
  onChange,
}: {
  options: EditorPostOptions;
  networks: NetworkId[];
  onChange: (next: EditorPostOptions) => void;
}) {
  const t = useTranslations('editor.options');
  return (
    <OptionField
      supported={isOptionSupported('repost', networks)}
      unsupportedHint={t('unsupportedNetwork')}
    >
      <div className="grid gap-2 sm:grid-cols-2" data-testid="option-repost">
        <label className="flex flex-col gap-1 sm:col-span-2">
          <span className="text-base font-semibold text-primary">{t('repostUrl')}</span>
          <Input
            type="url"
            value={options.repost?.url ?? ''}
            aria-label={t('repostUrl')}
            onChange={(event) => {
              const url = event.target.value.trim();
              onChange({
                ...options,
                repost: url
                  ? {
                      url,
                      comment: options.repost?.comment ?? '',
                      network: networks.includes('vk')
                        ? 'vk'
                        : networks.includes('tg')
                          ? 'tg'
                          : 'ok',
                    }
                  : null,
              });
            }}
          />
        </label>
        <label className="flex flex-col gap-1 sm:col-span-2">
          <span className="text-base font-semibold text-primary">{t('repostComment')}</span>
          <Input
            value={options.repost?.comment ?? ''}
            aria-label={t('repostComment')}
            disabled={!options.repost?.url}
            onChange={(event) =>
              onChange({
                ...options,
                repost: options.repost
                  ? { ...options.repost, comment: event.target.value }
                  : null,
              })
            }
          />
        </label>
      </div>
    </OptionField>
  );
}

function actionButtonField(
  button: PostVariantOptions['actionButton'] | undefined,
  key: 'title' | 'url',
): string {
  if (!button || typeof button !== 'object') return '';
  const value = (button as Record<string, unknown>)[key];
  return typeof value === 'string' ? value : '';
}

function toActionButton(title: string, url: string): PostVariantOptions['actionButton'] {
  return { type: 'open_url', title, url } as unknown as PostVariantOptions['actionButton'];
}

function PollEditor({
  value,
  onChange,
  label,
  questionLabel,
  answersLabel,
}: {
  value?: PollOptions;
  onChange: (poll: PollOptions | undefined) => void;
  label: string;
  questionLabel: string;
  answersLabel: string;
}) {
  const poll = value ?? { question: '', answers: ['', ''] };
  return (
    <div
      id="editor-poll"
      className="space-y-2 rounded-md border border-dashed border-border p-3"
      data-testid="option-poll"
    >
      <p className="text-sm font-medium">{label}</p>
      <label className="flex flex-col gap-1 text-sm">
        <span>{questionLabel}</span>
        <Input
          value={poll.question ?? ''}
          aria-label={questionLabel}
          onChange={(event) => {
            const question = event.target.value;
            if (!question && !(poll.answers ?? []).some(Boolean)) {
              onChange(undefined);
              return;
            }
            onChange({ ...poll, question });
          }}
        />
      </label>
      <label className="flex flex-col gap-1 text-sm">
        <span>{answersLabel}</span>
        <Input
          value={(poll.answers ?? []).join(' | ')}
          aria-label={answersLabel}
          placeholder="Вариант 1 | Вариант 2"
          onChange={(event) => {
            const answers = event.target.value
              .split('|')
              .map((item) => item.trim())
              .filter(Boolean);
            if (!poll.question && answers.length === 0) {
              onChange(undefined);
              return;
            }
            onChange({ question: poll.question ?? '', answers: answers.length >= 2 ? answers : ['', ''] });
          }}
        />
      </label>
    </div>
  );
}
