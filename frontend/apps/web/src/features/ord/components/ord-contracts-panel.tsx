'use client';

import { zodResolver } from '@hookform/resolvers/zod';
import {
  Badge,
  Button,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  EmptyState,
  Skeleton,
  toast,
} from '@posts/ui';
import { FileText } from 'lucide-react';
import { useTranslations } from 'next-intl';
import { useState } from 'react';
import { Controller, useForm } from 'react-hook-form';

import { FormField } from '@/features/auth/components/form-field';
import { useCan } from '@/shared/hooks/use-can';
import { getErrorMessage } from '@/shared/lib/errors';

import {
  useCreateOrdContract,
  useOrdContractors,
  useOrdContracts,
} from '../hooks/use-ord-queries';
import { VAT_RATES } from '../lib/vat-calculator';
import {
  ORD_PROVIDERS,
  ordContractSchema,
  type OrdContractFormValues,
} from '../model/schemas';

type OrdContractsPanelProps = {
  workspaceId: string;
};

const defaultContractValues: OrdContractFormValues = {
  contractorId: '',
  serial: '',
  dateStart: '',
  dateEnd: '',
  amount: 0,
  vatRate: 'without_vat',
  provider: 'vk_ord',
  selfPromo: false,
};

export function OrdContractsPanel({ workspaceId }: OrdContractsPanelProps) {
  const t = useTranslations('ord');
  const canManage = useCan('ord.contractors.manage', workspaceId);
  const contractsQuery = useOrdContracts(workspaceId);
  const contractorsQuery = useOrdContractors(workspaceId);
  const createMutation = useCreateOrdContract(workspaceId);
  const [dialogOpen, setDialogOpen] = useState(false);

  const {
    register,
    handleSubmit,
    reset,
    control,
    formState: { errors, isSubmitting },
  } = useForm<OrdContractFormValues>({
    resolver: zodResolver(ordContractSchema),
    defaultValues: defaultContractValues,
  });

  const openCreate = () => {
    reset({
      ...defaultContractValues,
      contractorId: contractorsQuery.data?.items?.[0]?.id ?? '',
    });
    setDialogOpen(true);
  };

  const onSubmit = handleSubmit(async (values) => {
    try {
      await createMutation.mutateAsync({
        contractorId: values.contractorId,
        serial: values.serial?.trim() || undefined,
        dateStart: values.dateStart,
        dateEnd: values.dateEnd?.trim() || undefined,
        amount: values.amount,
        vatRate: values.vatRate,
        provider: values.provider,
        selfPromo: values.selfPromo,
        externalId: values.serial?.trim() || `contract-${values.contractorId.slice(0, 8)}`,
      });
      toast({ title: t('contracts.createdTitle') });
      setDialogOpen(false);
    } catch (error) {
      toast({
        variant: 'destructive',
        title: t('contracts.errorTitle'),
        description: getErrorMessage(error, t('contracts.errorTitle')),
      });
    }
  });

  if (contractsQuery.isLoading) {
    return <Skeleton className="h-24 w-full" data-testid="ord-contracts" />;
  }

  const items = contractsQuery.data?.items ?? [];

  return (
    <div className="space-y-4" data-testid="ord-contracts">
      {canManage ? (
        <Button type="button" onClick={openCreate} data-testid="ord-contract-add">
          {t('contracts.add')}
        </Button>
      ) : null}

      {items.length === 0 ? (
        <EmptyState
          icon={<FileText aria-hidden />}
          title={t('contracts.emptyTitle')}
          description={t('contracts.emptyBody')}
        />
      ) : (
        <ul className="divide-y divide-border rounded-md border border-border">
          {items.map((contract) => (
            <li key={contract.id} className="space-y-1 px-4 py-3">
              <div className="flex flex-wrap items-center gap-2">
                <p className="font-medium text-foreground">{contract.serial ?? contract.externalId}</p>
                {contract.provider ? (
                  <Badge variant="secondary">{t(`providers.${contract.provider}`)}</Badge>
                ) : null}
                {contract.status ? <Badge variant="outline">{contract.status}</Badge> : null}
              </div>
              <p className="text-sm text-muted-foreground">
                {contract.dateStart}
                {contract.dateEnd ? ` / ${contract.dateEnd}` : ''}
                {contract.amount != null ? ` · ${contract.amount}` : ''}
              </p>
            </li>
          ))}
        </ul>
      )}

      <Dialog open={dialogOpen} onOpenChange={setDialogOpen}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>{t('contracts.createTitle')}</DialogTitle>
            <DialogDescription>{t('contracts.dialogDescription')}</DialogDescription>
          </DialogHeader>
          <form className="space-y-4" onSubmit={onSubmit} noValidate>
            <div className="space-y-1.5">
              <label htmlFor="ord-contract-contractor" className="text-sm font-medium">
                {t('contracts.contractor')}
              </label>
              <select
                id="ord-contract-contractor"
                className="h-10 w-full rounded-md border border-input bg-background px-3 text-sm"
                data-testid="ord-contract-contractor"
                {...register('contractorId')}
              >
                <option value="">{t('contracts.contractorPlaceholder')}</option>
                {(contractorsQuery.data?.items ?? []).map((item) => (
                  <option key={item.id} value={item.id}>
                    {item.name} ({item.inn})
                  </option>
                ))}
              </select>
              {errors.contractorId ? (
                <p role="alert" className="text-xs text-destructive">
                  {t('validation.contractorRequired')}
                </p>
              ) : null}
            </div>
            <FormField label={t('contracts.serial')} {...register('serial')} />
            <FormField
              label={t('contracts.dateStart')}
              type="date"
              data-testid="ord-contract-date-start"
              error={errors.dateStart ? t('validation.contractDateRequired') : undefined}
              {...register('dateStart')}
            />
            <FormField label={t('contracts.dateEnd')} type="date" {...register('dateEnd')} />
            <FormField
              label={t('contracts.amount')}
              type="number"
              min={0}
              step="0.01"
              data-testid="ord-contract-amount"
              error={errors.amount ? t('validation.amountRequired') : undefined}
              {...register('amount', { valueAsNumber: true })}
            />
            <div className="space-y-1.5">
              <label htmlFor="ord-contract-vat" className="text-sm font-medium">
                {t('contracts.vatRate')}
              </label>
              <Controller
                control={control}
                name="vatRate"
                render={({ field }) => (
                  <select
                    id="ord-contract-vat"
                    className="h-10 w-full rounded-md border border-input bg-background px-3 text-sm"
                    value={field.value}
                    onChange={field.onChange}
                  >
                    {VAT_RATES.map((rate) => (
                      <option key={rate} value={rate}>
                        {t(`connection.vatRates.${rate}`)}
                      </option>
                    ))}
                  </select>
                )}
              />
            </div>
            <div className="space-y-1.5">
              <label htmlFor="ord-contract-provider" className="text-sm font-medium">
                {t('connection.provider')}
              </label>
              <select
                id="ord-contract-provider"
                className="h-10 w-full rounded-md border border-input bg-background px-3 text-sm"
                {...register('provider')}
              >
                {ORD_PROVIDERS.map((value) => (
                  <option key={value} value={value}>
                    {t(`providers.${value}`)}
                  </option>
                ))}
              </select>
            </div>
            <label className="flex items-center gap-2 text-sm">
              <input type="checkbox" {...register('selfPromo')} />
              {t('contracts.selfPromo')}
            </label>
            <DialogFooter className="gap-2 sm:gap-0">
              <Button type="button" variant="outline" onClick={() => setDialogOpen(false)}>
                {t('contractors.cancel')}
              </Button>
              <Button type="submit" disabled={isSubmitting || createMutation.isPending}>
                {t('contractors.save')}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>
    </div>
  );
}
