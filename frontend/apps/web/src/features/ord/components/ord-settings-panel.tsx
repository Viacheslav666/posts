'use client';

import { EmptyState, Tabs, TabsContent, TabsList, TabsTrigger } from '@posts/ui';
import { ShieldOff } from 'lucide-react';
import { usePathname, useRouter, useSearchParams } from 'next/navigation';
import { useTranslations } from 'next-intl';
import { useEffect, useState } from 'react';

import { useCan } from '@/shared/hooks/use-can';

import { OrdConnectionForm } from './ord-connection-form';
import { OrdContractorsPanel } from './ord-contractors-panel';
import { OrdContractsPanel } from './ord-contracts-panel';
import { OrdMarkedPostsPanel } from './ord-marked-posts-panel';
import { OrdReportsPanel } from './ord-reports-panel';

type OrdTab = 'connection' | 'contractors' | 'contracts' | 'registry' | 'reports';

type OrdSettingsPanelProps = {
  workspaceId: string;
  initialTab?: OrdTab;
};

const ORD_TABS: OrdTab[] = ['connection', 'contractors', 'contracts', 'registry', 'reports'];

function parseOrdTab(value: string | null | undefined, fallback: OrdTab): OrdTab {
  return ORD_TABS.find((item) => item === value) ?? fallback;
}

export function OrdSettingsPanel({ workspaceId, initialTab = 'connection' }: OrdSettingsPanelProps) {
  const t = useTranslations('ord');
  const canView = useCan('ord.view', workspaceId);
  const router = useRouter();
  const pathname = usePathname() ?? `/app/${workspaceId}/ord`;
  const searchParams = useSearchParams();
  const urlTab = searchParams
    ? parseOrdTab(searchParams.get('tab'), 'connection')
    : initialTab;
  const [tab, setTab] = useState<OrdTab>(urlTab);
  useEffect(() => {
    setTab(urlTab);
  }, [urlTab]);

  if (!canView) {
    return (
      <EmptyState
        icon={<ShieldOff aria-hidden />}
        title={t('forbiddenTitle')}
        description={t('forbiddenBody')}
      />
    );
  }

  return (
    <div
      className="mx-auto flex w-full max-w-6xl flex-col gap-6"
      data-testid="ord-settings-page"
    >
      <div>
        <h1 className="text-2xl font-semibold text-foreground">{t('title')}</h1>
        <p className="mt-1 text-sm text-muted-foreground">{t('description')}</p>
      </div>

      <Tabs
        value={tab}
        onValueChange={(value) => {
          const next = parseOrdTab(value, 'connection');
          setTab(next);
          const params = new URLSearchParams(searchParams?.toString() ?? '');
          if (next === 'connection') {
            params.delete('tab');
          } else {
            params.set('tab', next);
          }
          const query = params.toString();
          router.replace(query ? `${pathname}?${query}` : pathname, { scroll: false });
        }}
      >
        <TabsList className="flex h-auto w-full flex-wrap justify-start gap-1">
          <TabsTrigger value="connection">{t('tabs.connection')}</TabsTrigger>
          <TabsTrigger value="contractors">{t('tabs.contractors')}</TabsTrigger>
          <TabsTrigger value="contracts">{t('tabs.contracts')}</TabsTrigger>
          <TabsTrigger value="registry" data-testid="ord-tab-registry">
            {t('tabs.registry')}
          </TabsTrigger>
          <TabsTrigger value="reports" data-testid="ord-tab-reports">
            {t('tabs.reports')}
          </TabsTrigger>
        </TabsList>

        <TabsContent value="connection" className="pt-4">
          <OrdConnectionForm workspaceId={workspaceId} />
        </TabsContent>

        <TabsContent value="contractors" className="pt-4">
          <OrdContractorsPanel workspaceId={workspaceId} />
        </TabsContent>

        <TabsContent value="contracts" className="pt-4">
          <OrdContractsPanel workspaceId={workspaceId} />
        </TabsContent>

        <TabsContent value="registry" className="pt-4">
          <OrdMarkedPostsPanel workspaceId={workspaceId} />
        </TabsContent>

        <TabsContent value="reports" className="pt-4">
          <OrdReportsPanel workspaceId={workspaceId} />
        </TabsContent>
      </Tabs>
    </div>
  );
}