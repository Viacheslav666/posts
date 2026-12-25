'use client';

import { NotificationSettingsForm } from '@/features/notifications/components/notification-settings-form';
import { ProfileSettingsForm } from '@/features/settings/components/profile-settings-form';
import { SecuritySettingsPanel } from '@/features/settings/components/security-settings-panel';
import { SettingsHub } from '@/features/settings/components/settings-hub';
import { WorkspaceSettingsPanel } from '@/features/workspace/components/workspace-settings-panel';

type SettingsTabProps = {
  workspaceId: string;
  section?: string | null;
};

export function SettingsTab({ workspaceId, section }: SettingsTabProps) {
  return (
    <div className="space-y-4" data-testid="account-tab-settings">
      {section === 'profile' ? <ProfileSettingsForm workspaceId={workspaceId} /> : null}
      {section === 'security' ? <SecuritySettingsPanel workspaceId={workspaceId} /> : null}
      {section === 'notifications' ? <NotificationSettingsForm workspaceId={workspaceId} /> : null}
      {section === 'workspace' ? <WorkspaceSettingsPanel workspaceId={workspaceId} /> : null}
      {!section || section === 'hub' ? <SettingsHub workspaceId={workspaceId} /> : null}
    </div>
  );
}
