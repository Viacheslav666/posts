import { describe, expect, it } from 'vitest';

import { clampLimitInput, parseLimit, VK_TOOL_LIMITS, vkLimitHint } from './vk-limits';

describe('VK tool limits', () => {
  it('keeps conservative per-run caps', () => {
    expect(VK_TOOL_LIMITS.wall).toBe(1000);
    expect(VK_TOOL_LIMITS.photos).toBe(1000);
    expect(VK_TOOL_LIMITS.videos).toBe(200);
    expect(VK_TOOL_LIMITS.members).toBe(500);
    expect(VK_TOOL_LIMITS.links).toBe(1000);
  });

  it('explains the captcha protection next to the field', () => {
    expect(vkLimitHint(1000)).toBe('Максимум 1000 за один запуск. Защита от капчи и лимитов VK.');
    expect(vkLimitHint(1000)).not.toContain('—');
  });

  it('clamps numeric input to the safe maximum', () => {
    expect(clampLimitInput('1500', 1000)).toBe('1000');
    expect(parseLimit('250', 200)).toBe(200);
    expect(parseLimit('', 1000)).toBeUndefined();
  });
});
