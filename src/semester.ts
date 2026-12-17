import { MAX_WEEK } from './weeks';

const ISO_DATE_RE = /^(\d{4})-(\d{2})-(\d{2})$/;

/** 解析本地日期 YYYY-MM-DD（当天 00:00）；非法日期返回 null */
export function parseISODate(value: string): Date | null {
  const match = ISO_DATE_RE.exec(value.trim());
  if (!match) return null;
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const date = new Date(year, month - 1, day);
  if (
    date.getFullYear() !== year ||
    date.getMonth() !== month - 1 ||
    date.getDate() !== day
  ) {
    return null;
  }
  date.setHours(0, 0, 0, 0);
  return date;
}

export function formatISODate(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}

export function addDays(date: Date, days: number): Date {
  const next = new Date(date);
  next.setDate(date.getDate() + days);
  next.setHours(0, 0, 0, 0);
  return next;
}

/** 将任意日期归一到所在周的周一；非法日期返回 undefined */
export function normalizeToMonday(value: string): string | undefined {
  const date = parseISODate(value);
  if (!date) return undefined;
  const weekday = date.getDay();
  const offset = weekday === 0 ? -6 : 1 - weekday;
  return formatISODate(addDays(date, offset));
}

/** 某周某天（1=周一…7=周日）的日期；参数非法时返回 null */
export function dateForWeekDay(
  semesterStart: string,
  week: number,
  day: number,
): Date | null {
  if (week < 1 || week > MAX_WEEK || day < 1 || day > 7) return null;
  const start = parseISODate(semesterStart);
  if (!start) return null;
  return addDays(start, (week - 1) * 7 + (day - 1));
}

export function formatMonthDay(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${pad(date.getMonth() + 1)}/${pad(date.getDate())}`;
}

/** 某一周的日期范围，例如 09/07–09/13 */
export function formatWeekRange(semesterStart: string, week: number): string {
  const start = dateForWeekDay(semesterStart, week, 1);
  if (!start) return '';
  return `${formatMonthDay(start)}–${formatMonthDay(addDays(start, 6))}`;
}

export interface SemesterWeekInfo {
  state: 'before' | 'active' | 'after';
  /** 仅在 state 为 active 时存在 */
  week: number | null;
  /** 距离开学还有多少天（仅 before 状态有值） */
  daysUntilStart: number;
}

function dayNumber(date: Date): number {
  return Date.UTC(date.getFullYear(), date.getMonth(), date.getDate()) / 86_400_000;
}

/** 根据开学第一周周一计算当前周状态 */
export function getSemesterWeekInfo(
  semesterStart: string,
  today = new Date(),
): SemesterWeekInfo | null {
  const start = parseISODate(semesterStart);
  if (!start) return null;
  const diff = Math.round(dayNumber(today) - dayNumber(start));
  if (diff < 0) return { state: 'before', week: null, daysUntilStart: -diff };
  const week = Math.floor(diff / 7) + 1;
  if (week > MAX_WEEK) return { state: 'after', week: null, daysUntilStart: 0 };
  return { state: 'active', week, daysUntilStart: 0 };
}
