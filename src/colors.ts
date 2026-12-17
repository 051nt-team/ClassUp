export const DEFAULT_ACCENT = '#4f8cff';

export const THEME_COLORS = [
  '#4f8cff',
  '#2fb6c9',
  '#43b581',
  '#b07cff',
  '#ff8a5b',
  '#ff6b81',
  '#8e7cf3',
  '#f59f00',
];

export const COURSE_COLORS = [
  '#4f8cff',
  '#ff8a5b',
  '#43b581',
  '#b07cff',
  '#ff6b81',
  '#2fb6c9',
  '#f59f00',
  '#20a4f3',
  '#7a5cfa',
  '#e8590c',
  '#0ca678',
  '#d6336c',
];

export function normalizeHexColor(value: unknown): string | undefined {
  if (typeof value !== 'string') return undefined;
  let hex = value.trim();
  if (/^#[0-9a-fA-F]{3}$/.test(hex)) {
    hex = `#${[...hex.slice(1)].map((char) => char + char).join('')}`;
  }
  if (!/^#[0-9a-fA-F]{6}$/.test(hex)) return undefined;
  return hex.toLowerCase();
}

export function isHexColor(value: unknown): value is string {
  return normalizeHexColor(value) !== undefined;
}

export function hexToRgba(hex: string, alpha: number): string {
  const normalized = normalizeHexColor(hex) ?? DEFAULT_ACCENT;
  const r = Number.parseInt(normalized.slice(1, 3), 16);
  const g = Number.parseInt(normalized.slice(3, 5), 16);
  const b = Number.parseInt(normalized.slice(5, 7), 16);
  const a = Math.min(1, Math.max(0, alpha));
  return `rgba(${r}, ${g}, ${b}, ${a})`;
}

export function colorForName(name: string): string {
  let hash = 0;
  for (let i = 0; i < name.length; i += 1) {
    hash = (hash * 31 + name.charCodeAt(i)) % COURSE_COLORS.length;
  }
  return COURSE_COLORS[hash];
}
