export const SIDEBAR_WIDTH_MIN = 220;
export const SIDEBAR_WIDTH_MAX = 380;
export const SIDEBAR_WIDTH_DEFAULT = 272;
export const SIDEBAR_WIDTH_STORAGE_KEY = 'posts.sidebar.width';
export const SIDEBAR_WIDTH_CSS_VAR = '--sidebar-width';

export function clampSidebarWidth(value: number): number {
  if (!Number.isFinite(value)) {
    return SIDEBAR_WIDTH_DEFAULT;
  }
  return Math.min(SIDEBAR_WIDTH_MAX, Math.max(SIDEBAR_WIDTH_MIN, Math.round(value)));
}

export function parseSidebarWidth(raw: string | null | undefined): number {
  if (raw == null || raw.trim() === '') {
    return SIDEBAR_WIDTH_DEFAULT;
  }
  const parsed = Number.parseInt(raw, 10);
  if (!Number.isFinite(parsed)) {
    return SIDEBAR_WIDTH_DEFAULT;
  }
  return clampSidebarWidth(parsed);
}

export function readSidebarWidth(): number {
  if (typeof window === 'undefined') {
    return SIDEBAR_WIDTH_DEFAULT;
  }
  try {
    return parseSidebarWidth(window.localStorage.getItem(SIDEBAR_WIDTH_STORAGE_KEY));
  } catch {
    return SIDEBAR_WIDTH_DEFAULT;
  }
}

export function writeSidebarWidth(width: number): number {
  const next = clampSidebarWidth(width);
  if (typeof window === 'undefined') {
    return next;
  }
  try {
    window.localStorage.setItem(SIDEBAR_WIDTH_STORAGE_KEY, String(next));
  } catch {
    // Ignore quota errors and private mode.
  }
  return next;
}

export function applySidebarWidth(width: number): number {
  const next = clampSidebarWidth(width);
  if (typeof document !== 'undefined') {
    document.documentElement.style.setProperty(SIDEBAR_WIDTH_CSS_VAR, `${next}px`);
  }
  return next;
}

export function resetSidebarWidth(): number {
  if (typeof window !== 'undefined') {
    try {
      window.localStorage.removeItem(SIDEBAR_WIDTH_STORAGE_KEY);
    } catch {
      // Ignore quota errors and private mode.
    }
  }
  if (typeof document !== 'undefined') {
    document.documentElement.style.removeProperty(SIDEBAR_WIDTH_CSS_VAR);
  }
  return SIDEBAR_WIDTH_DEFAULT;
}

/** Runs before paint so a stored width does not flash the default size. */
export const SIDEBAR_WIDTH_BOOT_SCRIPT = `(function(){try{var raw=localStorage.getItem('${SIDEBAR_WIDTH_STORAGE_KEY}');if(raw==null||raw==='')return;var n=parseInt(raw,10);if(!isFinite(n))return;if(n<${SIDEBAR_WIDTH_MIN})n=${SIDEBAR_WIDTH_MIN};if(n>${SIDEBAR_WIDTH_MAX})n=${SIDEBAR_WIDTH_MAX};document.documentElement.style.setProperty('${SIDEBAR_WIDTH_CSS_VAR}',n+'px');}catch(e){}})();`;
