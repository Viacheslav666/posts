'use client';

import { SettingsHub } from '@/features/settings/components/settings-hub';

import { CabinetId } from './cabinet-id';
import { CabinetMembersPanel } from './cabinet-members-panel';

type CabinetPageProps = {
  workspaceId: string;
};

export function CabinetPage({ workspaceId }: CabinetPageProps) {
  return (
    <div className="mx-auto flex w-full max-w-5xl flex-col gap-6" data-testid="cabinet-page">
      <CabinetId />
      <SettingsHub workspaceId={workspaceId} />
      <CabinetMembersPanel />
    </div>
  );
}
