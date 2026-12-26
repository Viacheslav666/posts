export const SIDEBAR_COLLAPSED_KEY = 'posts:sidebar-collapsed';
export const SIDEBAR_COLLAPSED_WIDTH_PX = 64;

export function readSidebarCollapsed(): boolean {
  if (typeof window === 'undefined') {
    return false;
  }
  try {
    return window.localStorage.getItem(SIDEBAR_COLLAPSED_KEY) === '1';
  } catch {
    return false;
  }
}

export function writeSidebarCollapsed(collapsed: boolean): void {
  if (typeof window === 'undefined') {
    return;
  }
  try {
    window.localStorage.setItem(SIDEBAR_COLLAPSED_KEY, collapsed ? '1' : '0');
  } catch {
    // Ignore quota or private-mode write failures; the in-memory state still updates.
  }
}
