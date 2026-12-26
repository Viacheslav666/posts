'use client';

import { cn } from '@posts/ui';
import { useEffect, useRef } from 'react';

import { SIDEBAR_WIDTH_MAX, SIDEBAR_WIDTH_MIN } from './sidebar-width';

type SidebarResizeHandleProps = {
  width: number;
  resizing: boolean;
  onResizeStart: () => void;
  onResize: (width: number) => void;
  onResizeEnd: (width: number) => void;
  onReset: () => void;
};

export function SidebarResizeHandle({
  width,
  resizing,
  onResizeStart,
  onResize,
  onResizeEnd,
  onReset,
}: SidebarResizeHandleProps) {
  const dragging = useRef(false);
  const startX = useRef(0);
  const startWidth = useRef(width);
  const latestWidth = useRef(width);
  const onResizeRef = useRef(onResize);
  const onResizeEndRef = useRef(onResizeEnd);

  useEffect(() => {
    latestWidth.current = width;
  }, [width]);

  useEffect(() => {
    onResizeRef.current = onResize;
    onResizeEndRef.current = onResizeEnd;
  }, [onResize, onResizeEnd]);

  useEffect(() => {
    if (!resizing) {
      return;
    }
    const previousCursor = document.body.style.cursor;
    const previousSelect = document.body.style.userSelect;
    document.body.style.cursor = 'col-resize';
    document.body.style.userSelect = 'none';

    const widthFromEvent = (event: PointerEvent) => startWidth.current + (event.clientX - startX.current);

    const onPointerMove = (event: PointerEvent) => {
      if (!dragging.current) {
        return;
      }
      const next = widthFromEvent(event);
      latestWidth.current = next;
      onResizeRef.current(next);
    };

    const stopDrag = (nextWidth: number) => {
      if (!dragging.current) {
        return;
      }
      dragging.current = false;
      onResizeEndRef.current(nextWidth);
    };

    const onPointerUp = (event: PointerEvent) => {
      stopDrag(widthFromEvent(event));
    };

    const onPointerCancel = () => {
      stopDrag(latestWidth.current);
    };

    window.addEventListener('pointermove', onPointerMove);
    window.addEventListener('pointerup', onPointerUp);
    window.addEventListener('pointercancel', onPointerCancel);
    return () => {
      document.body.style.cursor = previousCursor;
      document.body.style.userSelect = previousSelect;
      window.removeEventListener('pointermove', onPointerMove);
      window.removeEventListener('pointerup', onPointerUp);
      window.removeEventListener('pointercancel', onPointerCancel);
    };
  }, [resizing]);

  return (
    <div
      role="separator"
      aria-orientation="vertical"
      aria-label="Изменить ширину меню"
      aria-valuemin={SIDEBAR_WIDTH_MIN}
      aria-valuemax={SIDEBAR_WIDTH_MAX}
      aria-valuenow={width}
      aria-valuetext={`${width} пикселей`}
      tabIndex={0}
      data-testid="sidebar-resize-handle"
      title="Потяните, чтобы изменить ширину. Двойной клик возвращает ширину по умолчанию."
      className={cn(
        'absolute inset-y-0 right-0 z-20 w-2 cursor-col-resize touch-none',
        'after:absolute after:inset-y-0 after:right-0 after:w-px after:bg-transparent after:transition-colors',
        'hover:after:bg-primary/50 focus-visible:outline-none focus-visible:after:bg-primary',
        resizing && 'after:bg-primary',
      )}
      onPointerDown={(event) => {
        if (event.button !== 0) {
          return;
        }
        event.preventDefault();
        dragging.current = true;
        startX.current = event.clientX;
        startWidth.current = latestWidth.current;
        event.currentTarget.setPointerCapture(event.pointerId);
        onResizeStart();
      }}
      onDoubleClick={(event) => {
        event.preventDefault();
        onReset();
      }}
      onKeyDown={(event) => {
        if (event.key === 'ArrowLeft') {
          event.preventDefault();
          onResizeEnd(width - 8);
        } else if (event.key === 'ArrowRight') {
          event.preventDefault();
          onResizeEnd(width + 8);
        } else if (event.key === 'Home') {
          event.preventDefault();
          onResizeEnd(SIDEBAR_WIDTH_MIN);
        } else if (event.key === 'End') {
          event.preventDefault();
          onResizeEnd(SIDEBAR_WIDTH_MAX);
        } else if (event.key === 'Enter' || event.key === ' ') {
          event.preventDefault();
          onReset();
        }
      }}
    />
  );
}
