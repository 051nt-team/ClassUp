import type { Course } from './types';
import { isHexColor, normalizeHexColor } from './colors';
import { normalizeToMonday } from './semester';
import { MAX_WEEK } from './weeks';

const STORAGE_KEY = 'classup.courses.v1';
const SETTINGS_KEY = 'classup.settings.v1';
const WALLPAPER_KEY = 'classup.wallpaper.v1';
const MAX_WALLPAPER_LENGTH = 3_000_000;

export interface AppSettings {
  /** 当前查看的周次；不设置时为第 1 周 */
  viewWeek?: number;
  /** 主题色，格式 #rrggbb */
  accent?: string;
  /** 是否开启液态玻璃（磨砂玻璃）效果 */
  liquidGlass?: boolean;
  /** 开学第一周周一，格式 YYYY-MM-DD */
  semesterStart?: string;
}

function isCourse(value: unknown): value is Course {
  if (typeof value !== 'object' || value === null) return false;
  const c = value as Record<string, unknown>;
  return (
    typeof c.id === 'string' &&
    typeof c.name === 'string' &&
    typeof c.color === 'string' &&
    typeof c.day === 'number' &&
    typeof c.start === 'number' &&
    typeof c.end === 'number' &&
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

/** 保存课程到本地（失败时静默处理，不影响本次使用） */
export function saveCourses(courses: Course[]): void {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(courses));
  } catch {
    // 存储不可用（如无痕模式、空间不足）时忽略
  }
}

export function loadSettings(): AppSettings {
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
