'use client';

import { cn } from '@posts/ui';
import {
  BadgeCheck,
  Ban,
  BarChart3,
  CalendarDays,
  ChevronLeft,
  ChevronRight,
  CreditCard,
  FolderKanban,
  FolderOpen,
  GitBranch,
  Image as ImageIcon,
  Inbox,
  LayoutDashboard,
  Clapperboard,
  Megaphone,
  MessageSquarePlus,
  MessagesSquare,
  Radio,
  Settings,
  Sparkles,
  UserRound,
  Star,
  Trophy,
  Terminal,
  Bot,
  Users,
  Workflow,
  Repeat,
  Wrench,
  type LucideIcon,
} from 'lucide-react';
import Link from 'next/link';
import { usePathname, useSearchParams } from 'next/navigation';
import { useTranslations } from 'next-intl';
import { useEffect, useMemo, useRef, useState } from 'react';

import { useQuery } from '@tanstack/react-query';

import { getAccountOverview } from '@/features/account/api/account-api';
import { formatSubscriptionStatus } from '@/features/account/model/subscription-status';
import { useMe } from '@/shared/hooks/use-me';

import { WorkspaceSwitcher } from './workspace-switcher';
import { UserAccountMenu } from './user-account-menu';
import { NavSubmenu } from './nav-submenu';
import { SidebarResizeHandle } from './sidebar-resize-handle';
import { useNavAccess } from './use-nav-access';
import { useNavBadges } from './use-nav-badges';
import { useSidebarWidth } from './use-sidebar-width';
import {
  activeChildId,
  activeItemId,
  buildNav,
  filterNav,
  formatBadge,
  readFavorites,
  toggleFavorite,
  toggleOpenId,
  type NavBadgeKey,
  type NavIcon,
  type NavItem,
} from './nav-model';
import { readSidebarCollapsed, writeSidebarCollapsed } from './sidebar-collapse';

const ICONS: Record<NavIcon, LucideIcon> = {
  dashboard: LayoutDashboard,
  calendar: CalendarDays,
  inbox: Inbox,
  messenger: MessagesSquare,
  posts: Megaphone,
  clips: Clapperboard,
  stories: Sparkles,
  communities: Users,
  analytics: BarChart3,
  automations: Workflow,
  grabber: Workflow,
  autopub: Repeat,
  suggest: MessageSquarePlus,
  antispam: Ban,
  crosspost: GitBranch,
  ord: BadgeCheck,
  scripts: Terminal,
  contests: Trophy,
  bots: Bot,
  channels: Radio,
  media: FolderOpen,
  covers: ImageIcon,
  projects: FolderKanban,
  team: Users,
  settings: Settings,
  account: UserRound,
  billing: CreditCard,
  tools: Wrench,
};

type AppSidebarProps = {
  workspaceId: string;
  className?: string;
  mode?: 'sidebar' | 'drawer';
};

type OpenMenu = {
  id: string;
  anchor: HTMLElement;
};

export function AppSidebar({ workspaceId, className, mode = 'sidebar' }: AppSidebarProps) {
  const t = useTranslations('common');
  const pathname = usePathname() ?? '';
  const searchParams = useSearchParams();
  const search = searchParams?.toString() ?? '';
  const [hash, setHash] = useState('');
  const { data: me } = useMe();
  const access = useNavAccess(workspaceId);
  const items = useMemo(() => filterNav(buildNav(workspaceId), access), [access, workspaceId]);
  const accountItem = items.find((item) => item.id === 'account');
  const dashboardItem = items.find((item) => item.id === 'dashboard');
  const overviewQuery = useQuery({
    queryKey: ['account', 'overview', workspaceId],
    queryFn: () => getAccountOverview(workspaceId),
  });
  const subscriptionLabel =
    overviewQuery.data?.subscription?.label ??
    formatSubscriptionStatus({
      serviceAdmin: Boolean(me?.platformAdmin),
      billingStatus: me?.memberships?.find((entry) => entry.workspaceId === workspaceId)?.billingStatus,
    });
  const suggestVisible = items.some((item) => item.badge === 'suggest');
  const badges = useNavBadges(workspaceId, suggestVisible);
  const counts: Partial<Record<NavBadgeKey, number | undefined>> = { suggest: badges.suggest };
  const [openId, setOpenId] = useState<string | null>(null);
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  const [favorites, setFavorites] = useState<string[]>([]);
  const [collapsed, setCollapsed] = useState(false);
  const hoverCloseTimer = useRef<number | null>(null);
  const itemsRef = useRef(items);
  itemsRef.current = items;
  const iconOnly = mode === 'sidebar' && collapsed;
  const accordion = !iconOnly;
  const activeId = activeItemId(items, pathname);
  const sidebarWidth = useSidebarWidth(mode === 'sidebar' && !iconOnly);

  const clearHoverClose = () => {
    if (hoverCloseTimer.current != null) {
      window.clearTimeout(hoverCloseTimer.current);
      hoverCloseTimer.current = null;
    }
  };

  const closeMenu = () => {
    clearHoverClose();
    setOpenId(null);
    setAnchor(null);
  };

  const openFlyout = (id: string, nextAnchor: HTMLElement) => {
    clearHoverClose();
    setOpenId(id);
    setAnchor(nextAnchor);
  };

  const scheduleFlyoutClose = () => {
    clearHoverClose();
    hoverCloseTimer.current = window.setTimeout(() => {
      setOpenId(null);
      setAnchor(null);
      hoverCloseTimer.current = null;
    }, 160);
  };

  const toggleAccordion = (id: string) => {
    setAnchor(null);
    setOpenId((current) => toggleOpenId(current, id));
  };

  useEffect(() => {
    setFavorites(readFavorites());
    if (mode === 'sidebar') {
      setCollapsed(readSidebarCollapsed());
    }
  }, [mode]);

  useEffect(() => {
    return () => clearHoverClose();
  }, []);

  useEffect(() => {
    const update = () => setHash(window.location.hash);
    update();
    window.addEventListener('hashchange', update);
    return () => window.removeEventListener('hashchange', update);
  }, [pathname, search]);

  useEffect(() => {
    if (iconOnly) {
      setOpenId(null);
      setAnchor(null);
      return;
    }
    const section = itemsRef.current.find((item) => item.id === activeId && (item.children?.length ?? 0) > 0);
    setOpenId(section?.id ?? null);
    setAnchor(null);
  }, [activeId, iconOnly, pathname]);

  useEffect(() => {
    if (!openId) {
      return;
    }
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setOpenId(null);
        setAnchor(null);
      }
    };
    document.addEventListener('keydown', onKey);
    if (!iconOnly) {
      return () => {
        document.removeEventListener('keydown', onKey);
      };
    }
    const onPointer = (event: MouseEvent) => {
      const target = event.target as Element | null;
      if (target?.closest('[data-nav-menu], [data-nav-item]')) {
        return;
      }
      setOpenId(null);
      setAnchor(null);
    };
    document.addEventListener('mousedown', onPointer);
    return () => {
      document.removeEventListener('keydown', onKey);
      document.removeEventListener('mousedown', onPointer);
    };
  }, [iconOnly, openId]);
  const pinned = favorites
    .map((id) => items.find((item) => item.id === id))
    .filter((item): item is NavItem => item !== undefined && item.id !== 'dashboard');
  const mainItems = items.filter(
    (item) => item.placement !== 'bottom' && item.id !== 'account' && item.id !== 'dashboard',
  );
  const bottomItems = items.filter((item) => item.placement === 'bottom');
  const p0 = mainItems.filter((item) => item.priority === 'p0');
  const p1 = mainItems.filter((item) => item.priority === 'p1');
  const p2 = mainItems.filter((item) => item.priority === 'p2');
  const openItem = items.find((item) => item.id === openId);

  const renderItem = (item: NavItem) => {
    const Icon = ICONS[item.icon];
    const active = item.id === activeId;
    const open = openId === item.id;
    const menuId = `nav-menu-${item.id}`;
    const badge = item.badge ? formatBadge(counts[item.badge]) : null;
    const pinnedOn = favorites.includes(item.id);
    const hasChildren = (item.children?.length ?? 0) > 0;
    return (
      <div
        key={item.id}
        data-testid={item.testId}
        data-nav-item
        onMouseEnter={(event) => {
          if (!iconOnly || !hasChildren) {
            return;
          }
          openFlyout(item.id, event.currentTarget);
        }}
        onMouseLeave={() => {
          if (!iconOnly || !hasChildren) {
            return;
          }
          scheduleFlyoutClose();
        }}
      >
        <div
          className={cn(
            'flex gap-0.5 rounded-md text-sm',
            iconOnly ? 'h-8 items-center justify-center px-0' : 'min-h-8 items-start py-0.5 pr-1',
            active ? 'bg-primary/10 text-primary' : 'text-muted-foreground hover:bg-muted hover:text-foreground',
          )}
        >
          <Link
            href={item.href}
            data-testid={`nav-item-${item.id}`}
            aria-current={active ? 'page' : undefined}
            aria-expanded={hasChildren ? open : undefined}
            title={item.label}
            className={cn(
              'flex min-w-0 rounded-md font-medium focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
              iconOnly ? 'h-8 w-8 items-center justify-center px-0' : 'min-h-8 flex-1 items-start gap-2 px-2 py-1',
            )}
            onClick={(event) => {
              if (!hasChildren) {
                closeMenu();
                return;
              }
              if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey || event.button !== 0) {
                return;
              }
              event.preventDefault();
              if (iconOnly) {
                const row = event.currentTarget.closest('[data-nav-item]');
                if (row instanceof HTMLElement) {
                  openFlyout(item.id, row);
                }
                return;
              }
              toggleAccordion(item.id);
            }}
          >
            <Icon className={cn('h-4 w-4 shrink-0', !iconOnly && 'mt-0.5')} aria-hidden />
            {iconOnly ? (
              <span className="sr-only">{item.label}</span>
            ) : (
              <span className="min-w-0 whitespace-normal break-words leading-snug">{item.label}</span>
            )}
            {!iconOnly && badge ? (
              <span
                className="ml-auto inline-flex min-w-5 shrink-0 items-center justify-center rounded-full bg-primary px-1.5 text-[10px] font-semibold leading-4 text-primary-foreground"
                data-testid={`nav-badge-${item.id}`}
              >
                {badge}
              </span>
            ) : null}
          </Link>
          {iconOnly ? null : (
            <button
              type="button"
              className="mt-0.5 inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-md focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
              aria-pressed={pinnedOn}
              aria-label={pinnedOn ? `Открепить: ${item.label}` : `Закрепить: ${item.label}`}
              data-testid={`nav-pin-${item.id}`}
              onClick={() => setFavorites(toggleFavorite(item.id))}
            >
              <Star className={cn('h-3.5 w-3.5', pinnedOn && 'fill-current text-primary')} aria-hidden />
            </button>
          )}
          {iconOnly ? null : hasChildren ? (
            <button
              type="button"
              data-nav-chevron
              data-testid={`nav-chevron-${item.id}`}
              className="mt-0.5 inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-md focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
              aria-expanded={open}
              aria-controls={menuId}
              aria-label={`Подпункты: ${item.label}`}
              onClick={() => toggleAccordion(item.id)}
              onKeyDown={(event) => {
                if (event.key === 'ArrowDown' && !open) {
                  event.preventDefault();
                  setOpenId(item.id);
                  setAnchor(null);
                }
              }}
            >
              <ChevronRight className={cn('h-4 w-4 transition-transform', open && 'rotate-90')} aria-hidden />
            </button>
          ) : (
            <span className="mt-0.5 inline-flex h-7 w-7 shrink-0" aria-hidden />
          )}
        </div>
        {accordion && hasChildren && item.children ? (
          <div
            className={cn(
              'grid transition-[grid-template-rows] duration-200 ease-out',
              open ? 'grid-rows-[1fr]' : 'grid-rows-[0fr]',
            )}
          >
            <ul
              id={menuId}
              aria-label={item.label}
              aria-hidden={!open}
              inert={!open}
              data-nav-menu={open ? '' : undefined}
              data-testid={`nav-accordion-${item.id}`}
              className="ml-4 overflow-hidden border-l border-border pl-2"
              onKeyDown={(event) => {
                const links = event.currentTarget.querySelectorAll<HTMLElement>('a');
                const current = Array.from(links).indexOf(document.activeElement as HTMLElement);
                if (event.key === 'ArrowDown') {
                  event.preventDefault();
                  links[(current + 1) % links.length]?.focus();
                } else if (event.key === 'ArrowUp') {
                  event.preventDefault();
                  links[(current - 1 + links.length) % links.length]?.focus();
                } else if (event.key === 'Escape') {
                  event.preventDefault();
                  closeMenu();
                }
              }}
            >
              {item.children.map((child) => {
                const current = activeChildId(item.children, { pathname, search, hash }) === child.id;
                return (
                  <li key={child.id} className={open ? 'py-0.5' : undefined}>
                    <Link
                      href={child.href}
                      tabIndex={open ? 0 : -1}
                      aria-current={current ? 'page' : undefined}
                      data-testid={`nav-child-${child.id}`}
                      className={cn(
                        'block whitespace-normal break-words rounded-md px-2 py-1.5 text-sm leading-snug text-muted-foreground hover:bg-muted hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                        current && 'bg-primary/10 text-primary',
                      )}
                    >
                      {child.label}
                    </Link>
                  </li>
                );
              })}
            </ul>
          </div>
        ) : null}
      </div>
    );
  };

  const openMenu: OpenMenu | null =
    iconOnly && openItem && anchor && openItem.children && openItem.children.length > 0
      ? { id: openItem.id, anchor }
      : null;

  return (
    <aside
      className={cn(
        'relative flex h-full flex-col border-r border-border bg-card/80 backdrop-blur-sm',
        mode === 'drawer' ? 'w-full' : iconOnly ? 'w-16' : 'w-sidebar',
        mode === 'sidebar' && !iconOnly && !sidebarWidth.resizing && 'transition-[width] duration-150 ease-out',
        className,
      )}
      aria-label="Sidebar"
      data-testid="app-sidebar"
      data-collapsed={iconOnly ? 'true' : 'false'}
    >
      <div className={cn('shrink-0 space-y-3 border-b border-border p-3', mode === 'drawer' && 'pr-10', iconOnly && 'px-2')}>
        <div className={cn(iconOnly && 'flex justify-center')}>
          <UserAccountMenu workspaceId={workspaceId} subscriptionLabel={subscriptionLabel} compact={iconOnly} />
        </div>
        <div className="space-y-0.5">
          {accountItem ? (
            <Link
              href={accountItem.href}
              data-testid="nav-item-account"
              title="Личный кабинет"
              className={cn(
                'flex rounded-md text-sm font-medium text-foreground hover:bg-muted focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                iconOnly ? 'h-8 items-center justify-center px-0' : 'min-h-8 items-start gap-2 px-2 py-1 leading-snug',
              )}
            >
              <UserRound className={cn('h-4 w-4 shrink-0', !iconOnly && 'mt-0.5')} aria-hidden />
              {iconOnly ? <span className="sr-only">Личный кабинет</span> : <span className="min-w-0 whitespace-normal break-words">Личный кабинет</span>}
            </Link>
          ) : null}
          {dashboardItem ? (
            <Link
              href={dashboardItem.href}
              data-testid="nav-item-dashboard"
              title={dashboardItem.label}
              aria-current={activeId === 'dashboard' ? 'page' : undefined}
              className={cn(
                'flex rounded-md text-sm font-medium text-foreground hover:bg-muted focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                iconOnly ? 'h-8 items-center justify-center px-0' : 'min-h-8 items-start gap-2 px-2 py-1 leading-snug',
              )}
            >
              <LayoutDashboard className={cn('h-4 w-4 shrink-0', !iconOnly && 'mt-0.5')} aria-hidden />
              {iconOnly ? (
                <span className="sr-only">{dashboardItem.label}</span>
              ) : (
                <span className="min-w-0 whitespace-normal break-words">{dashboardItem.label}</span>
              )}
            </Link>
          ) : null}
        </div>
        {mode === 'sidebar' ? (
          <button
            type="button"
            className={cn(
              'flex h-8 items-center rounded-md text-sm text-muted-foreground hover:bg-muted hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
              iconOnly ? 'w-full justify-center' : 'w-full gap-2 px-2',
            )}
            aria-label={iconOnly ? t('expandSidebar') : t('collapseSidebar')}
            title={iconOnly ? t('expandSidebar') : t('collapseSidebar')}
            data-testid="sidebar-collapse-toggle"
            onClick={() => {
              setCollapsed((current) => {
                const next = !current;
                writeSidebarCollapsed(next);
                return next;
              });
              closeMenu();
            }}
          >
            {iconOnly ? <ChevronRight className="h-4 w-4" aria-hidden /> : <ChevronLeft className="h-4 w-4" aria-hidden />}
            {iconOnly ? null : <span>{t('collapseSidebar')}</span>}
          </button>
        ) : null}
      </div>
      <nav className={cn('flex-1 space-y-0.5 overflow-y-auto p-2', iconOnly && 'px-1')} aria-label="Main">
        {pinned.length > 0 ? (
          <div className="mb-2" data-testid="nav-pinned">
            {iconOnly ? null : (
              <p className="px-2 py-1 text-[11px] font-medium uppercase tracking-wide text-muted-foreground">
                Закреплено
              </p>
            )}
            {pinned.map((item) => {
              const Icon = ICONS[item.icon];
              return (
                <Link
                  key={`pin-${item.id}`}
                  href={item.href}
                  data-testid={`nav-pinned-${item.id}`}
                  title={item.label}
                  className={cn(
                    'flex rounded-md text-sm font-medium text-muted-foreground hover:bg-muted hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                    iconOnly ? 'h-8 items-center justify-center px-0' : 'min-h-8 items-start gap-2 px-2 py-1',
                  )}
                >
                  <Icon className={cn('h-4 w-4 shrink-0', !iconOnly && 'mt-0.5')} aria-hidden />
                  {iconOnly ? (
                    <span className="sr-only">{item.label}</span>
                  ) : (
                    <span className="min-w-0 whitespace-normal break-words leading-snug">{item.label}</span>
                  )}
                </Link>
              );
            })}
          </div>
        ) : null}
        <div data-testid="nav-p0">{p0.map(renderItem)}</div>
        <div data-testid="nav-p1">{p1.map(renderItem)}</div>
        {bottomItems.length > 0 ? (
          <div role="separator" className="my-2 border-t border-border" data-testid="nav-bottom-divider" />
        ) : null}
        <div data-testid="nav-bottom">{bottomItems.map(renderItem)}</div>
        {p2.length > 0 ? <div role="separator" className="my-2 border-t border-border" data-testid="nav-p2-divider" /> : null}
        <div data-testid="nav-p2">{p2.map(renderItem)}</div>
      </nav>
      <div
        className={cn('shrink-0 border-t border-border px-3 py-2', iconOnly && 'px-2')}
        data-testid="sidebar-workspace-footer"
      >
        <WorkspaceSwitcher currentWorkspaceId={workspaceId} compact={iconOnly} />
      </div>
      {openMenu && openItem?.children ? (
        <NavSubmenu
          items={openItem.children}
          label={openItem.label}
          menuId={`nav-menu-${openItem.id}`}
          anchor={openMenu.anchor}
          pathname={pathname}
          search={search}
          hash={hash}
          onClose={closeMenu}
          onMouseEnter={clearHoverClose}
          onMouseLeave={scheduleFlyoutClose}
        />
      ) : null}
      {mode === 'sidebar' && !iconOnly ? (
        <SidebarResizeHandle
          width={sidebarWidth.width}
          resizing={sidebarWidth.resizing}
          onResizeStart={() => sidebarWidth.setResizing(true)}
          onResize={sidebarWidth.setLiveWidth}
          onResizeEnd={(next) => {
            sidebarWidth.commitWidth(next);
            sidebarWidth.setResizing(false);
          }}
          onReset={() => {
            sidebarWidth.reset();
            sidebarWidth.setResizing(false);
          }}
        />
      ) : null}
    </aside>
  );
}
