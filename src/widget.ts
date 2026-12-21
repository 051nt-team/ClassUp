import { Capacitor, registerPlugin } from '@capacitor/core';
import { isAndroidPlatform } from './platform';

/** 原生实际生效的刷新精度：exact = 精确闹钟，inexact = 低功耗非精确闹钟 */
export type WidgetPrecisionMode = 'exact' | 'inexact';
/** 最近一次排程使用的闹钟类型：none 表示当前没有待触发的刷新（例如未添加小组件） */
export type WidgetScheduledMode = 'exact' | 'inexact' | 'none';

/**
 * 小组件后台刷新状态（Android 原生返回，JS 侧做字段归一化）。
 *
 * - `highPrecision`：用户保存的高精度开关（默认 false，低功耗）；
 * - `exactAlarmAllowed` / `canScheduleExactAlarms`：系统是否允许精确闹钟
 *   （Android 12+ 需要 SCHEDULE_EXACT_ALARM 特殊权限；Android 11 及以下恒为 true）；
 * - `highPrecisionActive`：开关已开且系统允许精确闹钟（真正按高精度运行）；
 * - `needsExactAlarmPermission`：开关已开但缺少精确闹钟权限，已自动降级为低功耗；
 * - `effectivePrecision`：当前实际生效的精度；
 * - `scheduledMode` / `nextRefreshAt` / `nextRefreshLabel`：下一次后台刷新的排程；
 * - `lastRefreshAt`：最近一次小组件重算/重绘的时间（0 表示从未刷新）。
 */
export interface WidgetRefreshStatus {
  platform: 'android' | 'web';
  highPrecision: boolean;
  exactAlarmAllowed: boolean;
  canScheduleExactAlarms: boolean;
  highPrecisionActive: boolean;
  needsExactAlarmPermission: boolean;
  effectivePrecision: WidgetPrecisionMode;
  scheduledMode: WidgetScheduledMode;
  /** 下一次计划刷新时间（epoch 毫秒）；没有小组件或未排程时为 0 */
  nextRefreshAt: number;
  /** 下一次刷新的本地可读时间，例如“今天 10:15”“明天 00:01”；无排程时为“无” */
  nextRefreshLabel: string;
  /** 最近一次小组件刷新时间（epoch 毫秒）；从未刷新为 0 */
  lastRefreshAt: number;
  widgetCount: number;
}

export interface OpenExactAlarmSettingsResult {
  /**
   * 是否成功打开系统“闹钟和提醒”设置页。
   * Android 11 及以下无需精确闹钟权限，没有设置页可打开；JS 封装会把
   * `reason='not_required'` 归一化为 `opened=true`（目标已满足），避免 UI 误报失败。
   */
  opened: boolean;
  /** 打开设置前系统是否已经允许精确闹钟 */
  exactAlarmAllowed: boolean;
  /** 是否仍需要用户授予精确闹钟权限（false 表示无需处理） */
  needsExactAlarmPermission: boolean;
  /** 未打开/无需打开时的原因：not_required / unsupported / no_settings_activity / error */
  reason?: string;
}

export interface ScheduleWidgetPlugin {
  updateSchedule(options: { payload: string; progress: number }): Promise<void>;
  clearSchedule(): Promise<void>;
  requestPinWidget(): Promise<{ supported: boolean; requested: boolean; homeOpened?: boolean }>;
  setWidgetPrecision(options: {
    highPrecision: boolean;
  }): Promise<Partial<WidgetRefreshStatus>>;
  getWidgetRefreshStatus(): Promise<Partial<WidgetRefreshStatus>>;
  openExactAlarmSettings(): Promise<Partial<OpenExactAlarmSettingsResult>>;
}

export const ScheduleWidget = registerPlugin<ScheduleWidgetPlugin>('ScheduleWidget');

export interface PinWidgetResult {
  supported: boolean;
  requested: boolean;
  /** 是否已将桌面置前（部分 vivo 桌面需要用户手动确认） */
  homeOpened?: boolean;
}

/** 浏览器/非安卓环境的默认状态；不含任何原生调度能力 */
export function createDefaultWidgetRefreshStatus(): WidgetRefreshStatus {
  return {
    platform: 'web',
    highPrecision: false,
    exactAlarmAllowed: false,
    canScheduleExactAlarms: false,
    highPrecisionActive: false,
    needsExactAlarmPermission: false,
    effectivePrecision: 'inexact',
    scheduledMode: 'none',
    nextRefreshAt: 0,
    nextRefreshLabel: '无',
    lastRefreshAt: 0,
    widgetCount: 0,
  };
}

function normalizeScheduledMode(value: unknown): WidgetScheduledMode {
  if (value === 'exact' || value === 'inexact' || value === 'none') return value;
  return 'none';
}

/** 原生未返回 nextRefreshLabel 时的兜底格式（旧版原生/字段缺失），例如“12-14 10:15”。 */
function fallbackRefreshLabel(epochMillis: number): string {
  if (!epochMillis) return '无';
  const date = new Date(epochMillis);
  if (Number.isNaN(date.getTime())) return '无';
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

/**
 * 归一化原生返回值：原生字段缺失/类型异常/旧版原生未实现新方法时，
 * 都退化为安全的低功耗默认值，避免 UI 因 undefined 崩溃。
 */
export function normalizeWidgetRefreshStatus(
  raw: Partial<WidgetRefreshStatus> | null | undefined,
): WidgetRefreshStatus {
  const base = createDefaultWidgetRefreshStatus();
  if (!raw || typeof raw !== 'object') return base;

  const highPrecision = !!raw.highPrecision;
  const exactAlarmAllowed = !!(raw.exactAlarmAllowed ?? raw.canScheduleExactAlarms);
  const nextRefreshAt =
    typeof raw.nextRefreshAt === 'number' && Number.isFinite(raw.nextRefreshAt) && raw.nextRefreshAt > 0
      ? raw.nextRefreshAt
      : 0;
  const lastRefreshAt =
    typeof raw.lastRefreshAt === 'number' && Number.isFinite(raw.lastRefreshAt) && raw.lastRefreshAt > 0
      ? raw.lastRefreshAt
      : 0;
  const widgetCount =
    typeof raw.widgetCount === 'number' && Number.isFinite(raw.widgetCount)
      ? Math.max(0, Math.trunc(raw.widgetCount))
      : 0;
  const scheduledMode = normalizeScheduledMode(raw.scheduledMode);
  const effectivePrecision: WidgetPrecisionMode =
    raw.effectivePrecision === 'exact' || raw.effectivePrecision === 'inexact'
      ? raw.effectivePrecision
      : highPrecision && exactAlarmAllowed
        ? 'exact'
        : 'inexact';

  return {
    platform: raw.platform === 'android' ? 'android' : 'web',
    highPrecision,
    exactAlarmAllowed,
    canScheduleExactAlarms: exactAlarmAllowed,
    highPrecisionActive: raw.highPrecisionActive ?? (highPrecision && exactAlarmAllowed),
    needsExactAlarmPermission: raw.needsExactAlarmPermission ?? (highPrecision && !exactAlarmAllowed),
    effectivePrecision,
    scheduledMode,
    nextRefreshAt,
    nextRefreshLabel:
      typeof raw.nextRefreshLabel === 'string' && raw.nextRefreshLabel
        ? raw.nextRefreshLabel
        : fallbackRefreshLabel(nextRefreshAt),
    lastRefreshAt,
    widgetCount,
  };
}

/**
 * 仅在 Android/iOS 原生端写入小组件数据；浏览器预览直接跳过。
 *
 * `payload` 由 `buildWidgetData` 生成，包含旧摘要字段 + 原生重算所需的
 * `date`（YYYY-MM-DD）与 `todayCourses`（今天全部课程原始起止分钟）。
 * Android 写入后按用户设置安排后台刷新；iOS 写入 App Group 并请求 WidgetKit 重载，
 * 后续刷新频率由系统调度。
 */
export async function pushScheduleWidget(
  payload: unknown,
  progress: number,
): Promise<void> {
  const platform = Capacitor.getPlatform();
  if (platform !== 'android' && platform !== 'ios') return;
  await ScheduleWidget.updateSchedule({
    payload: JSON.stringify(payload),
    progress: Math.max(0, Math.min(100, Math.round(progress))),
  });
}

/**
 * 请求系统把小组件固定到桌面（Android 8.0+ 且桌面支持时）。
 * 调用前应确保已通过 pushScheduleWidget 写入最新数据。
 */
export async function requestPinScheduleWidget(): Promise<PinWidgetResult> {
  if (!isAndroidPlatform()) {
    return { supported: false, requested: false };
  }
  try {
    const result = await ScheduleWidget.requestPinWidget();
    return {
      supported: !!result?.supported,
      requested: !!result?.requested,
      ...(result?.homeOpened ? { homeOpened: true } : {}),
    };
  } catch {
    return { supported: false, requested: false };
  }
}

/**
 * 读取小组件后台刷新状态（当前开关、是否允许精确闹钟、实际精度、下一次刷新时间等）。
 * 浏览器/非安卓环境或原生调用失败时返回安全的默认值，不会 reject。
 */
export async function getWidgetRefreshStatus(): Promise<WidgetRefreshStatus> {
  if (!isAndroidPlatform()) return createDefaultWidgetRefreshStatus();
  try {
    const raw = await ScheduleWidget.getWidgetRefreshStatus();
    return normalizeWidgetRefreshStatus({ ...raw, platform: 'android' });
  } catch {
    return { ...createDefaultWidgetRefreshStatus(), platform: 'android' };
  }
}

/**
 * 保存“高精度刷新”开关并立即重排下一次后台刷新，返回保存后的真实状态。
 *
 * - 默认关闭（低功耗）：只在课程开始/结束边界与每日零点附近刷新，系统可延迟几分钟；
 * - 开启后使用精确闹钟，并在进行中课程期间每分钟刷新进度；
 * - 若系统未授予“闹钟和提醒”（精确闹钟）权限，原生会自动降级为低功耗，
 *   返回状态里 `highPrecision=true`、`exactAlarmAllowed=false`、`effectivePrecision='inexact'`、
 *   `needsExactAlarmPermission=true`；开关会保留，待用户授权后自动生效。
 *
 * 浏览器/非安卓环境不产生原生调用，返回 `platform='web'` 的默认状态。
 */
export async function setWidgetPrecision(
  highPrecision: boolean,
): Promise<WidgetRefreshStatus> {
  const enabled = !!highPrecision;
  if (!isAndroidPlatform()) {
    return { ...createDefaultWidgetRefreshStatus(), highPrecision: enabled };
  }
  try {
    const raw = await ScheduleWidget.setWidgetPrecision({ highPrecision: enabled });
    return normalizeWidgetRefreshStatus({ ...raw, platform: 'android' });
  } catch {
    return normalizeWidgetRefreshStatus({ platform: 'android', highPrecision: enabled });
  }
}

/**
 * 打开系统“闹钟和提醒”（精确闹钟）设置页。
 * Android 12+ 可用；Android 11 及以下无需该权限，返回 `opened=false, reason='not_required'`。
 * 用户从设置页返回后，App 的可见性/课表同步会触发重排；也可主动调用
 * `getWidgetRefreshStatus()` 刷新 UI 状态。
 */
export async function openExactAlarmSettings(): Promise<OpenExactAlarmSettingsResult> {
  const unsupported: OpenExactAlarmSettingsResult = {
    opened: false,
    exactAlarmAllowed: false,
    needsExactAlarmPermission: false,
    reason: 'unsupported',
  };
  if (!isAndroidPlatform()) return unsupported;
  try {
    const raw = await ScheduleWidget.openExactAlarmSettings();
    const exactAlarmAllowed = !!raw?.exactAlarmAllowed;
    const result: OpenExactAlarmSettingsResult = {
      // Android 11 及以下无需精确闹钟权限：没有设置页可打开，但用户目标已满足，
      // 归一化为 opened=true 并保留 reason='not_required'，避免 UI 误报“打开设置失败”。
      opened: !!raw?.opened || raw?.reason === 'not_required',
      exactAlarmAllowed,
      needsExactAlarmPermission: raw?.needsExactAlarmPermission ?? !exactAlarmAllowed,
    };
    if (typeof raw?.reason === 'string' && raw.reason) result.reason = raw.reason;
    return result;
  } catch {
    return {
      opened: false,
      exactAlarmAllowed: false,
      needsExactAlarmPermission: false,
      reason: 'error',
    };
  }
}
