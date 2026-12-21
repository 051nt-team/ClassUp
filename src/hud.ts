import { registerPlugin } from '@capacitor/core';
import type { IslandStyleId } from './workshop';
import { isAndroidPlatform } from './platform';

/**
 * 悬浮提醒 / ClassUp 顶部胶囊的 TS 封装。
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
   * 顶部胶囊呈现方式：
   * - `system`（默认）：系统实时胶囊（Android 16+ Live Updates / 厂商流体云等），不绘制悬浮窗；
   * - `custom`：自定义顶部悬浮胶囊（需要悬浮窗权限，兼容旧系统）。
   */
  islandMode: 'system' | 'custom';
  /** 顶部胶囊开关是否保存为开启（即使没权限，用户的选择也会被保存）。 */
  islandEnabled: boolean;
  /** 自定义悬浮胶囊的视觉风格（创意工坊）；系统胶囊由系统渲染，不受影响。 */
  islandStyle: IslandStyleId;
  /** 原生侧保存的 App 主题色（#RRGGBB），用于「主题色顶部胶囊」；由 setHudAccent 同步。 */
  accent: string;
  /** 悬浮提醒开关是否保存为开启。 */
  reminderEnabled: boolean;
  /** 开机后自动启动后台胶囊/课前提醒服务（不打开 App 界面）；默认开启。 */
  autoStartEnabled: boolean;
	/** 全局通知震动开关（默认关闭）：更新摘要、课程胶囊/悬浮提醒均受控。 */
	notificationVibrationEnabled: boolean;
  /**
   * 归一后的设备厂商：oneplus / oppo / xiaomi / vivo / honor / huawei / samsung / google / other。
   * 仅用于提示与诊断，不参与权限判断。
   */
  oem: string;
  /**
   * 是否建议改用「自定义悬浮」胶囊：API < 36、未允许实时更新，或部分 OEM
   * （一加/OPPO/小米/vivo/荣耀/华为/三星）上系统胶囊可能只显示普通通知或不可用。
   */
  suggestCustomCapsule: boolean;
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

/** `getCapsuleDiagnostics` 的返回值：胶囊/提醒权限与运行状态快照。 */
export interface CapsuleDiagnostics {
  sdkInt: number;
  androidVersion: string;
  manufacturer: string;
  brand: string;
  model: string;
  oem: string;
  notificationsEnabled: boolean;
  liveUpdateSupported: boolean;
  promotedAllowed: boolean;
  overlayAllowed: boolean;
  exactAlarmAllowed: boolean;
  batteryOptimizationIgnored: boolean;
  islandEnabled: boolean;
  islandMode: 'system' | 'custom';
  reminderEnabled: boolean;
  serviceRunning: boolean;
  liveUpdateActive: boolean;
  islandVisible: boolean;
  suggestCustomCapsule: boolean;
}

/** `openExactAlarmSettings` 的返回值。 */
export interface HudExactAlarmSettingsResult {
  /** 是否成功打开了设置页（Android 11 及以下无需权限时也按已满足处理）。 */
  opened: boolean;
  /** 返回时系统是否已允许精确闹钟。 */
  exactAlarmAllowed: boolean;
  reason?: string;
}

export interface OverlayPlugin {
  getStatus(): Promise<Partial<HudStatus>>;
  requestOverlayPermission(): Promise<Partial<OverlayPermissionResult>>;
  setIslandEnabled(options: { enabled: boolean }): Promise<Partial<HudStatus>>;
  setIslandMode(options: { mode: 'system' | 'custom' }): Promise<Partial<HudStatus>>;
setReminderEnabled(options: { enabled: boolean }): Promise<Partial<HudStatus>>;
  setAutoStartEnabled(options: { enabled: boolean }): Promise<Partial<HudStatus>>;
  setNotificationVibrationEnabled(options: { enabled: boolean }): Promise<Partial<HudStatus>>;
  setIslandStyle(options: { style: IslandStyleId }): Promise<Partial<HudStatus>>;
  setAccent(options: { color: string }): Promise<Partial<HudStatus>>;
markPrompted(): Promise<Partial<HudStatus>>;
  openLiveUpdateSettings(): Promise<{ opened?: boolean; reason?: string }>;
  openBatteryOptimizationSettings(): Promise<{ opened?: boolean; reason?: string }>;
  openExactAlarmSettings(): Promise<Partial<HudExactAlarmSettingsResult>>;
  syncSchedule(options: {
    date?: string;
    courses?: HudCourse[];
    payload?: string;
    leadMinutes?: number;
  }): Promise<Partial<HudStatus>>;
  testCapsule(options?: { mode?: 'system' | 'custom' }): Promise<Partial<HudCapsuleTestResult>>;
  getCapsuleDiagnostics(): Promise<Partial<CapsuleDiagnostics>>;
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
	islandStyle: 'classic',
	accent: '#4F8CFF',
	reminderEnabled: false,
	autoStartEnabled: true,
	notificationVibrationEnabled: false,
	oem: 'other',
    suggestCustomCapsule: false,
    prompted: false,
    needsOverlayPermission: false,
    leadMinutes: 30,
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

function toText(value: unknown, fallback = ''): string {
  return typeof value === 'string' ? value : fallback;
}

function toOem(value: unknown, fallback = 'other'): string {
  if (typeof value !== 'string') return fallback;
  const oem = value.trim().toLowerCase();
  return oem || fallback;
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
  const islandStyle: IslandStyleId =
    raw.islandStyle === 'light' || raw.islandStyle === 'accent'
      ? raw.islandStyle
      : 'classic';
  const islandEnabled = toBoolean(raw.islandEnabled);
  const reminderEnabled = toBoolean(raw.reminderEnabled);
  const overlayAllowed = toBoolean(raw.overlayAllowed);
  return {
    platform: raw.platform === 'android' || raw.platform === 'web' ? raw.platform : platform,
    supported: toBoolean(raw.supported),
    overlayAllowed,
    islandMode,
    islandEnabled,
    islandStyle,
    accent: toText(raw.accent, base.accent),
    reminderEnabled,
	// 缺省按开启处理：保持旧版本开机自动恢复后台服务的既有行为
	autoStartEnabled: raw.autoStartEnabled !== false,
	// 缺省/旧版原生未返回该字段时按「默认关闭」处理（与原生默认值一致）
	notificationVibrationEnabled: raw.notificationVibrationEnabled === true,
	oem: toOem(raw.oem),
    suggestCustomCapsule: toBoolean(raw.suggestCustomCapsule),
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
  if (!isAndroidPlatform()) return createDefaultHudStatus();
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
  if (!isAndroidPlatform()) return unsupported;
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
 * 保存顶部胶囊开关并立即生效，返回保存后的真实状态。
 *
 * 开启时若没有悬浮权限：原生仍会保存开关（尊重用户意图），但不会显示任何窗口，
 * 返回状态里 `needsOverlayPermission=true`、`overlayAllowed=false`——
 * 前端据此提示「需要先授予悬浮窗权限」并调用 `requestOverlayPermission()`。
 */
export async function setIslandEnabled(enabled: boolean): Promise<HudStatus> {
  const value = !!enabled;
  if (!isAndroidPlatform()) {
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
 * 切换顶部胶囊呈现方式：`system`（系统实时胶囊，默认）或 `custom`（自定义悬浮胶囊）。
 * 只保存模式，不改变总开关；原生会按新模式决定是否需要悬浮窗权限并重启/停止服务。
 */
export async function setHudIslandMode(mode: 'system' | 'custom'): Promise<HudStatus> {
  const value: 'system' | 'custom' = mode === 'custom' ? 'custom' : 'system';
  if (!isAndroidPlatform()) {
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
  if (!isAndroidPlatform()) {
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
 * 打开系统「电池优化」设置页（关闭对 ClassUp 的电池优化，减少提醒延迟/被杀）。
 * 旧系统或打不开时返回 `{ opened:false }`，不抛错。
 */
export async function openHudBatteryOptimizationSettings(): Promise<{
  opened: boolean;
  reason?: string;
}> {
  if (!isAndroidPlatform()) {
    return { opened: false, reason: 'unsupported' };
  }
  try {
    const raw = await Hud.openBatteryOptimizationSettings();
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
 * 打开系统「闹钟和提醒」（精确闹钟）设置页。
 * Android 11 及以下无需该权限（原生会返回 opened=true / reason='not_required'）；
 * 返回 `{ opened, exactAlarmAllowed }`，不抛错。
 */
export async function openHudExactAlarmSettings(): Promise<HudExactAlarmSettingsResult> {
  const unsupported: HudExactAlarmSettingsResult = {
    opened: false,
    exactAlarmAllowed: false,
    reason: 'unsupported',
  };
  if (!isAndroidPlatform()) return unsupported;
  try {
    const raw = await Hud.openExactAlarmSettings();
    const result: HudExactAlarmSettingsResult = {
      opened: toBoolean(raw?.opened) || raw?.reason === 'not_required',
      exactAlarmAllowed: toBoolean(raw?.exactAlarmAllowed),
    };
    if (typeof raw?.reason === 'string' && raw.reason) result.reason = raw.reason;
    return result;
  } catch {
    return { opened: false, exactAlarmAllowed: false, reason: 'error' };
  }
}

/**
 * 保存「悬浮提醒」开关并立即生效，返回保存后的真实状态。
 *
 * 这个开关控制课前 N 分钟的原生悬浮卡片。
 */
export async function setReminderEnabled(enabled: boolean): Promise<HudStatus> {
  const value = !!enabled;
  if (!isAndroidPlatform()) {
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
 * 保存「开机自启动」开关：只启动后台胶囊/课前提醒服务，不打开 App 界面。
 * 关闭后开机不主动拉起服务，但仍保留按课程时间触发的后台定时。
 */
export async function setHudAutoStartEnabled(enabled: boolean): Promise<HudStatus> {
  const value = !!enabled;
  if (!isAndroidPlatform()) {
    return { ...createDefaultHudStatus(), autoStartEnabled: value };
  }
  try {
    const raw = await Hud.setAutoStartEnabled({ enabled: value });
    return normalizeHudStatus({ ...raw, platform: 'android' }, 'android');
  } catch {
    return normalizeHudStatus({ platform: 'android', autoStartEnabled: value }, 'android');
  }
}

/**
 * 保存全局「通知震动」开关（默认关闭），返回保存后的真实状态。
 * 更新摘要、课程胶囊/悬浮提醒均受控；关闭后全部不震动。
 */
export async function setHudNotificationVibrationEnabled(enabled: boolean): Promise<HudStatus> {
	const value = !!enabled;
	if (!isAndroidPlatform()) {
		return {
			...createDefaultHudStatus(),
			notificationVibrationEnabled: value,
		};
	}
	try {
		const raw = await Hud.setNotificationVibrationEnabled({ enabled: value });
		return normalizeHudStatus({ ...raw, platform: 'android' }, 'android');
	} catch {
		return normalizeHudStatus(
			{ platform: 'android', notificationVibrationEnabled: value },
			'android',
		);
	}
}

/** 保存创意工坊的「顶部胶囊样式」（仅自定义悬浮胶囊；系统胶囊不受影响）。 */
export async function setHudIslandStyle(style: IslandStyleId): Promise<HudStatus> {
	const value: IslandStyleId =
		style === 'light' || style === 'accent' ? style : 'classic';
	if (!isAndroidPlatform()) {
		return { ...createDefaultHudStatus(), islandStyle: value };
	}
	try {
		const raw = await Hud.setIslandStyle({ style: value });
		return normalizeHudStatus({ ...raw, platform: 'android' }, 'android');
	} catch {
		return normalizeHudStatus({ platform: 'android', islandStyle: value }, 'android');
	}
}

/** 把 App 当前主题色同步给原生，供「主题色顶部胶囊」使用；浏览器/失败时静默忽略。 */
export async function setHudAccent(color: string): Promise<HudStatus> {
	const value = /^#[0-9a-fA-F]{6}$/.test(color) ? color : '#4F8CFF';
	if (!isAndroidPlatform()) {
		return { ...createDefaultHudStatus(), accent: value };
	}
	try {
		const raw = await Hud.setAccent({ color: value });
		return normalizeHudStatus({ ...raw, platform: 'android' }, 'android');
	} catch {
		return normalizeHudStatus({ platform: 'android', accent: value }, 'android');
	}
}

/**
 * 记录「首次询问已经弹过」，使首次询问只出现一次。
 * 建议在用户点了弹层里的任意按钮（启用或暂不启用）之后调用。
 */
export async function markHudPrompted(): Promise<HudStatus> {
  if (!isAndroidPlatform()) {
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
  if (!isAndroidPlatform()) return createDefaultHudStatus();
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

function toCount(value: unknown): number {
  return typeof value === 'number' && Number.isFinite(value) && value > 0
    ? Math.floor(value)
    : 0;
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
  if (!isAndroidPlatform()) return unsupported;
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

/** 创建诊断默认值（浏览器/旧版原生/调用失败时使用；不会 throw）。 */
export function createDefaultCapsuleDiagnostics(): CapsuleDiagnostics {
  return {
    sdkInt: 0,
    androidVersion: '',
    manufacturer: '',
    brand: '',
    model: '',
    oem: 'other',
    notificationsEnabled: false,
    liveUpdateSupported: false,
    promotedAllowed: false,
    overlayAllowed: false,
    exactAlarmAllowed: false,
    batteryOptimizationIgnored: false,
    islandEnabled: false,
    islandMode: 'system',
    reminderEnabled: false,
    serviceRunning: false,
    liveUpdateActive: false,
    islandVisible: false,
    suggestCustomCapsule: false,
  };
}

function normalizeCapsuleDiagnostics(raw: Partial<CapsuleDiagnostics> | null | undefined): CapsuleDiagnostics {
  const base = createDefaultCapsuleDiagnostics();
  if (!raw || typeof raw !== 'object') return base;
  const islandMode: 'system' | 'custom' = raw.islandMode === 'custom' ? 'custom' : 'system';
  return {
    sdkInt: toCount(raw.sdkInt),
    androidVersion: toText(raw.androidVersion),
    manufacturer: toText(raw.manufacturer),
    brand: toText(raw.brand),
    model: toText(raw.model),
    oem: toOem(raw.oem),
    notificationsEnabled: toBoolean(raw.notificationsEnabled),
    liveUpdateSupported: toBoolean(raw.liveUpdateSupported),
    promotedAllowed: toBoolean(raw.promotedAllowed),
    overlayAllowed: toBoolean(raw.overlayAllowed),
    exactAlarmAllowed: toBoolean(raw.exactAlarmAllowed),
    batteryOptimizationIgnored: toBoolean(raw.batteryOptimizationIgnored),
    islandEnabled: toBoolean(raw.islandEnabled),
    islandMode,
    reminderEnabled: toBoolean(raw.reminderEnabled),
    serviceRunning: toBoolean(raw.serviceRunning),
    liveUpdateActive: toBoolean(raw.liveUpdateActive),
    islandVisible: toBoolean(raw.islandVisible),
    suggestCustomCapsule: toBoolean(raw.suggestCustomCapsule),
  };
}

/**
 * 读取胶囊/提醒权限与运行状态快照（用于「胶囊诊断」页与提醒权限检查条）。
 * 浏览器/非原生环境、旧版原生未实现或调用失败时返回安全默认值，**不会 throw**。
 */
export async function getCapsuleDiagnostics(): Promise<CapsuleDiagnostics> {
  if (!isAndroidPlatform()) return createDefaultCapsuleDiagnostics();
  try {
    const raw = await Hud.getCapsuleDiagnostics();
    return normalizeCapsuleDiagnostics(raw);
  } catch {
    return createDefaultCapsuleDiagnostics();
  }
}

const OEM_LABELS: Record<string, string> = {
  oneplus: '一加',
  oppo: 'OPPO / realme',
  xiaomi: '小米 / Redmi',
  vivo: 'vivo / iQOO',
  honor: '荣耀',
  huawei: '华为',
  samsung: '三星',
  google: 'Google',
  other: '其他',
};

/** 设备厂商显示名（用于诊断页与 OEM 提示）。 */
export function hudOemLabel(oem: string): string {
  const key = typeof oem === 'string' ? oem.trim().toLowerCase() : '';
  return OEM_LABELS[key] ?? (key || '其他');
}

/**
 * 胶囊模式显示名：system / custom / notification。
 */
export function hudModeLabel(mode: string): string {
  switch ((mode || '').trim().toLowerCase()) {
    case 'system':
      return '系统胶囊';
    case 'custom':
      return '自定义悬浮';
    default:
      return mode || '未知';
  }
}
