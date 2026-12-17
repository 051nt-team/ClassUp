import { DAYS, PERIODS, PERIOD_ENDS } from './sample';
import type { Course } from './types';
import { isActiveInWeek } from './weeks';
import { formatMonthDay } from './semester';
import { extractRoomNumber } from './room';

export interface PeriodSlot {
  period: number;
  start: string;
  end: string;
  startMinutes: number;
  endMinutes: number;
}

export type ScheduleGroupKey = 'morning' | 'afternoon' | 'evening';

export interface PeriodGroup {
  key: ScheduleGroupKey;
  /** 完整分组标题，例如“上午课程” */
  label: string;
  /** 小组件里的短标签，例如“上午” */
  shortLabel: string;
  slots: PeriodSlot[];
}

const GROUP_META: Record<ScheduleGroupKey, { label: string; shortLabel: string }> = {
  morning: { label: '上午课程', shortLabel: '上午' },
  afternoon: { label: '下午课程', shortLabel: '下午' },
  evening: { label: '晚间课程', shortLabel: '晚间' },
};

export function toMinutes(hhmm: string): number {
  const [hours, minutes] = hhmm.split(':').map(Number);
  return (Number.isFinite(hours) ? hours : 0) * 60 + (Number.isFinite(minutes) ? minutes : 0);
}

export function minutesFromDate(date: Date): number {
  return date.getHours() * 60 + date.getMinutes() + date.getSeconds() / 60;
}

export function formatClock(minutes: number): string {
  const normalized = ((Math.floor(minutes) % 1440) + 1440) % 1440;
  const hours = Math.floor(normalized / 60);
  const mins = normalized % 60;
  return `${String(hours).padStart(2, '0')}:${String(mins).padStart(2, '0')}`;
}

export const PERIOD_SLOTS: PeriodSlot[] = PERIODS.map((start, index) => {
  const end = PERIOD_ENDS[index] ?? start;
  return {
    period: index + 1,
    start,
    end,
    startMinutes: toMinutes(start),
    endMinutes: toMinutes(end),
  };
});

function groupForSlot(slot: PeriodSlot): ScheduleGroupKey {
  // 上午：12:00 前结束；下午：12:00 之后开始；晚间（18:00 后开始）单独成组。
  if (slot.startMinutes >= 18 * 60) return 'evening';
  if (slot.endMinutes <= 12 * 60) return 'morning';
  return 'afternoon';
}

function buildPeriodGroups(): PeriodGroup[] {
  const groups: PeriodGroup[] = [];
  for (const key of ['morning', 'afternoon', 'evening'] as const) {
    const slots = PERIOD_SLOTS.filter((slot) => groupForSlot(slot) === key);
    if (slots.length) {
      groups.push({ key, ...GROUP_META[key], slots });
    }
  }
  return groups;
}

export const PERIOD_GROUPS: PeriodGroup[] = buildPeriodGroups();

export function getPeriodSlot(period: number): PeriodSlot | undefined {
  return PERIOD_SLOTS.find((slot) => slot.period === period);
}

export function groupForPeriod(period: number): ScheduleGroupKey {
  const slot = getPeriodSlot(period);
  return slot ? groupForSlot(slot) : 'afternoon';
}

export function groupShortLabel(period: number): string {
  return GROUP_META[groupForPeriod(period)].shortLabel;
}

export function courseStartMinutes(course: Course): number {
  return getPeriodSlot(course.start)?.startMinutes ?? 0;
}

export function courseEndMinutes(course: Course): number {
  return getPeriodSlot(course.end)?.endMinutes ?? courseStartMinutes(course);
}

export function courseTimeRange(course: Course): string {
  const start = getPeriodSlot(course.start);
  const end = getPeriodSlot(course.end);
  if (!start || !end) return '';
  return `${start.start}–${end.end}`;
}

export interface DayCourseProgress {
  /** 已上的课程时长占今日课程总时长的百分比（0–100，四舍五入） */
  percent: number;
  /** 已上的课程分钟数（进行中的课程只计入已经过去的分钟） */
  elapsedMinutes: number;
  /** 今日课程总分钟数 */
  totalMinutes: number;
}

/**
 * 按“今日课程总时长”计算进度，而不是按一天中的时间流逝。
 * - 只有今天的课程计入；
 * - 已结束的课程计满时长，未开始的课程计 0；
 * - 进行中的课程只计入已经过去的分钟；
 * - 课间和没有课的时间不计入进度；
 * - 今天没有课时返回 0%。
 */
export function getDayCourseProgress(
  todayCourses: Course[],
  now: Date,
): DayCourseProgress {
  const nowMinutes = minutesFromDate(now);
  let totalMinutes = 0;
  let elapsedMinutes = 0;

  for (const course of todayCourses) {
    const start = courseStartMinutes(course);
    const end = courseEndMinutes(course);
    const duration = Math.max(0, end - start);
    if (duration <= 0) continue;
    totalMinutes += duration;
    elapsedMinutes += Math.min(duration, Math.max(0, nowMinutes - start));
  }

  if (totalMinutes <= 0) {
    return { percent: 0, elapsedMinutes: 0, totalMinutes: 0 };
  }

  const roundedElapsed = Math.round(elapsedMinutes);
  const percent = Math.max(
    0,
    Math.min(100, Math.round((elapsedMinutes / totalMinutes) * 100)),
  );
  return {
    percent,
    elapsedMinutes: Math.min(totalMinutes, roundedElapsed),
    totalMinutes,
  };
}

export type CourseStatus = 'ended' | 'ongoing' | 'upcoming' | 'inactive';

/**
 * 计算单门课程相对“今天/现在”的状态。
 * 是否在本周由调用方判断；这里只比较星期与节次时间。
 */
export function getCourseStatus(
  course: Course,
  todayWeekday: number,
  now: Date,
): CourseStatus {
  if (course.day < todayWeekday) return 'ended';
  if (course.day > todayWeekday) return 'upcoming';
  const nowMinutes = minutesFromDate(now);
  if (nowMinutes >= courseEndMinutes(course)) return 'ended';
  if (nowMinutes >= courseStartMinutes(course)) return 'ongoing';
  return 'upcoming';
}

function startOfLocalDay(date: Date): number {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate()).getTime();
}

/**
 * 根据某门课程的实际日期判断状态：
 * - 日期早于今天：已结束（用于“今天之前上过的课全部置灰”，包括更早的周）；
 * - 日期晚于今天：未开始；
 * - 日期是今天：再按节次起止时间判断进行中/已结束/未开始。
 */
export function getCourseStatusForDate(
  course: Course,
  occurrenceDate: Date,
  now: Date,
): CourseStatus {
  const occurrenceDay = startOfLocalDay(occurrenceDate);
  const today = startOfLocalDay(now);
  if (occurrenceDay < today) return 'ended';
  if (occurrenceDay > today) return 'upcoming';

  const nowMinutes = minutesFromDate(now);
  if (nowMinutes >= courseEndMinutes(course)) return 'ended';
  if (nowMinutes >= courseStartMinutes(course)) return 'ongoing';
  return 'upcoming';
}

export function remainingMinutes(course: Course, now: Date): number {
  return Math.max(0, Math.ceil(courseEndMinutes(course) - minutesFromDate(now)));
}

export interface WidgetCourse {
  name: string;
  room: string;
  time: string;
  /** 上午 / 下午 / 晚间 */
  group: string;
  status: 'ongoing' | 'upcoming';
}

export interface WidgetPayload {
  weekday: string;
  date: string;
  weekLabel: string;
  remainingCount: number;
  doneCount: number;
  totalCount: number;
  emptyText: string;
  courses: WidgetCourse[];
  updatedAt: string;
}

export interface WidgetBuildInput {
  courses: Course[];
  /** 实际当前周；不在教学周/未设置校历时可能为 null */
  week: number | null;
  weekLabel: string;
  todayWeekday: number;
  now: Date;
}

export interface WidgetBuildResult {
  payload: WidgetPayload;
  progress: number;
}

/**
 * 生成桌面小组件所需的“今日未上课程摘要”与今日课程时长进度。
 * 已结束的课程只计入 doneCount/totalCount，不放进课程列表。
 */
export function buildWidgetData(input: WidgetBuildInput): WidgetBuildResult {
  const { courses, week, weekLabel, todayWeekday, now } = input;
  const nowMinutes = minutesFromDate(now);
  const todayCourses =
    week === null
      ? []
      : courses
          .filter(
            (course) =>
              course.day === todayWeekday && isActiveInWeek(course.weeks, week),
          )
          .sort(
            (a, b) =>
              a.start - b.start || a.name.localeCompare(b.name),
          );

  const remaining = todayCourses
    .filter((course) => courseEndMinutes(course) > nowMinutes)
    .map<WidgetCourse>((course) => ({
      name: course.name,
      room: extractRoomNumber(course.room) || '教室待定',
      time: courseTimeRange(course),
      group: groupShortLabel(course.start),
      status:
        nowMinutes >= courseStartMinutes(course) ? 'ongoing' : 'upcoming',
    }));
  const totalCount = todayCourses.length;
  const doneCount = totalCount - remaining.length;

  let emptyText = '';
  if (week === null) emptyText = '不在教学周内';
  else if (!totalCount) emptyText = '今天没有课';
  else if (!remaining.length) emptyText = '今天的课已全部上完';

  return {
    payload: {
      weekday: DAYS[todayWeekday - 1] ?? '',
      date: formatMonthDay(now),
      weekLabel,
      remainingCount: remaining.length,
      doneCount,
      totalCount,
      emptyText,
      courses: remaining,
      updatedAt: formatClock(nowMinutes),
    },
    progress: getDayCourseProgress(todayCourses, now).percent,
  };
}
