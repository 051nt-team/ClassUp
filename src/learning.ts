import {
  chaoxingFetchTasks,
  chaoxingLogin,
  chaoxingLogout,
  chaoxingOpenTask,
  chaoxingStatus,
  getChaoxingErrorInfo,
  isChaoxingSupported,
} from './chaoxing';
import type { ChaoxingExam, ChaoxingHomework, ChaoxingSyncResult } from './chaoxing';

/**
 * 学习任务平台适配层：统一的数据模型、平台适配器接口、缓存、筛选/排序/时间整理。
 *
 * <p>设计目标：UI（LearningSheet.vue）只依赖本文件的统一结构；原生侧先实现“学习通”，
 * 后续加雨课堂等平台时，只需新增一个 {@link LearningPlatformAdapter} 实现并注册到
 * {@link learningPlatforms}，UI 与缓存逻辑无需改动。</p>
 *
 * <p><b>只读语义：</b>本文件不包含任何答题/提交/刷课逻辑；所有任务仅用于展示与打开原页。
 * 缓存只保存任务标题、课程名、时间、状态、链接等展示字段，不保存 Cookie、密码或页面 HTML。</p>
 *
 * <p><b>时间：</b>学习通服务器时间为北京时间（+08:00）。原生返回 ISO 带偏移；本文件把
 * 可解析时间统一为 ISO（UTC，便于排序/缓存），展示时按设备本地时区格式化；解析失败则
 * 保留原始文案（dueText/timeText），不丢信息。</p>
 */

export type LearningPlatformId = 'chaoxing';
export type LearningTaskType = 'homework' | 'exam';
export type LearningTaskFilter = 'pending' | 'all';
export type LearningSortOrder = 'asc' | 'desc';

export const LEARNING_PLATFORM_NAME: Record<LearningPlatformId, string> = {
  chaoxing: '学习通',
};

/** 登录状态。supported=false 表示当前环境无原生能力（浏览器预览）。 */
export interface LearningStatus {
  supported: boolean;
  loggedIn: boolean;
  savedAt: number | null;
}

/** 统一任务模型（作业与考试共用；按 type 区分）。 */
export interface LearningTask {
  id: string;
  platform: LearningPlatformId;
  type: LearningTaskType;
  title: string;
  courseName: string;
  status: string;
  /** 原页链接（学习通域名）；为空表示无法打开。 */
  url: string;
  /** 作业：截止时间 ISO；考试：null。 */
  dueAt: string | null;
  /** 作业：原始截止/剩余时间文案（如“剩余 2 天 3 小时”）。 */
  dueText: string;
  /** 作业：dueAt 是否由“剩余时间”估算（非精确截止时间）。 */
  dueEstimated: boolean;
  /** 作业：是否已过期（来自原生解析状态/时间）。 */
  expired: boolean;
  /** 考试：开始/结束时间 ISO。 */
  startAt: string | null;
  endAt: string | null;
  /** 考试：原始时间文案（解析失败时用于展示）。 */
  timeText: string;
  /** 考试：时长/方式/状态原文（可选展示）。 */
  duration: string;
  mode: string;
  examStatus: string;
  answerStatus: string;
  /** 是否待完成（按当前时间计算；缓存中保存的是写入时结果，展示时用 isPendingTask 重算）。 */
  pending: boolean;
}

export interface LearningCourse {
  id: string;
  name: string;
  teacher: string;
}

/** 一次同步的完整快照（也是 localStorage 缓存结构）。 */
export interface LearningSnapshot {
  platform: LearningPlatformId;
  tasks: LearningTask[];
  syncedAt: string | null;
  warnings: string[];
  courses: LearningCourse[];
  cachedAt: number;
}

/** 平台适配器接口：后续新增平台实现该接口即可。 */
export interface LearningPlatformAdapter {
  id: LearningPlatformId;
  name: string;
  status(): Promise<LearningStatus>;
  login(): Promise<LearningStatus>;
  logout(): Promise<void>;
  fetchTasks(options?: { maxCourses?: number; includeExams?: boolean }): Promise<LearningSnapshot>;
  openTask(task: LearningTask): Promise<void>;
}

export interface LearningTaskCounts {
  homework: { total: number; pending: number };
  exam: { total: number; pending: number };
}

export interface TaskScheduleView {
  /** 主时间文案（如“12-20 15:00 截止”“12-26 19:00 – 21:00”）。 */
  primary: string;
  /** 补充文案（原始剩余时间、时长/方式等）。 */
  secondary: string;
  /** 是否已过期/已截止（仅展示用；是否 pending 以 isPendingTask 为准）。 */
  overdue: boolean;
  /** 截止时间是否由剩余时间估算。 */
  estimated: boolean;
}

// ------------------------------------------------------------------ 状态判定

const HOMEWORK_DONE_WORDS = ['已完成', '已提交', '待批阅', '已批阅', '已批改', '已交卷'];
const EXAM_DONE_WORDS = ['已完成', '已交卷', '已提交', '待批阅', '已批阅', '已批改', '已出分', '已公布'];
const EXPIRED_WORDS = ['已过期', '已截止', '已失效', '已关闭'];
const EXAM_ENDED_WORDS = ['已结束'];

function containsAny(text: string, words: string[]): boolean {
  if (!text) return false;
  for (const w of words) {
    if (text.includes(w)) return true;
  }
  return false;
}

function statusText(task: LearningTask): string {
  return [task.status, task.examStatus, task.answerStatus, task.dueText, task.timeText]
    .filter((v) => typeof v === 'string' && v.length > 0)
    .join(' ');
}

/** 作业/考试是否已“完成/已交”（已交卷、待批阅等均视为无需再完成）。 */
export function isTaskDone(task: LearningTask): boolean {
  if (task.type === 'homework') {
    return containsAny(task.status, HOMEWORK_DONE_WORDS);
  }
  return containsAny(`${task.status} ${task.examStatus} ${task.answerStatus}`, EXAM_DONE_WORDS);
}

/**
 * 是否已过期/已截止/已结束：
 * - 状态或原始文案含“已过期/已截止/已失效/已关闭”；
 * - 作业：状态含“已结束”，或 dueAt <= now（含按剩余时间估算的截止点）；
 * - 考试：状态含“已结束”，或 endAt <= now。
 * 注意：考试没有 endAt 且状态未结束时，即使 startAt 已过也仍算待完成（可能进行中）。
 */
export function isTaskExpired(task: LearningTask, now: number = Date.now()): boolean {
  const text = statusText(task);
  if (containsAny(text, EXPIRED_WORDS)) return true;
  if (task.type === 'homework') {
    if (task.expired) return true;
    if (text.includes('已结束')) return true;
    const due = parseTime(task.dueAt);
    if (due !== null && due <= now) return true;
    return false;
  }
  if (containsAny(text, EXAM_ENDED_WORDS)) return true;
  const end = parseTime(task.endAt);
  if (end !== null && end <= now) return true;
  return false;
}

/** 是否待完成：未完成且未过期。已过期未交的作业/缺考不进入“待完成”，但仍在“全部”里可见。 */
export function isPendingTask(task: LearningTask, now: number = Date.now()): boolean {
  return !isTaskDone(task) && !isTaskExpired(task, now);
}

export type TaskTone = 'done' | 'overdue' | 'pending';

export function getTaskTone(task: LearningTask, now: number = Date.now()): TaskTone {
  if (isTaskDone(task)) return 'done';
  if (isTaskExpired(task, now)) return 'overdue';
  return 'pending';
}

export function getTaskStatusLabel(task: LearningTask, now: number = Date.now()): string {
  const s = (task.status || '').trim();
  if (s) return s;
  if (isTaskDone(task)) return '已完成';
  if (isTaskExpired(task, now)) return '已结束';
  return task.type === 'exam' ? '待考试' : '待完成';
}

// ------------------------------------------------------------------ 时间整理

/** 解析时间为毫秒时间戳；无效返回 null。 */
export function parseTime(value: string | null | undefined): number | null {
  if (typeof value !== 'string') return null;
  const s = value.trim();
  if (!s) return null;
  const ms = Date.parse(s);
  return Number.isNaN(ms) ? null : ms;
}

/**
 * 把原生/外部时间字符串转为规范 ISO（可解析时），失败返回 null。
 * 学习通时间无时区信息时按北京时间（+08:00）解释，避免设备时区不同导致偏移。
 */
export function toIsoOrNull(raw: unknown, now: number = Date.now()): string | null {
  if (typeof raw !== 'string') return null;
  const s = raw.trim();
  if (!s) return null;

  let normalized = s;
  const localFull = /^(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2})(?::(\d{2}))?$/.exec(s);
  if (localFull) {
    normalized = `${localFull[1]}-${localFull[2]}-${localFull[3]}T${localFull[4]}:${localFull[5]}:${localFull[6] ?? '00'}+08:00`;
  } else if (/^\d{4}-\d{2}-\d{2}$/.test(s)) {
    normalized = `${s}T00:00:00+08:00`;
  } else {
    const short = /^(\d{1,2})-(\d{1,2})\s+(\d{1,2}):(\d{2})$/.exec(s);
    if (short) {
      const month = Number(short[1]);
      const day = Number(short[2]);
      const hour = Number(short[3]);
      const minute = Number(short[4]);
      if (month < 1 || month > 12 || day < 1 || day > 31 || hour > 23 || minute > 59) return null;
      const nowYear = new Date(now).getFullYear();
      let best: number | null = null;
      for (const year of [nowYear - 1, nowYear, nowYear + 1]) {
        const candidate = Date.parse(
          `${year}-${String(month).padStart(2, '0')}-${String(day).padStart(2, '0')}T${String(hour).padStart(2, '0')}:${String(minute).padStart(2, '0')}:00+08:00`,
        );
        if (Number.isNaN(candidate)) continue;
        if (best === null || Math.abs(candidate - now) < Math.abs(best - now)) best = candidate;
      }
      if (best === null) return null;
      return new Date(best).toISOString();
    }
  }
  const ms = Date.parse(normalized);
  if (Number.isNaN(ms)) return null;
  return new Date(ms).toISOString();
}

function pad2(n: number): string {
  return n < 10 ? `0${n}` : String(n);
}

/** 按设备本地时区格式化为 MM-DD HH:mm 或 YYYY-MM-DD HH:mm；无效返回 ''。 */
export function formatDateTime(value: string | number | null | undefined, withYear = false): string {
  if (value === null || value === undefined || value === '') return '';
  const ms = typeof value === 'number' ? value : parseTime(value);
  if (ms === null || Number.isNaN(ms)) return '';
  const d = new Date(ms);
  const date = `${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`;
  const time = `${pad2(d.getHours())}:${pad2(d.getMinutes())}`;
  return withYear ? `${d.getFullYear()}-${date} ${time}` : `${date} ${time}`;
}

function formatSmart(value: string | number | null | undefined, now: number): string {
  const ms = typeof value === 'number' ? value : parseTime(value);
  if (ms === null) return '';
  const year = new Date(ms).getFullYear();
  const nowYear = new Date(now).getFullYear();
  return formatDateTime(ms, year !== nowYear);
}

function sameLocalDay(a: number, b: number): boolean {
  const da = new Date(a);
  const db = new Date(b);
  return (
    da.getFullYear() === db.getFullYear() &&
    da.getMonth() === db.getMonth() &&
    da.getDate() === db.getDate()
  );
}

/**
 * 生成任务时间展示文案：
 * - 作业：截止时间（估算时加“约”并保留原始剩余时间）；无 dueAt 时展示 dueText/“截止时间未知”。
 * - 考试：开始–结束（同日只写一次日期）；无 ISO 时间时回退 timeText。
 */
export function describeTaskSchedule(task: LearningTask, now: number = Date.now()): TaskScheduleView {
  if (task.type === 'homework') {
    const due = parseTime(task.dueAt);
    const raw = (task.dueText || '').trim();
    const overdueByTime = due !== null && due <= now;
    // 已完成/已交的作业不再标“已过期”，避免“已完成但截止时间已过”被标红。
    const overdue =
      !isTaskDone(task) &&
      (overdueByTime || task.expired || containsAny(statusText(task), EXPIRED_WORDS));
    if (due !== null) {
      const primary = `${task.dueEstimated ? '约 ' : ''}${formatSmart(due, now)} 截止`;
      let secondary = '';
      if (task.dueEstimated) {
        secondary = raw ? `${raw}（按当前剩余时间估算）` : '按当前剩余时间估算';
      } else if (raw && !raw.includes(formatSmart(due, now))) {
        secondary = raw;
      }
      return { primary, secondary, overdue, estimated: task.dueEstimated };
    }
    return {
      primary: raw || '截止时间未知',
      secondary: task.dueEstimated && raw ? '按当前剩余时间估算' : '',
      overdue,
      estimated: task.dueEstimated,
    };
  }

  const start = parseTime(task.startAt);
  const end = parseTime(task.endAt);
  const raw = (task.timeText || '').trim();
  const overdueByTime = end !== null && end <= now && !isTaskDone(task);
  // 已完成/已交卷的考试不标“已过期”，避免“已结束 / 已交卷”被标红。
  const overdue = !isTaskDone(task)
    && (overdueByTime || task.expired || containsAny(statusText(task), EXPIRED_WORDS) || containsAny(statusText(task), EXAM_ENDED_WORDS));
  const extras: string[] = [];
  const d = (task.duration || '').trim();
  if (d) extras.push(/^时长/.test(d) ? d : `时长 ${d}`);
  const m = (task.mode || '').trim();
  if (m) extras.push(m);

  if (start !== null && end !== null) {
    const startText = formatSmart(start, now);
    const endText = sameLocalDay(start, end) ? formatSmart(end, now).split(' ').pop() || formatSmart(end, now) : formatSmart(end, now);
    return {
      primary: `${startText} – ${endText}`,
      secondary: extras.join(' · '),
      overdue,
      estimated: false,
    };
  }
  if (start !== null) {
    return {
      primary: `开始 ${formatSmart(start, now)}`,
      secondary: extras.join(' · '),
      overdue,
      estimated: false,
    };
  }
  return {
    primary: raw || '考试时间未知',
    secondary: extras.join(' · '),
    overdue,
    estimated: false,
  };
}

// ------------------------------------------------------------------ 数据整理（学习通 → 统一结构）

function cleanString(value: unknown): string {
  return typeof value === 'string' ? value.replace(/\s+/g, ' ').trim() : '';
}

function safeUrl(value: unknown): string {
  if (typeof value !== 'string') return '';
  const s = value.trim();
  if (!/^https?:\/\//i.test(s)) return '';
  return s;
}

function fallbackUrl(value: unknown): string {
  // 原生应该只返回 http(s) 链接；这里对非 http 的原始值不保留，避免 openTask 报错源不明。
  return safeUrl(value);
}

function buildTaskId(prefix: string, nativeId: unknown, url: string, title: string, index: number): string {
  const id = cleanString(nativeId);
  if (id) return id;
  const base = `${url || title}`;
  let hash = 2166136261;
  for (let i = 0; i < base.length; i += 1) {
    hash ^= base.charCodeAt(i);
    hash = Math.imul(hash, 16777619);
  }
  return `${prefix}-${(hash >>> 0).toString(16)}-${index}`;
}

function baseTask(platform: LearningPlatformId): LearningTask {
  return {
    id: '',
    platform,
    type: 'homework',
    title: '',
    courseName: '',
    status: '',
    url: '',
    dueAt: null,
    dueText: '',
    dueEstimated: false,
    expired: false,
    startAt: null,
    endAt: null,
    timeText: '',
    duration: '',
    mode: '',
    examStatus: '',
    answerStatus: '',
    pending: true,
  };
}

function mapHomework(
  raw: ChaoxingHomework,
  platform: LearningPlatformId,
  index: number,
  now: number,
  seen: Set<string>,
): LearningTask | null {
  if (!raw || typeof raw !== 'object') return null;
  const title = cleanString(raw.title) || '未命名作业';
  const url = fallbackUrl(raw.url);
  const task = baseTask(platform);
  task.type = 'homework';
  task.title = title;
  task.courseName = cleanString(raw.courseName);
  task.status = cleanString(raw.status);
  task.url = url;
  task.dueAt = toIsoOrNull(raw.dueAt, now);
  task.dueText = cleanString(raw.dueText);
  task.dueEstimated = raw.dueEstimated === true;
  task.expired = raw.expired === true;
  task.id = buildTaskId('hw', raw.id, url, title, index);
  task.pending = isPendingTask(task, now);
  if (seen.has(task.id)) {
    // 极端情况下原生 id 冲突：加序号避免列表 key 重复
    let n = 1;
    while (seen.has(`${task.id}#${n}`)) n += 1;
    task.id = `${task.id}#${n}`;
  }
  seen.add(task.id);
  return task;
}

function mapExam(
  raw: ChaoxingExam,
  platform: LearningPlatformId,
  index: number,
  now: number,
  seen: Set<string>,
): LearningTask | null {
  if (!raw || typeof raw !== 'object') return null;
  const title = cleanString(raw.title) || '未命名考试';
  const url = fallbackUrl(raw.url);
  const task = baseTask(platform);
  task.type = 'exam';
  task.title = title;
  task.courseName = cleanString(raw.courseName);
  task.examStatus = cleanString(raw.examStatus);
  task.answerStatus = cleanString(raw.answerStatus);
  const combined = [task.examStatus, task.answerStatus].filter(Boolean).join(' / ');
  task.status = cleanString(raw.status) || combined;
  task.url = url;
  task.startAt = toIsoOrNull(raw.startAt, now);
  task.endAt = toIsoOrNull(raw.endAt, now);
  task.timeText = cleanString(raw.timeText);
  task.duration = cleanString(raw.duration);
  task.mode = cleanString(raw.mode);
  task.id = buildTaskId('exam', raw.id, url, title, index);
  task.pending = isPendingTask(task, now);
  if (seen.has(task.id)) {
    let n = 1;
    while (seen.has(`${task.id}#${n}`)) n += 1;
    task.id = `${task.id}#${n}`;
  }
  seen.add(task.id);
  return task;
}

/**
 * 把原生 fetchTasks 结果整理为统一快照：校验字段、补默认值、规范化时间、计算 pending、
 * 去重、去空。不会抛错；坏数据尽量跳过。
 */
export function normalizeChaoxingResult(
  native: ChaoxingSyncResult | null | undefined,
  platform: LearningPlatformId = 'chaoxing',
  now: number = Date.now(),
): LearningSnapshot {
  const homeworks = Array.isArray(native?.homeworks) ? native.homeworks : [];
  const exams = Array.isArray(native?.exams) ? native.exams : [];
  const seen = new Set<string>();
  const tasks: LearningTask[] = [];
  homeworks.forEach((raw, i) => {
    const t = mapHomework(raw, platform, i, now, seen);
    if (t) tasks.push(t);
  });
  exams.forEach((raw, i) => {
    const t = mapExam(raw, platform, i, now, seen);
    if (t) tasks.push(t);
  });

  const warnings = Array.isArray(native?.warnings)
    ? Array.from(new Set(native.warnings.map((w) => cleanString(w)).filter(Boolean)))
    : [];
  const courses: LearningCourse[] = Array.isArray(native?.courses)
    ? native.courses
        .filter((c) => !!c && typeof c === 'object')
        .map((c, i) => ({
          id: cleanString(c.id) || `course-${i}`,
          name: cleanString(c.name) || '未命名课程',
          teacher: cleanString(c.teacher),
        }))
    : [];
  const syncedAt = typeof native?.syncedAt === 'string' && native.syncedAt.trim()
    ? native.syncedAt.trim()
    : new Date(now).toISOString();

  return {
    platform,
    tasks,
    syncedAt,
    warnings,
    courses,
    cachedAt: now,
  };
}

export function createEmptySnapshot(platform: LearningPlatformId = 'chaoxing', now: number = Date.now()): LearningSnapshot {
  return { platform, tasks: [], syncedAt: null, warnings: [], courses: [], cachedAt: now };
}

// ------------------------------------------------------------------ 筛选 / 排序 / 计数

/** 按类型与“待完成/全部”筛选（pending 用当前时间动态重算，避免缓存状态过期）。 */
export function filterTasks(
  tasks: LearningTask[],
  type: LearningTaskType,
  filter: LearningTaskFilter,
  now: number = Date.now(),
): LearningTask[] {
  const list = tasks.filter((t) => t && t.type === type);
  if (filter === 'all') return list;
  return list.filter((t) => isPendingTask(t, now));
}

/** 任务的主时间字段：作业按截止时间，考试按开始时间（无开始时间则结束时间）。 */
export function taskPrimaryTime(task: LearningTask): string | null {
  if (task.type === 'homework') return task.dueAt;
  return task.startAt ?? task.endAt;
}

/**
 * 按截止/开始时间排序。asc=最早优先，desc=最晚优先；无有效时间的任务始终排在最后，
 * 时间相同按标题/ID 稳定排序。
 */
export function sortTasks(tasks: LearningTask[], order: LearningSortOrder = 'asc'): LearningTask[] {
  const dir = order === 'desc' ? -1 : 1;
  const timeOf = (t: LearningTask): number | null => parseTime(taskPrimaryTime(t));
  return [...tasks].sort((a, b) => {
    const ta = timeOf(a);
    const tb = timeOf(b);
    if (ta === null && tb === null) return a.title.localeCompare(b.title, 'zh-CN') || a.id.localeCompare(b.id);
    if (ta === null) return 1;
    if (tb === null) return -1;
    if (ta !== tb) return (ta - tb) * dir;
    return a.title.localeCompare(b.title, 'zh-CN') || a.id.localeCompare(b.id);
  });
}

export function getTaskCounts(tasks: LearningTask[], now: number = Date.now()): LearningTaskCounts {
  const counts: LearningTaskCounts = {
    homework: { total: 0, pending: 0 },
    exam: { total: 0, pending: 0 },
  };
  for (const t of tasks) {
    if (!t || (t.type !== 'homework' && t.type !== 'exam')) continue;
    counts[t.type].total += 1;
    if (isPendingTask(t, now)) counts[t.type].pending += 1;
  }
  return counts;
}

// ------------------------------------------------------------------ 缓存（localStorage）

export const LEARNING_CACHE_PREFIX = 'classup.learning.v1.';
export const LEARNING_CACHE_VERSION = 1;
/** 单平台最多缓存的任务条数，避免异常数据占满 localStorage。 */
export const MAX_CACHED_TASKS = 400;

export function learningCacheKey(platform: LearningPlatformId): string {
  return `${LEARNING_CACHE_PREFIX}${platform}`;
}

interface CachedPayload {
  version: number;
  platform: LearningPlatformId;
  tasks: LearningTask[];
  syncedAt: string | null;
  warnings: string[];
  courses: LearningCourse[];
  cachedAt: number;
}

function isRecord(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v);
}

function isLearningTask(v: unknown, platform: LearningPlatformId): v is LearningTask {
  if (!isRecord(v)) return false;
  if (v.platform !== platform) return false;
  if (v.type !== 'homework' && v.type !== 'exam') return false;
  if (typeof v.id !== 'string' || typeof v.title !== 'string') return false;
  if (typeof v.url !== 'string') return false;
  if (v.dueAt !== null && typeof v.dueAt !== 'string') return false;
  if (v.startAt !== null && typeof v.startAt !== 'string') return false;
  if (v.endAt !== null && typeof v.endAt !== 'string') return false;
  if (typeof v.pending !== 'boolean') return false;
  return true;
}

/** 读取缓存；无缓存/损坏/版本不符时返回 null，不抛错。 */
export function loadLearningCache(platform: LearningPlatformId = 'chaoxing', now: number = Date.now()): LearningSnapshot | null {
  if (typeof localStorage === 'undefined') return null;
  try {
    const raw = localStorage.getItem(learningCacheKey(platform));
    if (!raw) return null;
    const data: unknown = JSON.parse(raw);
    if (!isRecord(data)) return null;
    if (data.version !== LEARNING_CACHE_VERSION || data.platform !== platform) return null;
    const tasks = Array.isArray(data.tasks)
      ? data.tasks.filter((t): t is LearningTask => isLearningTask(t, platform)).slice(0, MAX_CACHED_TASKS)
      : [];
    const warnings = Array.isArray(data.warnings)
      ? data.warnings.filter((w): w is string => typeof w === 'string').slice(0, 50)
      : [];
    const courses: LearningCourse[] = Array.isArray(data.courses)
      ? data.courses
          .filter(isRecord)
          .map((c, i) => ({
            id: typeof c.id === 'string' ? c.id : `course-${i}`,
            name: typeof c.name === 'string' && c.name ? c.name : '未命名课程',
            teacher: typeof c.teacher === 'string' ? c.teacher : '',
          }))
          .slice(0, 50)
      : [];
    const syncedAt = typeof data.syncedAt === 'string' && data.syncedAt ? data.syncedAt : null;
    const cachedAt = typeof data.cachedAt === 'number' && Number.isFinite(data.cachedAt) ? data.cachedAt : now;
    if (!tasks.length && !syncedAt) return null;
    return { platform, tasks, syncedAt, warnings, courses, cachedAt };
  } catch {
    return null;
  }
}

/** 写入缓存；返回是否成功（localStorage 不可用/配额满时静默返回 false）。 */
export function saveLearningCache(snapshot: LearningSnapshot, now: number = Date.now()): boolean {
  if (typeof localStorage === 'undefined') return false;
  try {
    const payload: CachedPayload = {
      version: LEARNING_CACHE_VERSION,
      platform: snapshot.platform,
      tasks: (snapshot.tasks || []).slice(0, MAX_CACHED_TASKS).map((t) => ({ ...t })),
      syncedAt: snapshot.syncedAt,
      warnings: (snapshot.warnings || []).slice(0, 50),
      courses: (snapshot.courses || []).slice(0, 50).map((c) => ({ ...c })),
      cachedAt: now,
    };
    localStorage.setItem(learningCacheKey(snapshot.platform), JSON.stringify(payload));
    return true;
  } catch {
    return false;
  }
}

export function clearLearningCache(platform: LearningPlatformId = 'chaoxing'): void {
  if (typeof localStorage === 'undefined') return;
  try {
    localStorage.removeItem(learningCacheKey(platform));
  } catch {
    // 忽略
  }
}

// ------------------------------------------------------------------ 错误整理

export interface LearningErrorInfo {
  code: string;
  message: string;
  authExpired: boolean;
}

/** 把原生/Capacitor/浏览器异常统一成可展示的中文提示，并识别登录失效。 */
export function parseLearningError(err: unknown, fallback = '操作失败，请稍后重试'): LearningErrorInfo {
  const info = getChaoxingErrorInfo(err);
  let code = info.code;
  let message = info.message;
  if (!message) message = fallback;
  if (!code && /failed to fetch|networkerror|load failed|network request failed/i.test(message)) {
    message = '网络连接失败，请检查网络后重试';
    code = 'NETWORK';
  }
  if (!code && /unsupported_platform|仅支持 ClassUp 安卓端/i.test(message)) {
    code = 'UNSUPPORTED_PLATFORM';
  }
  const authExpired = code === 'AUTH_EXPIRED' || /登录已失效|登录状态失效|请重新登录学习通/.test(message);
  if (authExpired && !message) message = '登录已失效，请重新登录学习通';
  return { code, message, authExpired };
}

// ------------------------------------------------------------------ 平台适配器（先支持学习通）

export const chaoxingAdapter: LearningPlatformAdapter = {
  id: 'chaoxing',
  name: '学习通',
  async status(): Promise<LearningStatus> {
    const res = await chaoxingStatus();
    return {
      supported: res.supported !== false && isChaoxingSupported(),
      loggedIn: res.loggedIn === true,
      savedAt: typeof res.savedAt === 'number' ? res.savedAt : null,
    };
  },
  async login(): Promise<LearningStatus> {
    const res = await chaoxingLogin();
    return {
      supported: true,
      loggedIn: res.loggedIn === true,
      savedAt: typeof res.savedAt === 'number' ? res.savedAt : null,
    };
  },
  async logout(): Promise<void> {
    await chaoxingLogout();
  },
  async fetchTasks(options?: { maxCourses?: number; includeExams?: boolean }): Promise<LearningSnapshot> {
    const native = await chaoxingFetchTasks(options);
    return normalizeChaoxingResult(native);
  },
  async openTask(task: LearningTask): Promise<void> {
    await chaoxingOpenTask({ url: task.url, title: task.title });
  },
};

/** 已注册平台；新增平台在此登记即可。 */
export const learningPlatforms: Record<LearningPlatformId, LearningPlatformAdapter> = {
  chaoxing: chaoxingAdapter,
};

export function getLearningPlatform(platform: LearningPlatformId = 'chaoxing'): LearningPlatformAdapter {
  return learningPlatforms[platform] ?? chaoxingAdapter;
}
