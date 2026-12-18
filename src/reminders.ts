import type { Reminder } from './types';

export const REMINDERS_KEY = 'classup.reminders.v1';

export function isReminder(value: unknown): value is Reminder {
  if (typeof value !== 'object' || value === null) return false;
  const r = value as Record<string, unknown>;
  return (
    typeof r.id === 'string' &&
    typeof r.title === 'string' &&
    typeof r.datetime === 'string' &&
    (r.repeat === 'none' || r.repeat === 'daily' || r.repeat === 'weekly') &&
    typeof r.notificationId === 'number' &&
    Number.isInteger(r.notificationId)
  );
}

export function loadReminders(): Reminder[] {
  try {
    const raw = localStorage.getItem(REMINDERS_KEY);
    if (raw === null) return [];
    const data: unknown = JSON.parse(raw);
    if (!Array.isArray(data)) return [];
    return data.filter(isReminder);
  } catch {
    return [];
  }
}

export function saveReminders(reminders: Reminder[]): boolean {
  try {
    localStorage.setItem(REMINDERS_KEY, JSON.stringify(reminders));
    return true;
  } catch {
    return false;
  }
}

const LOCAL_DATETIME =
  /^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2}))?$/;

/**
 * 解析 datetime-local 的本地时间文本。
 * 显式按年月日时分构造 Date，避免部分 WebView 把不带时区的时间当成 UTC。
 */
export function parseReminderDate(datetime: string): Date | null {
  const match = LOCAL_DATETIME.exec(datetime.trim());
  if (!match) return null;
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const hour = Number(match[4]);
  const minute = Number(match[5]);
  const second = Number(match[6] ?? 0);
  const date = new Date(year, month - 1, day, hour, minute, second, 0);
  if (
    date.getFullYear() !== year ||
    date.getMonth() !== month - 1 ||
    date.getDate() !== day ||
    date.getHours() !== hour ||
    date.getMinutes() !== minute ||
    date.getSeconds() !== second
  ) {
    return null;
  }
  return date;
}

/**
 * 计算下一次实际触发时间（O(1) 计算，避免旧日期循环卡死；重复规则与原生 on 调度完全对齐）。
 */
export function nextTriggerDate(reminder: Reminder, now = new Date()): Date {
  const at = parseReminderDate(reminder.datetime) ?? now;
  if (reminder.repeat === 'none') return at;

  const candidate = new Date(
    now.getFullYear(),
    now.getMonth(),
    now.getDate(),
    at.getHours(),
    at.getMinutes(),
    0,
    0,
  );
  if (reminder.repeat === 'daily') {
    if (candidate.getTime() <= now.getTime()) {
      candidate.setDate(candidate.getDate() + 1);
    }
    return candidate;
  }
  const dayDelta = (at.getDay() - now.getDay() + 7) % 7;
  candidate.setDate(candidate.getDate() + dayDelta);
  if (candidate.getTime() <= now.getTime()) {
    candidate.setDate(candidate.getDate() + 7);
  }
  return candidate;
}

/** 把 Date 格式化为 datetime-local 需要的 YYYY-MM-DDTHH:mm */
export function toLocalDateTimeInput(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}
