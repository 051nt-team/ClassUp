import { registerPlugin } from '@capacitor/core';
import { isAndroidPlatform } from './platform';
import iconDefault from './assets/workshop/icon-default.png';
import iconWorkshop from './assets/workshop/icon-workshop.png';

/**
 * 创意工坊：1.5.0 的整体样式入口。
 * - 整体配色（主题 CSS 变量 + 推荐主题色）
 * - 桌面图标（内置预置，不接受用户上传；原生 activity-alias 切换）
 * - 自定义悬浮胶囊样式（原生绘制）
 * - 液态玻璃 / 主题色 / 壁纸 / 开屏页入口
 */

export type WorkshopThemeId =
  | 'classic'
  | 'ocean'
  | 'sunset'
  | 'forest'
  | 'lavender'
  | 'mono';

export interface WorkshopTheme {
  id: WorkshopThemeId;
  label: string;
  hint: string;
  /** 选择整体风格时同步写入的主题色；之后仍可在「主题色」里单独微调。 */
  accent: string;
  /** 覆盖到 :root / .app 的 CSS 变量（仅中性色，品牌色由 accent 单独生成）。 */
  vars: Record<string, string>;
  /** 预览色块：背景 / 卡片 / 主题色 */
  swatches: string[];
}

export const WORKSHOP_THEMES: WorkshopTheme[] = [
  {
    id: 'classic',
    label: '原味',
    hint: '原版清爽白 + 默认蓝',
    accent: '#4F8CFF',
    vars: {
      '--bg': '#f5f6f8',
      '--surface': '#ffffff',
      '--text': '#1f2430',
      '--muted': '#8a90a0',
      '--line': '#e9ebf0',
    },
    swatches: ['#f5f6f8', '#ffffff', '#4F8CFF'],
  },
  {
    id: 'ocean',
    label: '海盐',
    hint: '冷静蓝调 + 深蓝强调',
    accent: '#1D6FD8',
    vars: {
      '--bg': '#eaf4ff',
      '--surface': '#f8fcff',
      '--text': '#12263a',
      '--muted': '#4f6b84',
      '--line': '#cfe2f5',
    },
    swatches: ['#eaf4ff', '#f8fcff', '#1D6FD8'],
  },
  {
    id: 'sunset',
    label: '暖阳',
    hint: '奶橘背景 + 焦糖强调',
    accent: '#C2410C',
    vars: {
      '--bg': '#fff1e8',
      '--surface': '#fffaf6',
      '--text': '#35211b',
      '--muted': '#855748',
      '--line': '#f3d6c8',
    },
    swatches: ['#fff1e8', '#fffaf6', '#C2410C'],
  },
  {
    id: 'forest',
    label: '森野',
    hint: '浅绿纸感 + 森林绿',
    accent: '#15803D',
    vars: {
      '--bg': '#ebf6ee',
      '--surface': '#f8fdf9',
      '--text': '#163023',
      '--muted': '#54705d',
      '--line': '#cfe6d6',
    },
    swatches: ['#ebf6ee', '#f8fdf9', '#15803D'],
  },
  {
    id: 'lavender',
    label: '香芋',
    hint: '柔和紫雾 + 葡萄紫',
    accent: '#7C3AED',
    vars: {
      '--bg': '#f3efff',
      '--surface': '#fbf9ff',
      '--text': '#281e40',
      '--muted': '#665784',
      '--line': '#e2d8f7',
    },
    swatches: ['#f3efff', '#fbf9ff', '#7C3AED'],
  },
  {
    id: 'mono',
    label: '极简',
    hint: '灰白纸面 + 石墨强调',
    accent: '#4B5563',
    vars: {
      '--bg': '#f1f1f1',
      '--surface': '#fcfcfc',
      '--text': '#1c1c1c',
      '--muted': '#6b6b6b',
      '--line': '#dfdfdf',
    },
    swatches: ['#f1f1f1', '#fcfcfc', '#4B5563'],
  },
];

export const DEFAULT_WORKSHOP_THEME: WorkshopThemeId = 'classic';

export function isWorkshopTheme(value: unknown): value is WorkshopThemeId {
  return typeof value === 'string' && WORKSHOP_THEMES.some((theme) => theme.id === value);
}

export function getWorkshopTheme(id: unknown): WorkshopTheme {
  return (
    WORKSHOP_THEMES.find((theme) => theme.id === id) ??
    WORKSHOP_THEMES[0]
  );
}

export type WorkshopIconId = 'default' | 'workshop';

export interface WorkshopIconOption {
  id: WorkshopIconId;
  label: string;
  hint: string;
  preview: string;
}

/**
 * 桌面图标只有内置预置（用户不能自己上传）；默认图标来自 assets/icon-primary.png，
 * 工坊备用图标来自 assets/icon-workshop.png。
 */
export const WORKSHOP_ICONS: WorkshopIconOption[] = [
  {
    id: 'default',
    label: 'ClassUp 蓝',
    hint: '默认图标',
    preview: iconDefault,
  },
  {
    id: 'workshop',
    label: 'ClassUp 紫',
    hint: '创意工坊图标',
    preview: iconWorkshop,
  },
];

export type IslandStyleId = 'classic' | 'light' | 'accent';

export interface IslandStyleOption {
  id: IslandStyleId;
  label: string;
  hint: string;
  colors: string[];
}

/**
 * 自定义悬浮胶囊样式：ClassUp 顶部圆角长条。
 * 系统胶囊由系统渲染，不受此设置影响；浅色/主题色版本用于配合整体风格。
 */
export const ISLAND_STYLES: IslandStyleOption[] = [
  {
    id: 'classic',
    label: '黑色胶囊',
    hint: '墨色顶部胶囊 · 白字',
    colors: ['#000000', '#FFFFFF', '#0A84FF'],
  },
  {
    id: 'light',
    label: '浅色胶囊',
    hint: '浅色顶部胶囊 · 深色字',
    colors: ['#F5F5F7', '#1C1C1E', '#4F8CFF'],
  },
  {
    id: 'accent',
    label: '主题色胶囊',
    hint: '主题色顶部胶囊 · 跟随主题色',
    colors: ['#4F8CFF', '#FFFFFF', '#1C1C1E'],
  },
];

export function isIslandStyle(value: unknown): value is IslandStyleId {
  return typeof value === 'string' && ISLAND_STYLES.some((style) => style.id === value);
}

interface WorkshopPlugin {
  getStatus(): Promise<{ icon?: string }>;
  setLauncherIcon(options: { icon: WorkshopIconId }): Promise<{
    icon?: string;
    changed?: boolean;
  }>;
}

const Workshop = registerPlugin<WorkshopPlugin>('Workshop');

export async function getWorkshopIcon(): Promise<WorkshopIconId> {
  if (!isAndroidPlatform()) return 'default';
  try {
    const raw = await Workshop.getStatus();
    return raw?.icon === 'workshop' ? 'workshop' : 'default';
  } catch {
    return 'default';
  }
}

/** 原生切换桌面图标；浏览器/非原生环境返回未改动。 */
export async function setWorkshopIcon(icon: WorkshopIconId): Promise<{
  icon: WorkshopIconId;
  changed: boolean;
  native: boolean;
}> {
  if (!isAndroidPlatform()) {
    return { icon, changed: false, native: false };
  }
  const raw = await Workshop.setLauncherIcon({ icon });
  return {
    icon: raw?.icon === 'workshop' ? 'workshop' : 'default',
    changed: raw?.changed === true,
    native: true,
  };
}
