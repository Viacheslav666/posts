'use client';

import { useCallback, useLayoutEffect, useState } from 'react';

import {
  SIDEBAR_WIDTH_DEFAULT,
  applySidebarWidth,
  readSidebarWidth,
  resetSidebarWidth,
  writeSidebarWidth,
} from './sidebar-width';

export function useSidebarWidth(enabled: boolean) {
  const [width, setWidth] = useState(SIDEBAR_WIDTH_DEFAULT);
  const [resizing, setResizing] = useState(false);

  useLayoutEffect(() => {
    if (!enabled) {
      return;
    }
    const stored = readSidebarWidth();
    setWidth(stored);
    applySidebarWidth(stored);
  }, [enabled]);

  const setLiveWidth = useCallback((next: number) => {
    const applied = applySidebarWidth(next);
    setWidth(applied);
    return applied;
  }, []);

  const commitWidth = useCallback(
    (next: number) => {
      const applied = setLiveWidth(next);
      writeSidebarWidth(applied);
      return applied;
    },
    [setLiveWidth],
  );

  const reset = useCallback(() => {
    const applied = resetSidebarWidth();
    setWidth(applied);
    return applied;
  }, []);

  return { width, resizing, setResizing, setLiveWidth, commitWidth, reset };
}
