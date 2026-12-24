import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

import { describe, expect, it } from 'vitest';

const STATUSES = [
  'draft',
  'scheduled',
  'publishing',
  'published',
  'failed',
  'paused',
  'review',
] as const;

const tokensCss = readFileSync(
  join(dirname(fileURLToPath(import.meta.url)), 'styles/tokens.css'),
  'utf8',
);

function parseBlock(css: string, selector: ':root' | '.dark'): Record<string, string> {
  const start = css.indexOf(`${selector} {`);
  if (start < 0) {
    throw new Error(`Missing ${selector} block`);
  }
  const end = css.indexOf('\n}', start);
  const block = css.slice(start, end);
  const vars: Record<string, string> = {};
  for (const match of block.matchAll(/--([a-z0-9-]+):\s*([^;]+);/g)) {
    vars[match[1]] = match[2].trim();
  }
  return vars;
}

function parseHsl(value: string): [number, number, number] {
  const parts = value.split(/\s+/).map((part) => Number.parseFloat(part));
  if (parts.length !== 3 || parts.some((part) => Number.isNaN(part))) {
    throw new Error(`Invalid HSL token: ${value}`);
  }
  return [parts[0], parts[1], parts[2]];
}

function hslToRgb(h: number, s: number, l: number): [number, number, number] {
  const sat = s / 100;
  const light = l / 100;
  const chroma = (1 - Math.abs(2 * light - 1)) * sat;
  const x = chroma * (1 - Math.abs(((h / 60) % 2) - 1));
  const m = light - chroma / 2;
  let r = 0;
  let g = 0;
  let b = 0;
  if (h < 60) [r, g, b] = [chroma, x, 0];
  else if (h < 120) [r, g, b] = [x, chroma, 0];
  else if (h < 180) [r, g, b] = [0, chroma, x];
  else if (h < 240) [r, g, b] = [0, x, chroma];
  else if (h < 300) [r, g, b] = [x, 0, chroma];
  else [r, g, b] = [chroma, 0, x];
  return [Math.round((r + m) * 255), Math.round((g + m) * 255), Math.round((b + m) * 255)];
}

function relativeLuminance([r, g, b]: [number, number, number]): number {
  const channel = (value: number) => {
    const c = value / 255;
    return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  };
  return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b);
}

function contrastRatio(a: [number, number, number], b: [number, number, number]): number {
  const l1 = relativeLuminance(a);
  const l2 = relativeLuminance(b);
  const lighter = Math.max(l1, l2);
  const darker = Math.min(l1, l2);
  return (lighter + 0.05) / (darker + 0.05);
}

function mix(
  fg: [number, number, number],
  bg: [number, number, number],
  alpha: number,
): [number, number, number] {
  return [
    Math.round(alpha * fg[0] + (1 - alpha) * bg[0]),
    Math.round(alpha * fg[1] + (1 - alpha) * bg[1]),
    Math.round(alpha * fg[2] + (1 - alpha) * bg[2]),
  ];
}

describe('status badge contrast', () => {
  it.each([':root', '.dark'] as const)(
    'keeps %s badge labels at 4.5:1 or higher on the tinted card background',
    (selector) => {
      const vars = parseBlock(tokensCss, selector);
      const card = hslToRgb(...parseHsl(vars.card));

      for (const status of STATUSES) {
        const tint = hslToRgb(...parseHsl(vars[`status-${status}`]));
        const label = hslToRgb(...parseHsl(vars[`status-${status}-fg`]));
        const background = mix(tint, card, 0.15);
        expect(
          contrastRatio(label, background),
          `${selector} ${status} badge contrast`,
        ).toBeGreaterThanOrEqual(4.5);
      }
    },
  );
});
