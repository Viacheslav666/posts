import { describe, expect, it } from 'vitest';

import { COVER_HEIGHT, COVER_SAFE_INSET_X, COVER_WIDTH, newWidget } from './types';
import { clampWidget, scaleToCanvas } from './canvas';

describe('cover canvas helpers', () => {
  it('scales pointer coordinates into 1920x768 space', () => {
    const point = scaleToCanvas(480, 192, { width: 960, height: 384 });
    expect(point.x).toBe(960);
    expect(point.y).toBe(384);
  });

  it('keeps widgets inside the cover', () => {
    const widget = clampWidget({ ...newWidget('text', 0), x: 1900, y: 760, width: 200, height: 80 });
    expect(widget.x + widget.width).toBeLessThanOrEqual(COVER_WIDTH);
    expect(widget.y + widget.height).toBeLessThanOrEqual(COVER_HEIGHT);
  });

  it('exposes the VK safe center zone', () => {
    expect(COVER_SAFE_INSET_X).toBeGreaterThan(0);
    expect(COVER_WIDTH - COVER_SAFE_INSET_X * 2).toBe(1200);
  });
});
