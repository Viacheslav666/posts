import type { HTMLAttributes, ReactNode } from 'react';

import { cn } from '../lib/utils';

export type SettingsSectionProps = HTMLAttributes<HTMLFieldSetElement> & {
  title: string;
  description?: string;
  children: ReactNode;
  /** Grabber settings: larger centered titles and hints. */
  centered?: boolean;
};

/**
 * Accessible settings group: fieldset + legend for form parity sections.
 */
export function SettingsSection({
  title,
  description,
  children,
  className,
  centered = false,
  ...props
}: SettingsSectionProps) {
  return (
    <fieldset
      className={cn('space-y-3 rounded-md border border-border p-4', className)}
      {...props}
    >
      <legend
        className={cn(
          'px-1 font-semibold text-foreground',
          centered ? 'w-full text-center text-lg' : 'text-sm',
        )}
      >
        {title}
      </legend>
      {description ? (
        <p
          className={cn(
            'text-muted-foreground',
            centered ? 'text-center text-base font-semibold text-foreground' : 'text-xs',
          )}
        >
          {description}
        </p>
      ) : null}
      <div className="space-y-3">{children}</div>
    </fieldset>
  );
}
