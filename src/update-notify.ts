import { Capacitor, registerPlugin } from '@capacitor/core';
import type { PluginListenerHandle } from '@capacitor/core';

/**
 * 新版本摘要推送（Android 原生后台检查）的 JS 封装。
 *
 * 原生侧 `UpdateNotifyPlugin` 用 AlarmManager 定时（默认 12 小时）访问 GitHub Releases，
 * 发现严格更高的版本时发一条带更新摘要的系统通知，点通知打开 App；全程不依赖后端、
 * 不上传任何数据。本文件只做三件事：
 *
 * 1. 声明与原生返回值一一对应的类型（字段缺失/平台不支持时都能安全降级）；
 * 2. 把 `registerPlugin('UpdateNotify')` 收在一个模块里，UI 不需要关心桥；
 * 3. 浏览器预览、旧版原生（没有该方法）或原生异常时返回默认对象，**不 reject**，
 *    避免「设置页因为在浏览器里预览而白屏/报错」。
 *
 * 使用建议：
 * - App 启动（挂载后）调用一次 {@link configureUpdateNotify}，传入当前版本，让原生据此比较；
 * - 设置项里展示 {@link getUpdateNotifyStatus} 的 `nextCheckLabel` / `notifyPermission`；
 * - 「检查更新」按钮的主路径仍可用 `src/update.ts` 的前端检查，只有它超时/失败时
 *   才调用 {@link checkUpdateNotifyNow} 作为兜底。
 */

/** 原生接受的检查周期档位（小时）；其它数值会被原生归一到最近的档位。 */
export const UPDATE_NOTIFY_INTERVALS = [6, 12, 24] as const;
export type UpdateNotifyIntervalHours = (typeof UPDATE_NOTIFY_INTERVALS)[number];

/**
 * 通知权限状态（原生归一化后的结果）：
 * - `granted`：可以发通知；
 * - `denied`：Android 13+ 的 POST_NOTIFICATIONS 运行时权限未授予；
 * - `blocked`：系统或渠道层关闭了 ClassUp 的通知；
 * - `unknown`：取不到状态（非原生平台或系统异常）。
 */
export type UpdateNotifyPermission = 'granted' | 'denied' | 'blocked' | 'unknown';

/** 后台检查状态，与原生 `UpdateNotifyScheduler.buildStatus` 的字段一一对应。 */
export interface UpdateNotifyStatus {
  platform: 'android' | 'web';
  /** 后台检查开关（默认开启） */
  enabled: boolean;
  /** 检查周期（小时），只会是 6/12/24 */
  intervalHours: UpdateNotifyIntervalHours;
  /** 下一次检查时间（epoch 毫秒）；关闭或无排程时为 0 */
  nextCheckAt: number;
  /** 下一次检查的本地可读时间，例如「今天 22:00」「明天 09:00」；无排程时为「无」 */
  nextCheckLabel: string;
  /** 最近一次检查时间（epoch 毫秒）；从未检查为 0 */
  lastCheckAt: number;
  /** 最近一次成功检查拿到的版本号；失败或从未成功为空串 */
  lastResultVersion: string;
  /**
   * 最近一次检查失败的简短原因（中文，不含敏感信息）；最近一次成功则为空串。
   * 常见值：「无法解析更新服务器地址」「连接更新服务器超时」「更新接口访问过于频繁」等。
   */
  lastError: string;
  /** 通知权限状态 */
  notifyPermission: UpdateNotifyPermission;
  /** 原生侧记录的当前版本（由 configure 写入，缺失时回退系统 versionName） */
  currentVersion: string;
  /** 最近一次已发通知的版本号；用于说明「同一版本只提醒一次」 */
  lastNotifiedVersion: string;
  /** GitHub 403/429 限流后的退避截止时间（epoch 毫秒）；0 表示未限流 */
  rateLimitedUntil: number;
}

/** `checkNow()` 的结果：后台一次性检查（不抛异常，失败放在 `error` 里）。 */
export interface UpdateNotifyCheckResult {
  /** 是否有严格高于当前版本的 Release */
  hasUpdate: boolean;
  /** Release 版本号（去掉 v 前缀），例如 "1.4.0"；失败时不返回 */
  version?: string;
  /** Markdown 正文转成的纯文本摘要（约 140 字）；失败时不返回 */
  summary?: string;
  /** 失败原因（中文，简短）；成功时不返回 */
  error?: string;
  /** Release 页面地址（https://github.com/...），可用于「前往下载」 */
  htmlUrl?: string;
}

/** 打开系统通知设置页的结果。 */
export interface OpenNotificationSettingsResult {
  opened: boolean;
  /** 未打开成功时的原因：app_details / no_settings_activity / not_allowed / error / unsupported */
  reason?: string;
}

export interface UpdateNotifyPlugin {
  configure(options: {
    currentVersion: string;
    enabled?: boolean;
    intervalHours?: number;
    ignoredVersion?: string;
  }): Promise<Partial<UpdateNotifyStatus>>;
  getStatus(): Promise<Partial<UpdateNotifyStatus>>;
  setEnabled(options: { enabled: boolean }): Promise<Partial<UpdateNotifyStatus>>;
  checkNow(): Promise<Partial<UpdateNotifyCheckResult>>;
  openNotificationSettings(): Promise<Partial<OpenNotificationSettingsResult>>;
  addListener?(
    eventName: 'updateNotificationTapped',
    listenerFunc: (status: Partial<UpdateNotifyStatus>) => void,
  ): Promise<PluginListenerHandle>;
}

export const UpdateNotify = registerPlugin<UpdateNotifyPlugin>('UpdateNotify');

/** 非原生/降级场景的默认状态：明确表达「没有任何后台检查」。 */
export function createDefaultUpdateNotifyStatus(): UpdateNotifyStatus {
  return {
    platform: 'web',
    enabled: false,
    intervalHours: 12,
    nextCheckAt: 0,
    nextCheckLabel: '无',
    lastCheckAt: 0,
    lastResultVersion: '',
    lastError: '',
    notifyPermission: 'unknown',
    currentVersion: '',
    lastNotifiedVersion: '',
    rateLimitedUntil: 0,
  };
}

/** 与原生 `normalizeIntervalHours` 保持一致的归一化：6/12/24 三档。 */
function normalizeIntervalHours(value: unknown): UpdateNotifyIntervalHours {
  if (value === 6 || value === 12 || value === 24) return value;
  if (typeof value === 'number' && Number.isFinite(value) && value > 0) {
    if (value < 9) return 6;
    if (value < 18) return 12;
    return 24;
  }
  return 12;
}

function normalizePermission(value: unknown): UpdateNotifyPermission {
  return value === 'granted' || value === 'denied' || value === 'blocked'
    ? value
    : 'unknown';
}

/** 原生未返回 nextCheckLabel 时的兜底格式，例如「12-20 09:00」。 */
function fallbackNextCheckLabel(nextCheckAt: number): string {
  if (!nextCheckAt) return '无';
  const date = new Date(nextCheckAt);
  if (Number.isNaN(date.getTime())) return '无';
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(
    date.getMinutes(),
  )}`;
}

function toEpochMillis(value: unknown): number {
  return typeof value === 'number' && Number.isFinite(value) && value > 0
    ? Math.trunc(value)
    : 0;
}

function toText(value: unknown): string {
  return typeof value === 'string' ? value.trim() : '';
}

/**
 * 归一化原生返回值：字段缺失、类型异常、旧版原生未实现新方法时都退化成安全默认值，
 * 避免 UI 因 `undefined` 崩溃。
 */
export function normalizeUpdateNotifyStatus(
  raw: Partial<UpdateNotifyStatus> | null | undefined,
): UpdateNotifyStatus {
  const base = createDefaultUpdateNotifyStatus();
  if (!raw || typeof raw !== 'object') return base;

  const enabled = !!raw.enabled;
  const nextCheckAt = toEpochMillis(raw.nextCheckAt);
  return {
    platform: raw.platform === 'android' ? 'android' : 'web',
    enabled,
    intervalHours: normalizeIntervalHours(raw.intervalHours),
    nextCheckAt: enabled ? nextCheckAt : 0,
    nextCheckLabel:
      enabled && typeof raw.nextCheckLabel === 'string' && raw.nextCheckLabel
        ? raw.nextCheckLabel
        : fallbackNextCheckLabel(enabled ? nextCheckAt : 0),
    lastCheckAt: toEpochMillis(raw.lastCheckAt),
    lastResultVersion: toText(raw.lastResultVersion),
    lastError: toText(raw.lastError),
    notifyPermission: normalizePermission(raw.notifyPermission),
    currentVersion: toText(raw.currentVersion),
    lastNotifiedVersion: toText(raw.lastNotifiedVersion),
    rateLimitedUntil: toEpochMillis(raw.rateLimitedUntil),
  };
}

/**
 * 保存当前版本与配置并立即重排下一次后台检查，返回保存后的状态。
 *
 * - `currentVersion` 必填（例如 "1.4.0"），原生用它做版本比较与 User-Agent；
 * - `intervalHours` 只接受 6/12/24，其它值原生会归一；
 * - 只有「从关闭切到开启」或「周期变化」才会把下一次检查重置为「现在 + 周期」，
 *   其余情况保持原定时间（避免用户频繁打开 App 导致后台检查永不触发）。
 *
 * 浏览器/非原生环境不产生原生调用，返回 `platform='web'` 的默认状态，不会 reject。
 */
export async function configureUpdateNotify(options: {
  currentVersion: string;
  enabled?: boolean;
  intervalHours?: number;
  ignoredVersion?: string;
}): Promise<UpdateNotifyStatus> {
  const currentVersion = toText(options?.currentVersion);
  if (!Capacitor.isNativePlatform()) {
    return {
      ...createDefaultUpdateNotifyStatus(),
      currentVersion,
      enabled: !!options?.enabled,
      intervalHours: normalizeIntervalHours(options?.intervalHours),
    };
  }
  if (!currentVersion) {
    // 前端调用错误：不去打扰原生（原生会 reject），直接回默认值并保留 native 平台标记。
    return { ...createDefaultUpdateNotifyStatus(), platform: 'android' };
  }
  const payload: {
    currentVersion: string;
    enabled?: boolean;
    intervalHours?: number;
    ignoredVersion?: string;
  } = {
    currentVersion,
  };
  if (typeof options?.enabled === 'boolean') payload.enabled = options.enabled;
  if (typeof options?.intervalHours === 'number' && Number.isFinite(options.intervalHours)) {
    payload.intervalHours = options.intervalHours;
  }
  if (typeof options?.ignoredVersion === 'string' && options.ignoredVersion.trim()) {
    payload.ignoredVersion = options.ignoredVersion.trim();
  }
  try {
    const raw = await UpdateNotify.configure(payload);
    return normalizeUpdateNotifyStatus({ ...raw, platform: 'android' });
  } catch {
    return { ...createDefaultUpdateNotifyStatus(), platform: 'android', currentVersion };
  }
}

/**
 * 读取后台检查状态（开关、周期、下一次检查时间、最近结果与错误、通知权限）。
 * 非原生或原生调用失败时返回安全的默认值，不会 reject。
 */
export async function getUpdateNotifyStatus(): Promise<UpdateNotifyStatus> {
  if (!Capacitor.isNativePlatform()) return createDefaultUpdateNotifyStatus();
  try {
    const raw = await UpdateNotify.getStatus();
    return normalizeUpdateNotifyStatus({ ...raw, platform: 'android' });
  } catch {
    return { ...createDefaultUpdateNotifyStatus(), platform: 'android' };
  }
}

/**
 * 打开/关闭后台检查，立即生效并返回最新状态。
 * 关闭会取消已排的闹钟；重新打开会立刻排下一次检查。
 */
export async function setUpdateNotifyEnabled(enabled: boolean): Promise<UpdateNotifyStatus> {
  const value = !!enabled;
  if (!Capacitor.isNativePlatform()) {
    return { ...createDefaultUpdateNotifyStatus(), enabled: value };
  }
  try {
    const raw = await UpdateNotify.setEnabled({ enabled: value });
    return normalizeUpdateNotifyStatus({ ...raw, platform: 'android' });
  } catch {
    return { ...createDefaultUpdateNotifyStatus(), platform: 'android', enabled: value };
  }
}

/**
 * 立刻检查一次（后台线程，网络请求在原生侧完成），返回检查结果。
 *
 * 这条路径与定时后台检查共用同一份原生实现：发现新版本时同样会发通知，
 * 且同一版本只通知一次。因此它适合作为「设置 → 应用与更新 → 检查更新」的兜底——
 * 前端 fetch 失败（超时、被限流、CORS 不可用）时仍能拿到版本信息。
 * 失败不 reject，而是返回 `{ hasUpdate: false, error }`。
 */
export async function checkUpdateNotifyNow(): Promise<UpdateNotifyCheckResult> {
  if (!Capacitor.isNativePlatform()) {
    return { hasUpdate: false, error: '当前环境不支持后台检查更新' };
  }
  try {
    const raw = await UpdateNotify.checkNow();
    const result: UpdateNotifyCheckResult = { hasUpdate: !!raw?.hasUpdate };
    const version = toText(raw?.version);
    if (version) result.version = version;
    const summary = toText(raw?.summary);
    if (summary) result.summary = summary;
    const error = toText(raw?.error);
    if (error) result.error = error;
    const htmlUrl = toText(raw?.htmlUrl);
    if (/^https:\/\/github\.com\/\S+$/i.test(htmlUrl)) result.htmlUrl = htmlUrl;
    return result;
  } catch {
    return { hasUpdate: false, error: '检查更新失败' };
  }
}

/**
 * 打开系统的「应用通知」设置页，便于用户在权限被关闭后自助开启。
 * 非原生平台返回 `{ opened: false, reason: 'unsupported' }`，不会 reject。
 */
export async function openNotificationSettings(): Promise<OpenNotificationSettingsResult> {
  if (!Capacitor.isNativePlatform()) {
    return { opened: false, reason: 'unsupported' };
  }
  try {
    const raw = await UpdateNotify.openNotificationSettings();
    const result: OpenNotificationSettingsResult = { opened: !!raw?.opened };
    if (typeof raw?.reason === 'string' && raw.reason) result.reason = raw.reason;
    return result;
  } catch {
    return { opened: false, reason: 'error' };
  }
}

/** 监听 App 在前台时用户点击「新版本通知」的事件（来自 MainActivity.onNewIntent）。 */
export async function addUpdateNotificationTapListener(
  listener: (status: UpdateNotifyStatus) => void,
): Promise<(() => void) | null> {
  if (!Capacitor.isNativePlatform() || typeof UpdateNotify.addListener !== 'function') {
    return null;
  }
  try {
    const handle = await UpdateNotify.addListener('updateNotificationTapped', (raw) => {
      listener(normalizeUpdateNotifyStatus({ ...raw, platform: 'android' }));
    });
    return () => {
      void handle.remove();
    };
  } catch {
    return null;
  }
}
