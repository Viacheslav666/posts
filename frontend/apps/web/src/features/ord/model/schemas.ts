import { z } from 'zod';

import { isValidInn } from '@/shared/lib/inn';

import { ORD_ORG_TYPES } from '../lib/org-types';

export const ORD_PROVIDERS = ['vk_ord', 'yandex_ord'] as const;

export const ORD_CONNECTION_ROLES = ['advertiser', 'publisher'] as const;

export const ordConnectionSchema = z.object({
  provider: z.enum(ORD_PROVIDERS),
  apiKey: z.string().optional(),
  publisherInn: z.string().min(1, { message: 'publisherInnRequired' }),
  publisherName: z.string().min(1, { message: 'publisherNameRequired' }),
  orgType: z.enum(ORD_ORG_TYPES, { message: 'orgTypeRequired' }),
  phone: z.string().optional(),
  address: z.string().min(1, { message: 'addressRequired' }),
  vatRate: z.enum(['without_vat', '0', '5', '7', '10', '20', '22']),
  roles: z
    .array(z.enum(ORD_CONNECTION_ROLES))
    .min(1, { message: 'rolesRequired' }),
  isForeign: z.boolean(),
  notifyProblems: z.boolean(),
  responsibilityAccepted: z.boolean().refine((value) => value === true, {
    message: 'responsibilityRequired',
  }),
});

export type OrdConnectionFormValues = z.infer<typeof ordConnectionSchema>;

export const ordContractorSchema = z
  .object({
    inn: z
      .string()
      .min(1, { message: 'innRequired' })
      .refine((value) => isValidInn(value), { message: 'ad_inn_invalid' }),
    name: z.string().min(1, { message: 'nameRequired' }),
    orgType: z.enum(ORD_ORG_TYPES, { message: 'orgTypeRequired' }),
    kpp: z.string().optional(),
    phone: z.string().optional(),
    address: z.string().min(1, { message: 'addressRequired' }),
    countryOksm: z.string().optional(),
  })
  .superRefine((values, ctx) => {
    const inn = values.inn.replace(/\D/g, '');
    if (
      (values.orgType === 'physical' ||
        values.orgType === 'ip' ||
        values.orgType === 'self_employed') &&
      inn.length !== 12
    ) {
      ctx.addIssue({ code: 'custom', path: ['inn'], message: 'innPhysical12' });
    }
    if (values.orgType === 'juridical' && inn.length !== 10) {
      ctx.addIssue({ code: 'custom', path: ['inn'], message: 'innJuridical10' });
    }
    if (values.orgType === 'juridical' && !values.kpp?.trim()) {
      ctx.addIssue({ code: 'custom', path: ['kpp'], message: 'kppRequired' });
    }
  });

export const ordContractSchema = z.object({
  contractorId: z.string().min(1, { message: 'contractorRequired' }),
  serial: z.string().optional(),
  dateStart: z.string().min(1, { message: 'contractDateRequired' }),
  dateEnd: z.string().optional(),
  amount: z.number().gt(0, { message: 'amountRequired' }),
  vatRate: z.enum(['without_vat', '0', '5', '7', '10', '20', '22']),
  provider: z.enum(ORD_PROVIDERS),
  selfPromo: z.boolean(),
});

export type OrdContractFormValues = z.infer<typeof ordContractSchema>;

export type OrdContractorFormValues = z.infer<typeof ordContractorSchema>;
