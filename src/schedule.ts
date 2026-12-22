import { DAYS, PERIODS, PERIOD_ENDS } from './sample';
import type { Course } from './types';
import { isActiveInWeek } from './weeks';
import { addDays, formatISODate, formatMonthDay } from './semester';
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

export type WidgetCourseStatus = 'ongoing' | 'upcoming' | 'ended';

/**
 * 1.3 新增：今天全部课程（含已结束）的原始时间，供原生小组件按当前时间重算。
 *
 * 为什么要把原始分钟数传给原生：小组件在 App 进程退出后仍需随时间自动更新
 * （课程开始/进行中/已结束、剩余节数、今日课程时长进度）。仅传生成时刻的摘要
 * 无法在后台重算，因此把今天全部课程（包括已结束课程）的起止分钟一并写入 payload；
 * 原生只按当前本地时间做“状态/计数/进度”的纯函数重算，不涉及课表过滤、周次、校历等
 * 业务规则（这些仍由本文件在生成 payload 时完成）。
 */
export interface WidgetRawCourse {
  name: string;
  /** 已提取的教室号；没有教室时为“教室待定” */
  room: string;
  /** 时间段，例如 08:00–09:45（由节次作息表计算） */
  time: string;
  /** 上午 / 下午 / 晚间 */
  group: string;
  /** 当天 00:00 起的分钟数，例如 08:00 = 480 */
  startMinutes: number;
  /** 当天 00:00 起的分钟数，例如 09:45 = 585 */
  endMinutes: number;
  /** 生成 payload 时的状态快照；原生会按当前时间重算，不依赖该字段 */
  status: WidgetCourseStatus;
}

/** 1.3 起 payload 结构版本；原生可据此做兼容判断 */
export const WIDGET_PAYLOAD_SCHEMA_VERSION = 3;

export interface WidgetPayload {
  /** 旧字段：周几，例如“周四” */
  weekday: string;
  /**
   * 本地日期，1.3 起为 YYYY-MM-DD。原生用它判断 payload 是否跨日（跨日后不再展示过期课程）。
   * 旧版 payload 的 date 是展示用的 MM/DD，原生读取到非 ISO 格式时会回退旧渲染逻辑。
   */
  date: string;
  /** 1.3 新增：展示用短日期 MM/DD（旧展示格式，避免把 ISO 日期直接显示在卡片上） */
  dateLabel: string;
  weekLabel: string;
  /** 旧字段：生成时刻的未结束课程数；原生重算时会按当前时间覆盖 */
  remainingCount: number;
  /** 旧字段：生成时刻的已结束课程数；原生重算时会按当前时间覆盖 */
  doneCount: number;
  /** 旧字段：今天课程总数；原生重算时会按当前时间覆盖 */
  totalCount: number;
  emptyText: string;
  /** 旧字段：生成时刻未结束的课程（旧原生/调试用）；原生重算使用 todayCourses */
  courses: WidgetCourse[];
  /** 旧字段：生成时刻 HH:mm */
  updatedAt: string;
  /** 1.3 新增：payload 结构版本 */
  schemaVersion: number;
  /** 1.3 新增：生成时刻的本地时间戳（毫秒），仅用于调试/排查 */
  generatedAtEpochMs: number;
  /** 1.3 新增：今天全部课程（含已结束），按开始时间排序，供原生重算 */
  todayCourses: WidgetRawCourse[];
  /** 1.5.2 新增：明天的全部课程；今天全部结束后立即预览，跨到明天后接管“今日” */
  tomorrowCourses: WidgetRawCourse[];
  /** 1.5.2 新增：明天本地日期（YYYY-MM-DD） */
  tomorrowDate: string;
  /** 1.5.2 新增：明天展示用短日期（MM/DD） */
  tomorrowDateLabel: string;
  /** 1.5.2 新增：明天周几 */
  tomorrowWeekday: string;
  /** 1.5.2 新增：明天周次文案 */
  tomorrowWeekLabel: string;
  /** 1.5.2 新增：明天没有课时的提示（空课/不在教学周） */
  tomorrowEmptyText: string;
}

export interface WidgetBuildInput {
  courses: Course[];
  /** 实际当前周；不在教学周/未设置校历时可能为 null */
  week: number | null;
  weekLabel: string;
  todayWeekday: number;
  now: Date;
  /** 明天所在实际周；不传时按当前周与是否周日推算（兼容直接调用方/旧测试） */
  tomorrowWeek?: number | null;
  /** 明天周次文案；不传时由 tomorrowWeek 生成 */
  tomorrowWeekLabel?: string;
}

export interface WidgetBuildResult {
  payload: WidgetPayload;
  progress: number;
}

/**
 * 生成桌面小组件所需的“今日未上课程摘要”与今日课程时长进度。
 * 已结束的课程只计入 doneCount/totalCount，不放进课程列表。
 *
 * 1.3 起同时输出原生重算所需的原始数据：
 * - `date`（YYYY-MM-DD）与 `dateLabel`（MM/DD）用于日期新鲜度判断与展示；
 * - `todayCourses` 包含今天全部课程（含已结束）的起止分钟，原生据此按当前本地时间重算
 *   状态前缀、剩余/已上/总节数、课程时长进度与空状态文案；
 * - 1.5.2 起同时附加明天原始课程与日期/周次；今天课程全部结束后，原生立即显示明天课程，
 *   跨到明天后直接接管今日，无需等待 App 再次打开；
 * - `courses`、`remainingCount`、`doneCount`、`totalCount`、`emptyText`、`progress`
 *   保持旧语义，旧原生或降级路径仍可正常显示。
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

  const rawTodayCourses = todayCourses.map<WidgetRawCourse>((course) => {
    return rawWidgetCourse(course, nowMinutes);
  });

  const tomorrow = addDays(now, 1);
  const tomorrowWeekday = todayWeekday === 7 ? 1 : todayWeekday + 1;
  const tomorrowWeek =
    input.tomorrowWeek !== undefined
      ? input.tomorrowWeek
      : week === null
        ? null
        : todayWeekday === 7
          ? week + 1
          : week;
  const tomorrowWeekLabel =
    input.tomorrowWeekLabel ??
    (tomorrowWeek === null ? '不在教学周' : `第 ${tomorrowWeek} 周`);
  const tomorrowCourses =
    tomorrowWeek === null
      ? []
      : courses
          .filter(
            (course) =>
              course.day === tomorrowWeekday && isActiveInWeek(course.weeks, tomorrowWeek),
          )
          .sort(
            (a, b) =>
              a.start - b.start || a.name.localeCompare(b.name),
          );
  const rawTomorrowCourses = tomorrowCourses.map<WidgetRawCourse>((course) =>
    rawWidgetCourse(course, 0, true),
  );
  let tomorrowEmptyText = '';
  if (tomorrowWeek === null) tomorrowEmptyText = '明天不在教学周内';
  else if (!tomorrowCourses.length) tomorrowEmptyText = '明天没有课';

  let emptyText = '';
  if (week === null) emptyText = '不在教学周内';
  else if (!totalCount) emptyText = '今天没有课';
  else if (!remaining.length) emptyText = '今天的课已全部上完';

  return {
    payload: {
      weekday: DAYS[todayWeekday - 1] ?? '',
      date: formatISODate(now),
      dateLabel: formatMonthDay(now),
      weekLabel,
      remainingCount: remaining.length,
      doneCount,
      totalCount,
      emptyText,
      courses: remaining,
      updatedAt: formatClock(nowMinutes),
      schemaVersion: WIDGET_PAYLOAD_SCHEMA_VERSION,
      generatedAtEpochMs: now.getTime(),
      todayCourses: rawTodayCourses,
      tomorrowCourses: rawTomorrowCourses,
      tomorrowDate: formatISODate(tomorrow),
      tomorrowDateLabel: formatMonthDay(tomorrow),
      tomorrowWeekday: DAYS[tomorrowWeekday - 1] ?? '',
      tomorrowWeekLabel,
      tomorrowEmptyText,
    },
    progress: getDayCourseProgress(todayCourses, now).percent,
  };
}

/** 把课程转成原生重算所需的原始字段；status 仅为快照，原生会按当前时间重算。 */
function rawWidgetCourse(
  course: Course,
  nowMinutes: number,
  forceUpcoming = false,
): WidgetRawCourse {
  const startMinutes = courseStartMinutes(course);
  const endMinutes = courseEndMinutes(course);
  const status: WidgetCourseStatus =
    forceUpcoming || nowMinutes < startMinutes
      ? 'upcoming'
      : nowMinutes >= endMinutes
        ? 'ended'
        : 'ongoing';
  return {
    name: course.name,
    room: extractRoomNumber(course.room) || '教室待定',
    time: courseTimeRange(course),
    group: groupShortLabel(course.start),
    startMinutes,
    endMinutes,
    status,
  };
}
