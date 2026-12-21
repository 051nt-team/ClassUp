import type { Course } from './types';
import { isHexColor, normalizeHexColor } from './colors';
import { PERIODS } from './sample';
import { normalizeToMonday } from './semester';
import { MAX_WEEK } from './weeks';
import {
  MAX_SPLASH_IMAGE_LENGTH,
  isSplashStyle,
} from './splash';
import type { SplashStyle } from './splash';
import { isWorkshopTheme } from './workshop';
import type { WorkshopThemeId } from './workshop';
import { normalizeEffects } from './motion';
import type { EffectSettings } from './motion';

const STORAGE_KEY = 'classup.courses.v1';
const SETTINGS_KEY = 'classup.settings.v1';
const COURSE_TEXT_DEFAULT_OFF_MIGRATION_KEY = 'classup.settings.courseTextDefaultOff.v1';
const WALLPAPER_KEY = 'classup.wallpaper.v1';
const SPLASH_KEY = 'classup.splash.v1';
const MAX_WALLPAPER_LENGTH = 3_000_000;

export type WallpaperFit = 'cover' | 'contain';
export type WallpaperFocus = 'center' | 'top' | 'bottom';

export const DEFAULT_WALLPAPER_FIT: WallpaperFit = 'cover';
export const DEFAULT_WALLPAPER_FOCUS: WallpaperFocus = 'center';
export const DEFAULT_WALLPAPER_VEIL = 24;

export interface AppSettings {
  /** 当前查看的周次；不设置时为第 1 周 */
  viewWeek?: number;
  /** 主题色，格式 #rrggbb */
  accent?: string;
  /** 是否开启液态玻璃（磨砂玻璃）效果 */
  liquidGlass?: boolean;
  /** 开学第一周周一，格式 YYYY-MM-DD */
  semesterStart?: string;
  /** 壁纸显示方式：铺满屏幕 / 完整显示 */
  wallpaperFit?: WallpaperFit;
  /** 壁纸焦点位置 */
  wallpaperFocus?: WallpaperFocus;
  /** 壁纸淡化程度，0-60（百分比） */
  wallpaperVeil?: number;
  /** 是否在冷启动时显示开屏页 */
  splashEnabled?: boolean;
  /** 开屏页样式 */
  splashStyle?: SplashStyle;
  /** 创意工坊「整体风格」预设；不设置时为 classic */
  workshopTheme?: WorkshopThemeId;
  /** 是否开启新版本摘要通知（Android 后台检查 GitHub Release） */
  updateNotifyEnabled?: boolean;
  /** 新版本后台检查周期（小时）：6 / 12 / 24 */
  updateNotifyIntervalHours?: number;
  /** 「动效与手感」开关；缺省时由 DEFAULT_EFFECTS 补齐 */
  effects?: EffectSettings;
}

function isCourse(value: unknown): value is Course {
  if (typeof value !== 'object' || value === null) return false;
  const c = value as Record<string, unknown>;
  return (
    typeof c.id === 'string' &&
    c.id.length > 0 &&
    typeof c.name === 'string' &&
    typeof c.color === 'string' &&
    isHexColor(c.color) &&
    typeof c.day === 'number' &&
    Number.isInteger(c.day) &&
    c.day >= 1 &&
    c.day <= 7 &&
    typeof c.start === 'number' &&
    Number.isInteger(c.start) &&
    typeof c.end === 'number' &&
    Number.isInteger(c.end) &&
    c.start >= 1 &&
    c.end >= c.start &&
    c.end <= PERIODS.length &&
    (c.weeks === undefined ||
      (Array.isArray(c.weeks) &&
        c.weeks.every(
          (week) =>
            typeof week === 'number' &&
            Number.isInteger(week) &&
            week >= 1 &&
            week <= MAX_WEEK,
        ))) &&
    (c.teacher === undefined || typeof c.teacher === 'string') &&
    (c.room === undefined || typeof c.room === 'string')
  );
}

/** 读取本地保存的课程；没有保存过或数据损坏时退回示例数据 */
export function loadCourses(fallback: Course[]): Course[] {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (raw === null) return fallback.map((c) => ({ ...c }));
    const data: unknown = JSON.parse(raw);
    if (!Array.isArray(data)) return fallback.map((c) => ({ ...c }));
    return data.filter(isCourse);
  } catch {
    return fallback.map((c) => ({ ...c }));
  }
}

/** 保存课程到本地，返回是否成功（空间不足等失败时由调用方提醒用户） */
export function saveCourses(courses: Course[]): boolean {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(courses));
    return true;
  } catch {
    return false;
  }
}

export function loadSettings(): AppSettings {
  // 1.5.1 起「课表文字滚动」默认关闭：老版本可能已保存 true，首次升级时强制改回
  // false；之后用户仍可在设置里手动开启并正常持久化。
  let forceCourseTextOff = false;
  try {
    forceCourseTextOff = localStorage.getItem(COURSE_TEXT_DEFAULT_OFF_MIGRATION_KEY) !== '1';
    if (forceCourseTextOff) {
      localStorage.setItem(COURSE_TEXT_DEFAULT_OFF_MIGRATION_KEY, '1');
    }
  } catch {
    forceCourseTextOff = false;
  }
  try {
    const raw = localStorage.getItem(SETTINGS_KEY);
    if (raw === null) return {};
    const data: unknown = JSON.parse(raw);
    if (typeof data !== 'object' || data === null) return {};
    const source = data as Record<string, unknown>;
    const settings: AppSettings = {};
    if (
      typeof source.viewWeek === 'number' &&
      Number.isInteger(source.viewWeek) &&
      source.viewWeek >= 1 &&
      source.viewWeek <= MAX_WEEK
    ) {
      settings.viewWeek = source.viewWeek;
    }
    if (isHexColor(source.accent)) {
      settings.accent = normalizeHexColor(source.accent);
    }
    if (typeof source.liquidGlass === 'boolean') {
      settings.liquidGlass = source.liquidGlass;
    }
    if (typeof source.semesterStart === 'string') {
      const normalized = normalizeToMonday(source.semesterStart);
      if (normalized) settings.semesterStart = normalized;
    }
    if (source.wallpaperFit === 'cover' || source.wallpaperFit === 'contain') {
      settings.wallpaperFit = source.wallpaperFit;
    }
    if (
      source.wallpaperFocus === 'center' ||
      source.wallpaperFocus === 'top' ||
      source.wallpaperFocus === 'bottom'
    ) {
      settings.wallpaperFocus = source.wallpaperFocus;
    }
    if (
      typeof source.wallpaperVeil === 'number' &&
      Number.isFinite(source.wallpaperVeil)
    ) {
      settings.wallpaperVeil = Math.min(
        60,
        Math.max(0, Math.round(source.wallpaperVeil)),
      );
    }
    if (typeof source.splashEnabled === 'boolean') {
      settings.splashEnabled = source.splashEnabled;
    }
    if (typeof source.updateNotifyEnabled === 'boolean') {
      settings.updateNotifyEnabled = source.updateNotifyEnabled;
    }
    if (
      source.updateNotifyIntervalHours === 6 ||
      source.updateNotifyIntervalHours === 12 ||
      source.updateNotifyIntervalHours === 24
    ) {
      settings.updateNotifyIntervalHours = source.updateNotifyIntervalHours;
    }
    if (isSplashStyle(source.splashStyle)) {
      settings.splashStyle = source.splashStyle;
    }
    if (isWorkshopTheme(source.workshopTheme)) {
      settings.workshopTheme = source.workshopTheme;
    }
    if (typeof source.effects === 'object' && source.effects !== null) {
      settings.effects = normalizeEffects(source.effects);
      if (forceCourseTextOff) {
        settings.effects.courseText = false;
      }
    }
    return settings;
  } catch {
    return {};
  }
}

export function saveSettings(settings: AppSettings): boolean {
  try {
    localStorage.setItem(SETTINGS_KEY, JSON.stringify(settings));
    return true;
  } catch {
    return false;
  }
}

export function loadWallpaper(): string | undefined {
  try {
    const raw = localStorage.getItem(WALLPAPER_KEY);
    if (
      raw &&
      raw.startsWith('data:image/') &&
      raw.length <= MAX_WALLPAPER_LENGTH
    ) {
      return raw;
    }
    return undefined;
  } catch {
    return undefined;
  }
}

export function saveWallpaper(dataUrl: string | undefined): boolean {
  try {
    if (!dataUrl) {
      localStorage.removeItem(WALLPAPER_KEY);
      return true;
    }
    if (!dataUrl.startsWith('data:image/') || dataUrl.length > MAX_WALLPAPER_LENGTH) {
      return false;
    }
    localStorage.setItem(WALLPAPER_KEY, dataUrl);
    return true;
  } catch {
    return false;
  }
}

export function loadSplashImage(): string | undefined {
  try {
    const raw = localStorage.getItem(SPLASH_KEY);
    if (
      raw &&
      raw.startsWith('data:image/') &&
      raw.length <= MAX_SPLASH_IMAGE_LENGTH
    ) {
      return raw;
    }
    return undefined;
  } catch {
    return undefined;
  }
}

export function saveSplashImage(dataUrl: string | undefined): boolean {
  try {
    if (!dataUrl) {
      localStorage.removeItem(SPLASH_KEY);
      return true;
    }
    if (
      !dataUrl.startsWith('data:image/') ||
      dataUrl.length > MAX_SPLASH_IMAGE_LENGTH
    ) {
      return false;
    }
    localStorage.setItem(SPLASH_KEY, dataUrl);
    return true;
  } catch {
    return false;
  }
}
