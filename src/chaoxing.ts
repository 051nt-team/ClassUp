import { Capacitor, registerPlugin } from '@capacitor/core';

/**
 * 学习通（超星）原生插件封装与类型。
 *
 * <p>原生插件名：{@code Chaoxing}（见 android/.../ChaoxingPlugin.java）。
 * 所有方法均为<b>只读</b>：登录由用户在系统 WebView 手动完成；同步只拉取作业/考试列表；
 * openTask 只在内置 WebView 打开原页查看。不提供答题、提交、刷课、考试作答等任何能力。</p>
 *
 * <p>浏览器预览（Vite dev / 桌面）没有原生插件：{@link isChaoxingSupported} 返回 false，
 * 各封装函数会返回安全的空状态或抛出中文提示，不会调用不存在的桥。</p>
 */

/** 原生返回的课程条目（字段名与 ChaoxingPlugin.coursesToArray 一致）。 */
export interface ChaoxingCourse {
  id?: string;
  name: string;
  teacher?: string;
  courseId?: string;
  classId?: string;
  personId?: string;
  cpi?: string;
  pageUrl?: string;
}

/** 原生返回的作业条目。dueAt 为 ISO（带 +08:00）或 null；dueEstimated 表示由“剩余时间”估算。 */
export interface ChaoxingHomework {
  id?: string;
  title: string;
  courseName?: string;
  courseId?: string;
  clazzId?: string;
  dueAt?: string | null;
  dueText?: string;
  dueEstimated?: boolean;
  expired?: boolean;
  status?: string;
  url: string;
}

/** 原生返回的考试条目。 */
export interface ChaoxingExam {
  id?: string;
  title: string;
  courseName?: string;
  startAt?: string | null;
  endAt?: string | null;
  timeText?: string;
  status?: string;
  examStatus?: string;
  answerStatus?: string;
  duration?: string;
  mode?: string;
  url: string;
}

/** fetchTasks 的统一返回结构（与原生契约一致）。 */
export interface ChaoxingSyncResult {
  platform?: string;
  homeworks: ChaoxingHomework[];
  exams: ChaoxingExam[];
  syncedAt?: string;
  warnings?: string[];
  courses?: ChaoxingCourse[];
}

/** status()/login() 的返回结构。savedAt 为毫秒时间戳或 null。 */
export interface ChaoxingStatusResult {
  loggedIn: boolean;
  savedAt?: number | null;
  /** false 表示当前环境无原生插件（浏览器预览）。 */
  supported?: boolean;
  alreadyLoggedIn?: boolean;
  cancelled?: boolean;
}

export interface ChaoxingFetchOptions {
  /** 最多同步多少门课程，默认 20，范围 1..30。 */
  maxCourses?: number;
  /** 是否尝试同步考试，默认 true。 */
  includeExams?: boolean;
}

export interface ChaoxingOpenTaskOptions {
  url: string;
  title?: string;
}

export interface ChaoxingPlugin {
  status(): Promise<ChaoxingStatusResult>;
  login(): Promise<ChaoxingStatusResult>;
  logout(): Promise<{ loggedIn: boolean }>;
  fetchTasks(options?: ChaoxingFetchOptions): Promise<ChaoxingSyncResult>;
  openTask(options: ChaoxingOpenTaskOptions): Promise<{ opened: boolean }>;
}

/** 原生插件桥（仅在 Capacitor 原生端可用；浏览器端调用会 Promise reject）。 */
export const Chaoxing = registerPlugin<ChaoxingPlugin>('Chaoxing');

/** 当前环境是否支持学习通同步（安卓原生端）。 */
export function isChaoxingSupported(): boolean {
  try {
    return Capacitor.isNativePlatform();
  } catch {
    return false;
  }
}

/** 原生/桥接错误对象里可能带的 code（AUTH_EXPIRED / RATE_LIMITED / BUSY / NETWORK / PARSE 等）。 */
export interface ChaoxingErrorInfo {
  code: string;
  message: string;
}

function errorMessage(err: unknown): string {
  if (err && typeof err === 'object') {
    const e = err as { message?: unknown; errorMessage?: unknown };
    if (typeof e.message === 'string' && e.message.trim()) return e.message.trim();
    if (typeof e.errorMessage === 'string' && e.errorMessage.trim()) return e.errorMessage.trim();
  }
  if (typeof err === 'string' && err.trim()) return err.trim();
  return '';
}

/** 提取 Capacitor 插件 reject 的 code/message，供上层映射为中文提示。 */
export function getChaoxingErrorInfo(err: unknown): ChaoxingErrorInfo {
  let code = '';
  if (err && typeof err === 'object') {
    const e = err as { code?: unknown };
    if (typeof e.code === 'string') code = e.code.trim();
  }
  return { code, message: errorMessage(err) };
}

const UNSUPPORTED_MESSAGE = '学习通同步仅支持 ClassUp 安卓端，当前环境（浏览器预览）不可用。';

function unsupportedError(): Error & { code?: string } {
  const err = new Error(UNSUPPORTED_MESSAGE) as Error & { code?: string };
  err.code = 'UNSUPPORTED_PLATFORM';
  return err;
}

/** 读取登录状态。浏览器预览返回 supported:false + 未登录，不抛错。 */
export async function chaoxingStatus(): Promise<ChaoxingStatusResult> {
  if (!isChaoxingSupported()) {
    return { loggedIn: false, savedAt: null, supported: false };
  }
  const res = await Chaoxing.status();
  return {
    loggedIn: !!res?.loggedIn,
    savedAt: typeof res?.savedAt === 'number' ? res.savedAt : null,
    supported: true,
  };
}

/** 打开内置 WebView 登录页（用户手动登录）。返回最终登录状态；用户取消不抛错。 */
export async function chaoxingLogin(): Promise<ChaoxingStatusResult> {
  if (!isChaoxingSupported()) throw unsupportedError();
  const res = await Chaoxing.login();
  return {
    loggedIn: !!res?.loggedIn,
    savedAt: typeof res?.savedAt === 'number' ? res.savedAt : null,
    supported: true,
    alreadyLoggedIn: !!res?.alreadyLoggedIn,
    cancelled: !!res?.cancelled,
  };
}

/** 退出登录：清空 CookieManager 与本机加密会话；JS 侧缓存由 learning.ts 清理。 */
export async function chaoxingLogout(): Promise<void> {
  if (!isChaoxingSupported()) return;
  await Chaoxing.logout();
}

/** 只读同步作业/考试。错误码见原生契约（AUTH_EXPIRED / RATE_LIMITED / BUSY / NETWORK / PARSE）。 */
export async function chaoxingFetchTasks(options: ChaoxingFetchOptions = {}): Promise<ChaoxingSyncResult> {
  if (!isChaoxingSupported()) throw unsupportedError();
  const payload: ChaoxingFetchOptions = {};
  if (typeof options.maxCourses === 'number' && Number.isFinite(options.maxCourses)) {
    payload.maxCourses = Math.max(1, Math.min(30, Math.round(options.maxCourses)));
  }
  if (typeof options.includeExams === 'boolean') {
    payload.includeExams = options.includeExams;
  }
  const res = await Chaoxing.fetchTasks(payload);
  return {
    platform: res?.platform ?? 'chaoxing',
    homeworks: Array.isArray(res?.homeworks) ? res.homeworks : [],
    exams: Array.isArray(res?.exams) ? res.exams : [],
    syncedAt: typeof res?.syncedAt === 'string' ? res.syncedAt : undefined,
    warnings: Array.isArray(res?.warnings) ? res.warnings.filter((w): w is string => typeof w === 'string') : [],
    courses: Array.isArray(res?.courses) ? res.courses : [],
  };
}

/** 在带登录态的内置 WebView 打开任务原页（只读查看）。url 必须是学习通域名。 */
export async function chaoxingOpenTask(options: ChaoxingOpenTaskOptions): Promise<void> {
  if (!isChaoxingSupported()) throw unsupportedError();
  if (!options || typeof options.url !== 'string' || !options.url.trim()) {
    const err = new Error('该任务没有可打开的原页链接') as Error & { code?: string };
    err.code = 'INVALID_URL';
    throw err;
  }
  await Chaoxing.openTask({ url: options.url.trim(), title: options.title ?? '' });
}
