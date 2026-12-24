export const ORD_ORG_TYPES = [
  'juridical',
  'ip',
  'physical',
  'self_employed',
  'foreign_juridical',
  'foreign_physical',
] as const;

export type OrdOrgType = (typeof ORD_ORG_TYPES)[number];

export const ORD_ORG_TYPES_PRIMARY = ['juridical', 'ip', 'physical', 'self_employed'] as const;

export function isPhysicalLikeOrgType(orgType: string | undefined): boolean {
  return orgType === 'physical' || orgType === 'ip' || orgType === 'self_employed';
}

export function isOrdOrgType(value: string | undefined): value is OrdOrgType {
  return Boolean(value && (ORD_ORG_TYPES as readonly string[]).includes(value));
}
