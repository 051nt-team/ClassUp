import { Capacitor, registerPlugin } from '@capacitor/core';
import type { ReminderRepeat } from './types';

/**
 * 悬浮提醒 / 「灵动岛」胶囊的 TS 封装。
 *
 * 原生侧（Android）由三个类实现：
 * - `OverlayPlugin`：本文件对应的 Capacitor 插件（授权、开关、数据同步、状态）；
 * - `OverlayService`：前台服务，承载悬浮卡片与胶囊窗口，负责分钟 tick；
 * - `OverlayScheduler`：AlarmManager 排程 + 纯时间模型（当前课程/下一节课/剩余分钟）。
 *
 * 设计约定：
 * - **浏览器/非原生平台全部安全降级**：所有导出函数都不会 throw，返回默认值（`supported: false`）；
 * - **`getStatus()` 是唯一可信来源**：悬浮窗权限随时可能被撤销，前端不要在本地缓存权限状态；
 * - **首次询问只弹一次**：由前端读 `prompted` 决定是否弹层，弹过之后调用 `markHudPrompted()`。
 */

/** 原生 HUD 状态（`getStatus` / 所有 setter 的返回值）。 */
export interface HudStatus {
  platform: 'android' | 'web';
  /** 本机是否具备自定义悬浮能力（Android 8.0+ 才有 TYPE_APPLICATION_OVERLAY）。与权限无关。 */
  supported: boolean;
  /** 是否已获得「显示在其他应用的上层」（悬浮窗）权限。 */
  overlayAllowed: boolean;
  /**
   * 灵动岛呈现方式：
   * - `system`（默认）：系统实时胶囊（Android 16+ Live Updates / 厂商流体云等），不绘制悬浮窗；
   * - `custom`：自定义顶部悬浮胶囊（需要悬浮窗权限，兼容旧系统）。
   */
  islandMode: 'system' | 'custom';
  /** 灵动岛开关是否保存为开启（即使没权限，用户的选择也会被保存）。 */
  islandEnabled: boolean;
  /** 悬浮提醒开关是否保存为开启。 */
  reminderEnabled: boolean;
  /** 是否已经弹过首次询问（保证「首次询问只弹一次」）。 */
  prompted: boolean;
  /** 开关已打开但缺少悬浮权限：前端应引导用户去授权，而不是报错。 */
  needsOverlayPermission: boolean;
  /** 课前提前量（分钟）：胶囊出现时间与原生课前提醒共用，0–60。 */
  leadMinutes: number;
  /** 前台服务当前是否在运行。 */
  serviceRunning: boolean;
  /** 胶囊当前是否真正显示在屏幕上（服务异步刷新，可能略滞后于一帧）。 */
  islandVisible: boolean;
  /** 下一次原生唤醒时间（epoch 毫秒）；0 表示未排程（开关关闭或无权限）。 */
  nextTriggerAt: number;
  /** 下一次唤醒的本地可读时间，例如「今天 09:50」「明天 00:01」；无排程时为「无」。 */
  nextTriggerLabel: string;
  /** 最近一次课表同步时间（epoch 毫秒）；0 表示从未同步。 */
  lastSyncAt: number;
  /** 最近一次原生失败原因（空串表示无）：例如 `foreground_start_failed`、`no_overlay_permission`。 */
  lastError: string;
  /** Android 16+ 且系统支持时，常驻通知会 best-effort 显示课程进度（Notification.ProgressStyle）。 */
  liveUpdateSupported: boolean;
  /** 系统是否允许本应用发布「推广型常驻通知」（实时更新/Live Updates）；可在系统设置中开启。 */
  promotedAllowed: boolean;
  /** 系统实时胶囊当前是否处于活跃显示窗口（上课期间或课前提前量内）。 */
  liveUpdateActive: boolean;
}

/** 打开「显示在其他应用的上层」设置页的结果。 */
export interface OverlayPermissionResult {
  /** 是否成功打开了某个系统设置页。 */
  opened: boolean;
  /** 跳转前系统是否已经允许悬浮（`true` 时不会跳转，`reason='already_allowed'`）。 */
  overlayAllowed: boolean;
  /** 未打开时的原因：already_allowed / unsupported / app_details / no_settings_activity / error。 */
  reason?: string;
}

/** `syncHudSchedule` 的课程项（时长以「当天分钟数」为准，是原生唯一可信的时间来源）。 */
export interface HudCourse {
  /** 课程名；缺省时原生显示「未命名课程」。 */
  name: string;
  /** 教室；缺省时原生显示「教室待定」。 */
  room?: string;
  /** 当天开始分钟数（0–1440）。 */
  startMinutes: number;
  /** 当天结束分钟数（0–1440，必须 ≥ startMinutes）。 */
  endMinutes: number;
  /** 展示用开始时间，例如 `08:00`；缺省时原生按 startMinutes 格式化。 */
  startTime?: string;
  /** 展示用结束时间，例如 `09:45`；缺省时原生按 endMinutes 格式化。 */
  endTime?: string;
}

/** `syncHudSchedule` 的入参。 */
export interface HudSchedulePayload {
  /** 本地日期 `YYYY-MM-DD`。与设备当前日期不一致时原生只显示「课表待更新」。 */
  date: string;
  /** 今天全部课程（含已结束的课），原生按当前时间自行判断进行中/下一节。 */
  courses: HudCourse[];
  /** 可选的课前提前量（分钟，0–60）；不传则沿用上次的值（默认 10）。 */
  leadMinutes?: number;
}

/** `showHudReminder` 的返回值。 */
export interface HudReminderResult {
  /** 原生是否已把卡片加入播放队列。 */
  shown: boolean;
  /** 缺少悬浮权限：前端应引导授权。 */
  needsOverlayPermission: boolean;
  /** `shown=false` 时的原因：no_overlay_permission / unsupported。 */
  reason?: string;
}

/** `syncReminderCapsules` 的入参项：自定义时间提醒的最小信息（由前端本地列表映射）。 */
export interface HudReminderCapsuleEntry {
  /** 提醒本地 id，用于原生去重/覆盖排程。 */
  id: string;
  /** 提醒标题（原生胶囊/悬浮卡片展示用）。 */
  title: string;
  /** 本地时间，格式 `YYYY-MM-DDTHH:mm`（与提醒列表一致）。 */
  datetime: string;
  /** 重复规则：none / daily / weekly。 */
  repeat: ReminderRepeat;
}

/** `syncReminderCapsules` 的返回值。 */
export interface HudReminderCapsuleSyncResult {
  /** 原生已排程的时间提醒数量。 */
  scheduled: number;
  /** 下一次提醒胶囊触发时间（epoch 毫秒）；0 表示没有可排程的提醒。 */
  nextTriggerAt: number;
}

/** `testCapsule` 的返回值（已归一化）。 */
export interface HudCapsuleTestResult {
  /** 是否已发出示例胶囊/悬浮卡片。 */
  shown: boolean;
  /** 实际生效的胶囊样式。 */
  mode: 'system' | 'custom';
  /** 缺少悬浮窗权限（自定义悬浮胶囊需要）；前端应引导授权后重试。 */
  needsOverlayPermission: boolean;
  /**
   * `shown=false` 或降级时原生给出的原因，例如：
   * unsupported / notifications_disabled / promoted_not_allowed / no_overlay_permission / error。
   */
  reason?: string;
  /** 系统是否允许本应用发布「实时更新」（系统胶囊需要）。 */
  promotedAllowed: boolean;
  /** 当前系统是否支持系统实时胶囊（Android 16+ 或厂商适配）。 */
  liveUpdateSupported: boolean;
  /** 系统通知权限是否已开启。 */
  notificationsEnabled: boolean;
}

export interface OverlayPlugin {
  getStatus(): Promise<Partial<HudStatus>>;
  requestOverlayPermission(): Promise<Partial<OverlayPermissionResult>>;
  setIslandEnabled(options: { enabled: boolean }): Promise<Partial<HudStatus>>;
  setIslandMode(options: { mode: 'system' | 'custom' }): Promise<Partial<HudStatus>>;
  setReminderEnabled(options: { enabled: boolean }): Promise<Partial<HudStatus>>;
  markPrompted(): Promise<Partial<HudStatus>>;
  openLiveUpdateSettings(): Promise<{ opened?: boolean; reason?: string }>;
  syncSchedule(options: {
    date?: string;
    courses?: HudCourse[];
    payload?: string;
    leadMinutes?: number;
  }): Promise<Partial<HudStatus>>;
  showHudReminder(options: {
    title: string;
    body?: string;
  }): Promise<Partial<HudReminderResult>>;
  syncReminderCapsules(options: {
    reminders: HudReminderCapsuleEntry[];
  }): Promise<Partial<HudReminderCapsuleSyncResult>>;
  testCapsule(options?: { mode?: 'system' | 'custom' }): Promise<Partial<HudCapsuleTestResult>>;
}

export const Hud = registerPlugin<OverlayPlugin>('Overlay');

/** 浏览器/非安卓环境的默认状态：全部关闭、无任何原生能力。 */
export function createDefaultHudStatus(): HudStatus {
  return {
    platform: 'web',
    supported: false,
    overlayAllowed: false,
    islandMode: 'system',
    islandEnabled: false,
    reminderEnabled: false,
    prompted: false,
    needsOverlayPermission: false,
    leadMinutes: 10,
    serviceRunning: false,
    islandVisible: false,
    nextTriggerAt: 0,
    nextTriggerLabel: '无',
    lastSyncAt: 0,
    lastError: '',
    liveUpdateSupported: false,
    promotedAllowed: false,
    liveUpdateActive: false,
  };
}

function toBoolean(value: unknown, fallback = false): boolean {
  return typeof value === 'boolean' ? value : fallback;
}

function toEpoch(value: unknown): number {
  return typeof value === 'number' && Number.isFinite(value) && value > 0 ? value : 0;
}

function toLeadMinutes(value: unknown, fallback = 10): number {
  if (typeof value !== 'number' || !Number.isFinite(value)) return fallback;
  return Math.max(0, Math.min(60, Math.round(value)));
}

/**
 * 归一化原生返回值：字段缺失/类型异常/旧版原生未实现新方法时都退化为安全默认值，
 * 避免 UI 因 `undefined` 崩溃。`platform` 由调用方决定（原生调用成功时强制 `'android'`）。
 */
export function normalizeHudStatus(
  raw: Partial<HudStatus> | null | undefined,
  platform: 'android' | 'web' = 'web',
): HudStatus {
  const base = createDefaultHudStatus();
  if (!raw || typeof raw !== 'object') {
    return { ...base, platform };
  }
  const islandMode: 'system' | 'custom' = raw.islandMode === 'custom' ? 'custom' : 'system';
  const islandEnabled = toBoolean(raw.islandEnabled);
  const reminderEnabled = toBoolean(raw.reminderEnabled);
  const overlayAllowed = toBoolean(raw.overlayAllowed);
  return {
    platform: raw.platform === 'android' || raw.platform === 'web' ? raw.platform : platform,
    supported: toBoolean(raw.supported),
    overlayAllowed,
    islandMode,
    islandEnabled,
    reminderEnabled,
    prompted: toBoolean(raw.prompted),
    needsOverlayPermission:
      typeof raw.needsOverlayPermission === 'boolean'
        ? raw.needsOverlayPermission
        : ((islandEnabled && islandMode === 'custom') || reminderEnabled) && !overlayAllowed,
    leadMinutes: toLeadMinutes(raw.leadMinutes, base.leadMinutes),
    serviceRunning: toBoolean(raw.serviceRunning),
    islandVisible: toBoolean(raw.islandVisible),
    nextTriggerAt: toEpoch(raw.nextTriggerAt),
    nextTriggerLabel:
      typeof raw.nextTriggerLabel === 'string' && raw.nextTriggerLabel
        ? raw.nextTriggerLabel
        : '无',
    lastSyncAt: toEpoch(raw.lastSyncAt),
    lastError: typeof raw.lastError === 'string' ? raw.lastError : '',
    liveUpdateSupported: toBoolean(raw.liveUpdateSupported),
    promotedAllowed: toBoolean(raw.promotedAllowed),
    liveUpdateActive: toBoolean(raw.liveUpdateActive),
  };
}

/**
 * 是否应该在本次启动时弹「首次询问」（用户在弹层里选择启用/暂不启用）。
 *
 * 只负责语义判断，具体文案与弹层样式由 UI 决定：
 * `supported && !prompted` 为真时才问，且用户点过任一选项后调用 `markHudPrompted()`，
 * 之后本函数恒为 `false`（原生保存了 `prompted`）。
 */
export function shouldPromptHud(status: HudStatus): boolean {
  return status.supported && !status.prompted;
}

/**
 * 读取 HUD 状态。浏览器/非原生环境或原生调用失败时返回安全默认值，不会 reject。
 */
export async function getHudStatus(): Promise<HudStatus> {
  if (!Capacitor.isNativePlatform()) return createDefaultHudStatus();
  try {
    const raw = await Hud.getStatus();
    return normalizeHudStatus({ ...raw, platform: 'android' }, 'android');
  } catch {
    return { ...createDefaultHudStatus(), platform: 'android' };
  }
}

/**
 * 打开系统「显示在其他应用的上层」设置页。
 *
 * 悬浮窗权限不是运行时权限，没有回调：用户从设置页返回后，前端应重新调用
 * `getHudStatus()` 判断 `overlayAllowed`；如果此时开关已经打开，原生的 `getStatus`
 * 会自动把服务拉起来（用户不需要再点一次开关）。
 */
export async function requestOverlayPermission(): Promise<OverlayPermissionResult> {
  const unsupported: OverlayPermissionResult = {
    opened: false,
    overlayAllowed: false,
    reason: 'unsupported',
  };
  if (!Capacitor.isNativePlatform()) return unsupported;
  try {
    const raw = await Hud.requestOverlayPermission();
    const result: OverlayPermissionResult = {
      opened: toBoolean(raw?.opened),
      overlayAllowed: toBoolean(raw?.overlayAllowed),
    };
    if (typeof raw?.reason === 'string' && raw.reason) result.reason = raw.reason;
    return result;
  } catch {
    return { opened: false, overlayAllowed: false, reason: 'error' };
  }
}

/**
 * 保存「灵动岛」开关并立即生效，返回保存后的真实状态。
 *
 * 开启时若没有悬浮权限：原生仍会保存开关（尊重用户意图），但不会显示任何窗口，
 * 返回状态里 `needsOverlayPermission=true`、`overlayAllowed=false`——
 * 前端据此提示「需要先授予悬浮窗权限」并调用 `requestOverlayPermission()`。
 */
export async function setIslandEnabled(enabled: boolean): Promise<HudStatus> {
  const value = !!enabled;
  if (!Capacitor.isNativePlatform()) {
    return { ...createDefaultHudStatus(), islandEnabled: value };
  }
  try {
    const raw = await Hud.setIslandEnabled({ enabled: value });
    return normalizeHudStatus({ ...raw, platform: 'android' }, 'android');
  } catch {
    return normalizeHudStatus({ platform: 'android', islandEnabled: value }, 'android');
  }
}

/**
 * 切换灵动岛呈现方式：`system`（系统实时胶囊，默认）或 `custom`（自定义悬浮胶囊）。
 * 只保存模式，不改变总开关；原生会按新模式决定是否需要悬浮窗权限并重启/停止服务。
 */
export async function setHudIslandMode(mode: 'system' | 'custom'): Promise<HudStatus> {
  const value: 'system' | 'custom' = mode === 'custom' ? 'custom' : 'system';
  if (!Capacitor.isNativePlatform()) {
    return { ...createDefaultHudStatus(), islandMode: value };
  }
  try {
    const raw = await Hud.setIslandMode({ mode: value });
    return normalizeHudStatus({ ...raw, platform: 'android' }, 'android');
  } catch {
    return normalizeHudStatus({ platform: 'android', islandMode: value }, 'android');
  }
}

/**
 * 打开系统「实时更新 / Live updates」授权页（Android 16+）。
 * 旧系统或打不开时返回 `{ opened:false }`，不抛错。
 */
export async function openHudLiveUpdateSettings(): Promise<{
  opened: boolean;
  reason?: string;
}> {
  if (!Capacitor.isNativePlatform()) {
    return { opened: false, reason: 'unsupported' };
  }
  try {
    const raw = await Hud.openLiveUpdateSettings();
    const result: { opened: boolean; reason?: string } = {
      opened: toBoolean(raw?.opened),
    };
    if (typeof raw?.reason === 'string' && raw.reason) result.reason = raw.reason;
    return result;
  } catch {
    return { opened: false, reason: 'error' };
  }
}

/**
 * 保存「悬浮提醒」开关并立即生效，返回保存后的真实状态。
 *
 * 这个开关同时控制：课前 N 分钟的原生悬浮卡片、以及前端通过 `showHudReminder`
 * 显式弹出的自定义时间提醒。
 */
export async function setReminderEnabled(enabled: boolean): Promise<HudStatus> {
  const value = !!enabled;
  if (!Capacitor.isNativePlatform()) {
    return { ...createDefaultHudStatus(), reminderEnabled: value };
  }
  try {
    const raw = await Hud.setReminderEnabled({ enabled: value });
    return normalizeHudStatus({ ...raw, platform: 'android' }, 'android');
  } catch {
    return normalizeHudStatus({ platform: 'android', reminderEnabled: value }, 'android');
  }
}

/**
 * 记录「首次询问已经弹过」，使首次询问只出现一次。
 * 建议在用户点了弹层里的任意按钮（启用或暂不启用）之后调用。
 */
export async function markHudPrompted(): Promise<HudStatus> {
  if (!Capacitor.isNativePlatform()) {
    return { ...createDefaultHudStatus(), prompted: true };
  }
  try {
    const raw = await Hud.markPrompted();
    return normalizeHudStatus({ ...raw, platform: 'android' }, 'android');
  } catch {
    return normalizeHudStatus({ platform: 'android', prompted: true }, 'android');
  }
}

/**
 * 同步今日课表（原生渲染所需的最小数据）。
 *
 * 写入后原生会立即重算并刷新胶囊/通知，并按当前时间重排下一次唤醒。
 * 日期与设备当前日期不一致时，原生只显示「课表待更新」，不会展示过期课程。
 *
 * 建议在以下时机调用：应用启动后、课表/分组/周次变化后、跨日（前台恢复时）。
 * 浏览器环境直接返回默认状态（不产生任何原生调用）。
 */
export async function syncHudSchedule(payload: HudSchedulePayload): Promise<HudStatus> {
  if (!Capacitor.isNativePlatform()) return createDefaultHudStatus();
  const courses = Array.isArray(payload?.courses) ? payload.courses : [];
  try {
    const raw = await Hud.syncSchedule({
      date: typeof payload?.date === 'string' ? payload.date : '',
      courses,
      ...(typeof payload?.leadMinutes === 'number' ? { leadMinutes: payload.leadMinutes } : {}),
    });
    return normalizeHudStatus({ ...raw, platform: 'android' }, 'android');
  } catch {
    return { ...createDefaultHudStatus(), platform: 'android' };
  }
}

/**
 * 让原生立刻弹一张悬浮提醒卡片（自定义时间提醒到点、课前提醒的 JS 侧触发）。
 *
 * - 卡片显示标题 + 副标题，带「知道了」「打开 App」按钮，可拖动，约 12 秒自动消失；
 * - 同一时间只显示一条，其余排队依次播放；
 * - 没有悬浮权限时返回 `{ shown: false, needsOverlayPermission: true }`，不会抛错。
 */
export async function showHudReminder(options: {
  title: string;
  body?: string;
}): Promise<HudReminderResult> {
  const title = typeof options?.title === 'string' ? options.title.trim() : '';
  const unsupported: HudReminderResult = {
    shown: false,
    needsOverlayPermission: false,
    reason: 'unsupported',
  };
  if (!title) {
    return { shown: false, needsOverlayPermission: false, reason: 'no_title' };
  }
  if (!Capacitor.isNativePlatform()) return unsupported;
  try {
    const raw = await Hud.showHudReminder({
      title,
      body: typeof options?.body === 'string' ? options.body : '',
    });
    const result: HudReminderResult = {
      shown: toBoolean(raw?.shown),
      needsOverlayPermission: toBoolean(raw?.needsOverlayPermission),
    };
    if (typeof raw?.reason === 'string' && raw.reason) result.reason = raw.reason;
    return result;
  } catch {
    return { shown: false, needsOverlayPermission: false, reason: 'error' };
  }
}

function toCount(value: unknown): number {
  return typeof value === 'number' && Number.isFinite(value) && value > 0
    ? Math.floor(value)
    : 0;
}

/**
 * 把自定义时间提醒列表同步给原生：到点时仍由系统通知提醒，同时若已开启胶囊/悬浮提醒，
 * 原生会在系统胶囊或悬浮卡片中一并展示。
 *
 * - 浏览器/非原生环境直接返回 `{ scheduled: 0, nextTriggerAt: 0 }`；
 * - 传空数组表示清空原生已排程的提醒（删除最后一条提醒时使用）；
 * - 原生调用失败或旧版原生未实现该方法时返回默认值，**不会 throw**。
 */
export async function syncHudReminderCapsules(
  reminders: HudReminderCapsuleEntry[],
): Promise<HudReminderCapsuleSyncResult> {
  const empty: HudReminderCapsuleSyncResult = { scheduled: 0, nextTriggerAt: 0 };
  if (!Capacitor.isNativePlatform()) return empty;
  const entries: HudReminderCapsuleEntry[] = (Array.isArray(reminders) ? reminders : [])
    .filter((item): item is HudReminderCapsuleEntry => !!item && typeof item.id === 'string' && !!item.id)
    .map((item) => ({
      id: item.id,
      title: typeof item.title === 'string' ? item.title : '',
      datetime: typeof item.datetime === 'string' ? item.datetime : '',
      repeat: item.repeat === 'daily' || item.repeat === 'weekly' ? item.repeat : 'none',
    }));
  try {
    const raw = await Hud.syncReminderCapsules({ reminders: entries });
    return {
      scheduled: toCount(raw?.scheduled),
      nextTriggerAt: toEpoch(raw?.nextTriggerAt),
    };
  } catch {
    return empty;
  }
}

/**
 * 让原生立即发一条示例提醒，用于验证当前胶囊样式是否生效。
 *
 * - `system`：系统实时胶囊/常驻通知，约 15 秒后消失；
 * - `custom`：自定义悬浮胶囊，约 12 秒后消失；
 * - 浏览器/非原生环境返回 `{ shown: false, reason: 'unsupported' }`；
 * - 原生调用失败或旧版原生未实现该方法时返回 `reason: 'error'`，**不会 throw**。
 */
export async function testHudCapsule(
  mode: 'system' | 'custom' = 'system',
): Promise<HudCapsuleTestResult> {
  const requestedMode: 'system' | 'custom' = mode === 'custom' ? 'custom' : 'system';
  const unsupported: HudCapsuleTestResult = {
    shown: false,
    mode: requestedMode,
    needsOverlayPermission: false,
    reason: 'unsupported',
    promotedAllowed: false,
    liveUpdateSupported: false,
    notificationsEnabled: false,
  };
  if (!Capacitor.isNativePlatform()) return unsupported;
  try {
    const raw = await Hud.testCapsule({ mode: requestedMode });
    const rawMode = raw?.mode;
    const result: HudCapsuleTestResult = {
      shown: toBoolean(raw?.shown),
      mode: rawMode === 'custom' || rawMode === 'system' ? rawMode : requestedMode,
      needsOverlayPermission: toBoolean(raw?.needsOverlayPermission),
      promotedAllowed: toBoolean(raw?.promotedAllowed),
      liveUpdateSupported: toBoolean(raw?.liveUpdateSupported),
      // 缺字段时按「已开启」处理，避免旧版未返回该字段时误报通知权限问题；明确 false 才提示。
      notificationsEnabled: raw?.notificationsEnabled === false ? false : true,
    };
    if (typeof raw?.reason === 'string' && raw.reason) result.reason = raw.reason;
    return result;
  } catch {
    return {
      shown: false,
      mode: requestedMode,
      needsOverlayPermission: false,
      reason: 'error',
      promotedAllowed: false,
      liveUpdateSupported: false,
      notificationsEnabled: false,
    };
  }
}
