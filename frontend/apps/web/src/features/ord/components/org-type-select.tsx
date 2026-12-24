'use client';

import { useTranslations } from 'next-intl';

import { ORD_ORG_TYPES, type OrdOrgType } from '../lib/org-types';

type OrgTypeSelectProps = {
  id?: string;
  value: string;
  invalid?: boolean;
  testId?: string;
  includeForeign?: boolean;
  onChange: (value: OrdOrgType) => void;
};

export function OrgTypeSelect({
  id,
  value,
  invalid,
  testId,
  includeForeign = true,
  onChange,
}: OrgTypeSelectProps) {
  const t = useTranslations('ord.orgTypes');
  const options = includeForeign
    ? ORD_ORG_TYPES
    : ORD_ORG_TYPES.filter((item) => !item.startsWith('foreign_'));

  return (
    <select
      id={id}
      className="h-10 w-full rounded-md border border-input bg-background px-3 text-sm"
      value={value}
      aria-invalid={invalid}
      data-testid={testId}
      onChange={(event) => onChange(event.target.value as OrdOrgType)}
    >
      {options.map((item) => (
        <option key={item} value={item}>
          {t(item)}
        </option>
      ))}
    </select>
  );
}
