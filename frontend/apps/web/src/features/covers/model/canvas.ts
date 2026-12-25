import { COVER_HEIGHT, COVER_WIDTH, type CoverWidget } from './types';

export function scaleToCanvas(
  clientX: number,
  clientY: number,
  size: { width: number; height: number },
): { x: number; y: number } {
  const width = Math.max(1, size.width);
  const height = Math.max(1, size.height);
  return {
    x: Math.round((clientX / width) * COVER_WIDTH),
    y: Math.round((clientY / height) * COVER_HEIGHT),
  };
}

export function clampWidget(widget: CoverWidget): CoverWidget {
  const width = Math.max(24, Math.min(widget.width, COVER_WIDTH));
  const height = Math.max(24, Math.min(widget.height, COVER_HEIGHT));
  const x = Math.max(0, Math.min(widget.x, COVER_WIDTH - width));
  const y = Math.max(0, Math.min(widget.y, COVER_HEIGHT - height));
  return { ...widget, x, y, width, height };
}
