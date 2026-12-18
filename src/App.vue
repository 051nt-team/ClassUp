<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch, watchEffect } from 'vue';
import packageInfo from '../package.json';
import { Capacitor, registerPlugin } from '@capacitor/core';
import { DAYS, PERIODS, SAMPLE_COURSES } from './sample';
import type { Course, Reminder, ReminderRepeat } from './types';
import {
  DEFAULT_WALLPAPER_FIT,
  DEFAULT_WALLPAPER_FOCUS,
  DEFAULT_WALLPAPER_VEIL,
  loadCourses,
  loadSettings,
  loadSplashImage,
  loadWallpaper,
  saveCourses,
  saveSettings,
  saveSplashImage,
  saveWallpaper,
} from './storage';
import type { AppSettings, WallpaperFit, WallpaperFocus } from './storage';
import {
  dateForWeekDay,
  formatMonthDay,
  formatWeekRange,
  getSemesterWeekInfo,
  normalizeToMonday,
} from './semester';
import type { SemesterWeekInfo } from './semester';
import {
  COURSE_COLORS,
  DEFAULT_ACCENT,
  THEME_COLORS,
  hexToRgba,
  normalizeHexColor,
} from './colors';
import {
  MAX_WEEK,
  clampWeek,
  formatWeeks,
  isActiveInWeek,
  parseWeeks,
  weekStickerLabel,
  weeksOverlap,
} from './weeks';
import { mapJwxtTimetable } from './timetable';
import type { JwxtKbResponse } from './timetable';
import {
  loadReminders,
  nextTriggerDate,
  parseReminderDate,
  saveReminders,
  toLocalDateTimeInput,
} from './reminders';
import {
  cancelReminderNotification,
  migrateReminderSchedules,
  prepareNotificationPermission,
  scheduleReminder,
} from './notify';
import { compressImageFile } from './wallpaper';
import {
  DEFAULT_SPLASH_ENABLED,
  DEFAULT_SPLASH_STYLE,
  MAX_SPLASH_IMAGE_LENGTH,
  MAX_SPLASH_IMAGE_SIDE,
  SPLASH_DURATION_MS,
  SPLASH_STYLES,
  splashStyleOption,
} from './splash';
import type { SplashStyle } from './splash';
import { extractRoomNumber } from './room';
import {
  PERIOD_GROUPS,
  buildWidgetData,
  courseEndMinutes,
  courseStartMinutes,
  courseTimeRange,
  getCourseStatus,
  getCourseStatusForDate,
  getDayCourseProgress,
  minutesFromDate,
  remainingMinutes,
} from './schedule';
import type { CourseStatus, PeriodSlot } from './schedule';
import {
  getWidgetRefreshStatus,
  openExactAlarmSettings,
  pushScheduleWidget,
  requestPinScheduleWidget,
  setWidgetPrecision,
} from './widget';
import type { WidgetRefreshStatus } from './widget';
import { buildShareText, parseShareInput, shareTimetableText } from './share';
import type { SharedTimetable } from './share';
import { renderShareQrForTimetable } from './share-qr';
import { scanQrCode, shareQrImage as shareQrImageNative } from './share-native';
import LearningSheet from './LearningSheet.vue';
import Guide from './Guide.vue';
import DiagnosticsPanel from './DiagnosticsPanel.vue';
import HudPrompt from './HudPrompt.vue';
import { shouldAutoShowGuide } from './guide';
import { logDiagnostics } from './diagnostics';
import {
  createDefaultHudStatus,
  getHudStatus,
  markHudPrompted,
  openHudLiveUpdateSettings as openHudLiveUpdateSettingsNative,
  requestOverlayPermission,
  setHudIslandMode,
  setIslandEnabled,
  setReminderEnabled,
  shouldPromptHud,
  syncHudReminderCapsules as syncHudReminderCapsulesNative,
  syncHudSchedule,
  testHudCapsule as testHudCapsuleNative,
} from './hud';
import type { HudStatus } from './hud';
import {
  addUpdateNotificationTapListener,
  configureUpdateNotify,
  createDefaultUpdateNotifyStatus,
  getUpdateNotifyStatus,
  openNotificationSettings,
  setUpdateNotifyEnabled,
} from './update-notify';
import type { UpdateNotifyStatus } from './update-notify';
import {
  AUTO_CHECK_INTERVAL_MS,
  FALLBACK_UPDATE,
  MANUAL_CHECK_COOLDOWN_MS,
  UpdateRateLimitError,
  checkForUpdate,
  isNewerVersion,
  loadUpdateCache,
  openExternalUrl,
  saveUpdateCache,
  shouldAutoCheck,
} from './update';
import type { UpdateRelease } from './update';

interface JwxtImportPlugin {
  importTimetable(options: { username: string; password: string }): Promise<{
    data: string;
    xnm?: string;
    xqm?: string;
  }>;
}

const JwxtImport = registerPlugin<JwxtImportPlugin>('JwxtImport');

const isNativePlatform = Capacitor.isNativePlatform();
const repoUrl = 'https://github.com/051nt-team/ClassUp';
const repoLinkTarget = isNativePlatform ? undefined : '_blank';
const contributors = [
  { name: 'Tookiiiii', url: 'https://github.com/Tookiiiii' },
  { name: 'LHM1024', url: 'https://github.com/LHM1024' },
];
async function openContributor(url: string) {
  try {
    await openExternalUrl(url);
  } catch (err) {
    showToast(errorText(err) || '无法打开链接，请稍后重试');
  }
}
const authorLine = typeof packageInfo.author === 'string' ? packageInfo.author : '';
const authorEmail = /<([^>]+)>/.exec(authorLine)?.[1] ?? '';
const authorName = authorLine.replace(/<[^>]+>/, '').trim() || 'suiya111';
const appVersion = packageInfo.version;

const showUpdate = ref(false);
const updateChecking = ref(false);
const updateRelease = ref<UpdateRelease | null>(null);
const updateStatusText = ref('');
const updateStatusFailed = ref(false);
const updateOpenError = ref('');
let autoUpdateTimer: number | undefined;

type Page = 'week' | 'day' | 'learning';
type MotionDirection = 'next' | 'prev';

/** 底部页签顺序，与模板中的三个 tab 一一对应；切页动画/手势用同一份顺序 */
const PAGE_ORDER: Page[] = ['week', 'day', 'learning'];

function errorText(err: unknown): string {
  if (err && typeof err === 'object' && 'message' in err) {
    const message = (err as { message?: unknown }).message;
    if (typeof message === 'string' && message) return message;
  }
  return typeof err === 'string' ? err : '';
}

function createId(): string {
  if (typeof crypto !== 'undefined' && 'randomUUID' in crypto) {
    return crypto.randomUUID();
  }
  return `c-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
}

function getTodayWeekday(date = new Date()): number {
  const day = date.getDay();
  return day === 0 ? 7 : day;
}

// ---------- 基础状态 ----------

const settings = ref<AppSettings>(loadSettings());
const viewWeek = computed(() => clampWeek(settings.value.viewWeek ?? 1));
const accent = computed(
  () => normalizeHexColor(settings.value.accent) ?? DEFAULT_ACCENT,
);
const themeStyle = computed(() => ({
  '--brand': accent.value,
  '--brand-soft': hexToRgba(accent.value, 0.12),
  '--brand-border': hexToRgba(accent.value, 0.28),
  '--brand-ring': hexToRgba(accent.value, 0.25),
}));
// 同步主题色变量到 :root，使 Teleport 到 body 的 Guide / HudPrompt / DiagnosticsPanel 同样生效
watchEffect(() => {
  if (typeof document === 'undefined') return;
  const root = document.documentElement.style;
  for (const [key, value] of Object.entries(themeStyle.value)) {
    root.setProperty(key, value);
  }
});
const wallpaper = ref<string | undefined>(loadWallpaper());
const splashImage = ref<string | undefined>(loadSplashImage());
const splashEnabled = computed(
  () => settings.value.splashEnabled ?? DEFAULT_SPLASH_ENABLED,
);
const splashStyle = computed<SplashStyle>(
  () => settings.value.splashStyle ?? DEFAULT_SPLASH_STYLE,
);
const splashStyleHint = computed(
  () => splashStyleOption(splashStyle.value).hint,
);
const showSplash = ref(splashEnabled.value);
const splashPreview = ref(false);
let splashTimer: number | undefined;
const wallpaperFit = computed<WallpaperFit>(
  () => settings.value.wallpaperFit ?? DEFAULT_WALLPAPER_FIT,
);
const wallpaperFocus = computed<WallpaperFocus>(
  () => settings.value.wallpaperFocus ?? DEFAULT_WALLPAPER_FOCUS,
);
const wallpaperVeil = computed(
  () => settings.value.wallpaperVeil ?? DEFAULT_WALLPAPER_VEIL,
);
const wallpaperFocusCss = computed(() => {
  if (wallpaperFocus.value === 'top') return 'center top';
  if (wallpaperFocus.value === 'bottom') return 'center bottom';
  return 'center center';
});
const appStyle = computed(() => ({
  ...themeStyle.value,
  '--wallpaper-focus': wallpaperFocusCss.value,
  '--wallpaper-veil': (wallpaperVeil.value / 100).toFixed(2),
}));
const courses = ref<Course[]>(loadCourses(SAMPLE_COURSES));

watch(
  courses,
  (list) => {
    if (!saveCourses(list)) {
      showToast('保存课表失败：本地存储空间不足，请尝试清理壁纸或开屏图片');
    }
  },
  { deep: true },
);

const now = ref(new Date());
const nowMinutes = computed(() => minutesFromDate(now.value));
const todayNumber = computed(() => getTodayWeekday(now.value));
const page = ref<Page>('week');
const selectedDay = ref(getTodayWeekday());
const weekMotion = ref<MotionDirection | ''>('');
const pageMotion = ref<MotionDirection | ''>('');
const dayMotion = ref<MotionDirection | ''>('');
let weekMotionTimer: number | undefined;
let pageMotionTimer: number | undefined;
let dayMotionTimer: number | undefined;
const gridEl = ref<HTMLElement | null>(null);
const pageViewportEl = ref<HTMLElement | null>(null);

function playWeekMotion(direction: MotionDirection) {
  weekMotion.value = direction;
  if (weekMotionTimer) window.clearTimeout(weekMotionTimer);
  weekMotionTimer = window.setTimeout(() => {
    weekMotion.value = '';
  }, 280);
}

function playPageMotion(direction: MotionDirection) {
  pageMotion.value = direction;
  if (pageMotionTimer) window.clearTimeout(pageMotionTimer);
  pageMotionTimer = window.setTimeout(() => {
    pageMotion.value = '';
  }, 280);
}

function playDayMotion(direction: MotionDirection) {
  dayMotion.value = direction;
  if (dayMotionTimer) window.clearTimeout(dayMotionTimer);
  dayMotionTimer = window.setTimeout(() => {
    dayMotion.value = '';
  }, 280);
}

const visibleCourses = computed(() =>
  courses.value.filter((course) => isActiveInWeek(course.weeks, viewWeek.value)),
);
const dailyCourses = computed(() =>
  visibleCourses.value
    .filter((course) => course.day === selectedDay.value)
    .sort((a, b) => a.start - b.start || a.name.localeCompare(b.name)),
);

// ---------- 校历：开学第一周周一 ----------

const semesterStart = computed(() => settings.value.semesterStart);
const semesterInfo = computed<SemesterWeekInfo | null>(() => {
  const start = semesterStart.value;
  return start ? getSemesterWeekInfo(start, now.value) : null;
});
const currentWeek = computed(() =>
  semesterInfo.value?.state === 'active' ? semesterInfo.value.week : null,
);
const semesterStatusText = computed(() => {
  const info = semesterInfo.value;
  if (!info) return '';
  if (info.state === 'before') return `距开学还有 ${info.daysUntilStart} 天`;
  if (info.state === 'after') return `已超过第 ${MAX_WEEK} 周`;
  return `当前第 ${info.week} 周`;
});
const viewingCurrentWeek = computed(
  () =>
    !semesterStart.value ||
    (currentWeek.value !== null && currentWeek.value === viewWeek.value),
);
const weekDateLabels = computed(() =>
  DAYS.map((_, index) => {
    const start = semesterStart.value;
    if (!start) return '';
    const date = dateForWeekDay(start, viewWeek.value, index + 1);
    return date ? formatMonthDay(date) : '';
  }),
);
const weekRangeText = computed(() => {
  const start = semesterStart.value;
  return start ? formatWeekRange(start, viewWeek.value) : '';
});

function dayChipLabel(index: number): string {
  const dateLabel = weekDateLabels.value[index];
  const isToday = viewingCurrentWeek.value && todayNumber.value === index + 1;
  return `${DAYS[index]}${dateLabel ? ` ${dateLabel}` : ''}${isToday ? '（今天）' : ''}`;
}

// ---------- 今日时间线、课程状态与下一节课 ----------

/** 实际当前周；未设置开学日期时退回当前查看的周，方便直接试用 */
const actualWeek = computed<number | null>(() => {
  if (!semesterStart.value) return viewWeek.value;
  return currentWeek.value;
});

const widgetWeekLabel = computed(() => {
  const info = semesterInfo.value;
  if (!info) return `第 ${viewWeek.value} 周`;
  if (info.state === 'before') return '未开学';
  if (info.state === 'after') return '已结束';
  return `第 ${info.week} 周`;
});

const actualWeekCourses = computed<Course[]>(() => {
  const week = actualWeek.value;
  if (week === null) return [];
  return courses.value
    .filter((course) => isActiveInWeek(course.weeks, week))
    .sort(
      (a, b) =>
        a.day - b.day ||
        a.start - b.start ||
        a.name.localeCompare(b.name),
    );
});

const todayCoursesActual = computed<Course[]>(() =>
  actualWeekCourses.value.filter((course) => course.day === todayNumber.value),
);

const doneTodayCount = computed(
  () =>
    todayCoursesActual.value.filter(
      (course) => courseEndMinutes(course) <= nowMinutes.value,
    ).length,
);

const dayProgress = computed(() =>
  getDayCourseProgress(todayCoursesActual.value, now.value),
);
const dayProgressPercent = computed(() => dayProgress.value.percent);

interface NextCourseInfo {
  course: Course;
  ongoing: boolean;
  room: string;
  timeRange: string;
  dayLabel: string;
}

const nextCourseInfo = computed<NextCourseInfo | null>(() => {
  const current = nowMinutes.value;
  for (const course of todayCoursesActual.value) {
    const start = courseStartMinutes(course);
    const end = courseEndMinutes(course);
    if (current >= end) continue;
    return {
      course,
      ongoing: current >= start,
      room: extractRoomNumber(course.room),
      timeRange: courseTimeRange(course),
      dayLabel: '今天',
    };
  }
  return null;
});

function statusFor(course: Course): CourseStatus {
  const start = semesterStart.value;
  const date = start ? dateForWeekDay(start, viewWeek.value, course.day) : null;
  if (date) return getCourseStatusForDate(course, date, now.value);
  // 未设置开学第一周周一时不知道具体日期，按星期和当前时间判断
  return getCourseStatus(course, todayNumber.value, now.value);
}

function courseStatusLabel(course: Course): string {
  const status = statusFor(course);
  if (status === 'ongoing') {
    const minutes = remainingMinutes(course, now.value);
    return minutes > 0 ? `进行中 · 剩 ${minutes} 分` : '进行中';
  }
  if (status === 'ended') return '已结束';
  return '';
}

function courseStickerLabel(course: Course): string {
  return weekStickerLabel(course.weeks);
}

// ---------- 上午 / 下午 / 晚间分组与网格行映射 ----------

interface GroupRowLayout {
  key: string;
  label: string;
  labelRow: number;
  periodRows: Array<PeriodSlot & { row: number }>;
}

interface PeriodRowBlock {
  key: string;
  /** 大节包含的小节编号，例如 "1-2" */
  label: string;
  /** 大节开始时间（第一小节开始） */
  start: string;
  /** 大节结束时间（第二小节结束） */
  end: string;
  row: number;
  span: number;
}

function buildRowLayout(startRow: number): GroupRowLayout[] {
  let row = startRow;
  return PERIOD_GROUPS.map((group) => {
    const labelRow = row;
    row += 1;
    const periodRows = group.slots.map((slot) => {
      const item = { ...slot, row };
      row += 1;
      return item;
    });
    return { key: group.key, label: group.label, labelRow, periodRows };
  });
}

const weekRowLayout = computed(() => buildRowLayout(2));
const dayRowLayout = computed(() => buildRowLayout(1));
const weekSlotRows = computed(() =>
  weekRowLayout.value.flatMap((group) => group.periodRows),
);
const daySlotRows = computed(() =>
  dayRowLayout.value.flatMap((group) => group.periodRows),
);

/**
 * 主页面/每日课程的时间列按「大节」显示：
 * 每两小节合成一个时间块（1-2 → 08:00–09:45），但网格仍保留 8+2 个小节行和单元格，
 * 课程块跨连续两行。这样左侧时间与小组件、今日进度面板中的时间一致，
 * 不再只显示 08:00/08:55 之类的小节开始时间。
 */
function buildPeriodBlocks(layout: GroupRowLayout[]): PeriodRowBlock[] {
  const blocks: PeriodRowBlock[] = [];
  for (const group of layout) {
    const rows = group.periodRows;
    for (let i = 0; i < rows.length; i += 2) {
      const first = rows[i];
      const last = rows[i + 1] ?? first;
      blocks.push({
        key: `${first.period}-${last.period}`,
        label: first.period === last.period ? `${first.period}` : `${first.period}-${last.period}`,
        start: first.start,
        end: last.end,
        row: first.row,
        span: last.row - first.row + 1,
      });
    }
  }
  return blocks;
}

const weekPeriodBlocks = computed(() => buildPeriodBlocks(weekRowLayout.value));
const dayPeriodBlocks = computed(() => buildPeriodBlocks(dayRowLayout.value));

function buildRowTemplate(
  layout: GroupRowLayout[],
  header: string | null,
  minPeriodHeight: number,
): string {
  const parts: string[] = [];
  if (header) parts.push(header);
  for (const group of layout) {
    parts.push('auto');
    parts.push(`repeat(${group.periodRows.length}, minmax(${minPeriodHeight}px, 1fr))`);
  }
  return parts.join(' ');
}

const weekRowTemplate = computed(() =>
  buildRowTemplate(weekRowLayout.value, 'minmax(28px, auto)', 42),
);
const dayRowTemplate = computed(() =>
  buildRowTemplate(dayRowLayout.value, null, 44),
);

function buildPeriodRowMap(layout: GroupRowLayout[]): Map<number, number> {
  const map = new Map<number, number>();
  for (const group of layout) {
    for (const slot of group.periodRows) map.set(slot.period, slot.row);
  }
  return map;
}

const weekPeriodRows = computed(() => buildPeriodRowMap(weekRowLayout.value));
const dayPeriodRows = computed(() => buildPeriodRowMap(dayRowLayout.value));

function courseGridRow(
  course: Course,
  rowMap: Map<number, number>,
  fallback: number,
): string {
  const first = rowMap.get(course.start) ?? fallback;
  const last = rowMap.get(course.end) ?? first;
  return `${first} / span ${Math.max(1, last - first + 1)}`;
}

function weekCourseRow(course: Course): string {
  return courseGridRow(course, weekPeriodRows.value, 2);
}

function dayCourseRow(course: Course): string {
  return courseGridRow(course, dayPeriodRows.value, 1);
}

function persistSettings(
  patch: Partial<AppSettings>,
  failureMessage = '保存设置失败',
): boolean {
  const next = { ...settings.value, ...patch };
  if (!saveSettings(next)) {
    showToast(failureMessage);
    return false;
  }
  settings.value = next;
  return true;
}

function setViewWeek(week: number) {
  const next = clampWeek(week);
  if (next === viewWeek.value) return;
  persistSettings({ viewWeek: next });
}

function changeWeek(delta: number) {
  const next = clampWeek(viewWeek.value + delta);
  if (next === viewWeek.value) return;
  playWeekMotion(next > viewWeek.value ? 'next' : 'prev');
  setViewWeek(next);
}

function switchPage(next: Page, direction?: MotionDirection) {
  if (page.value === next) return;
  dockMenuOpen.value = false;
  const fromIndex = PAGE_ORDER.indexOf(page.value);
  const nextIndex = PAGE_ORDER.indexOf(next);
  playPageMotion(
    direction ?? (nextIndex >= fromIndex ? 'next' : 'prev'),
  );
  page.value = next;
}

const showWeekJump = ref(false);
const semesterNotice = ref('');

function openWeekJump() {
  now.value = new Date();
  semesterNotice.value = '';
  showWeekJump.value = true;
}

function closeWeekJump() {
  showWeekJump.value = false;
  semesterNotice.value = '';
}

function jumpToWeek(week: number) {
  const next = clampWeek(week);
  if (next !== viewWeek.value) {
    playWeekMotion(next > viewWeek.value ? 'next' : 'prev');
    setViewWeek(next);
  }
  closeWeekJump();
}

function onSemesterStartChange(event: Event) {
  const input = event.target as HTMLInputElement;
  const raw = input.value;
  const previous = settings.value.semesterStart ?? '';
  semesterNotice.value = '';
  if (!raw) {
    clearSemesterStart();
    return;
  }

  const normalized = normalizeToMonday(raw);
  if (!normalized) {
    input.value = previous;
    semesterNotice.value = '请选择有效日期';
    return;
  }
  input.value = normalized;

  if (normalized === previous) {
    if (normalized !== raw) {
      semesterNotice.value = `已自动调整到该周周一：${normalized}`;
    }
    return;
  }
  if (!persistSettings({ semesterStart: normalized }, '保存开学日期失败')) {
    input.value = previous;
    semesterNotice.value = '保存开学日期失败，可能是本地存储空间不足';
    return;
  }
  if (normalized !== raw) {
    semesterNotice.value = `已自动调整到该周周一：${normalized}`;
  }
}

function clearSemesterStart() {
  if (!settings.value.semesterStart) {
    semesterNotice.value = '';
    return;
  }
  if (!persistSettings({ semesterStart: undefined }, '清除开学日期失败')) {
    semesterNotice.value = '清除开学日期失败，请稍后再试';
    return;
  }
  semesterNotice.value = '';
}

function jumpToCurrentWeek() {
  if (currentWeek.value) jumpToWeek(currentWeek.value);
}

/** 重新进入 App 时回到当前教学周；未设置校历或不在教学周内时保留上次查看的周次 */
function syncViewWeekToCurrent(reference = new Date()) {
  const start = settings.value.semesterStart;
  if (!start) return;
  const info = getSemesterWeekInfo(start, reference);
  if (info?.state === 'active' && info.week && viewWeek.value !== info.week) {
    persistSettings({ viewWeek: info.week }, '同步当前周失败');
  }
}

// ---------- 手势：滑周次 / 滑页 ----------

const suppressClick = ref(false);
let suppressClickTimer: number | undefined;
let courseDragActive = false;

interface CourseDragState {
  course: Course;
  x: number;
  y: number;
  targetDay: number | null;
  targetStart: number | null;
  targetEnd: number | null;
}

const courseDrag = ref<CourseDragState | null>(null);
const courseDragConflict = computed(() => {
  const drag = courseDrag.value;
  if (
    !drag ||
    drag.targetDay === null ||
    drag.targetStart === null ||
    drag.targetEnd === null
  ) {
    return false;
  }
  return courses.value.some(
    (item) =>
      item.id !== drag.course.id &&
      item.day === drag.targetDay &&
      item.start <= (drag.targetEnd as number) &&
      item.end >= (drag.targetStart as number) &&
      weeksOverlap(item.weeks, drag.course.weeks),
  );
});

function suppressNextClick() {
  suppressClick.value = true;
  if (suppressClickTimer) window.clearTimeout(suppressClickTimer);
  suppressClickTimer = window.setTimeout(() => {
    suppressClick.value = false;
    suppressClickTimer = undefined;
  }, 150);
}

function onCaptureClick(event: MouseEvent) {
  if (!suppressClick.value) return;
  suppressClick.value = false;
  if (suppressClickTimer) {
    window.clearTimeout(suppressClickTimer);
    suppressClickTimer = undefined;
  }
  event.preventDefault();
  event.stopPropagation();
}

interface SwipeOptions {
  onSwipe: (dx: number) => void;
  dragElement?: HTMLElement | null;
  dragFactor?: (dx: number) => number;
}

function attachHorizontalSwipe(event: PointerEvent, options: SwipeOptions) {
  if (event.pointerType === 'mouse' && event.button !== 0) return;
  const startX = event.clientX;
  const startY = event.clientY;
  const pointerId = event.pointerId;
  const dragElement = options.dragElement ?? null;
  let dragging = false;

  function stopDragging() {
    if (dragElement) {
      dragElement.classList.remove('swiping');
      dragElement.style.transform = '';
    }
    dragging = false;
  }

  function cleanup() {
    window.removeEventListener('pointermove', handleMove);
    window.removeEventListener('pointerup', handleUp);
    window.removeEventListener('pointercancel', handleCancel);
  }

  function handleMove(moveEvent: PointerEvent) {
    if (moveEvent.pointerId !== pointerId) return;
    if (courseDragActive) {
      cleanup();
      stopDragging();
      return;
    }
    const dx = moveEvent.clientX - startX;
    const dy = moveEvent.clientY - startY;
    if (!dragging) {
      if (Math.abs(dx) < 10 || Math.abs(dx) < Math.abs(dy) * 1.2) return;
      dragging = true;
      dragElement?.classList.add('swiping');
    }
    if (!dragElement) return;
    const factor = options.dragFactor ? options.dragFactor(dx) : 0.32;
    dragElement.style.transform = `translate3d(${dx * factor}px, 0, 0)`;
  }

  function handleUp(upEvent: PointerEvent) {
    if (upEvent.pointerId !== pointerId) return;
    cleanup();
    if (courseDragActive) {
      stopDragging();
      return;
    }
    const dx = upEvent.clientX - startX;
    const dy = upEvent.clientY - startY;
    stopDragging();
    if (Math.abs(dx) >= 55 && Math.abs(dx) > Math.abs(dy) * 1.3) {
      suppressNextClick();
      options.onSwipe(dx);
    }
  }

  function handleCancel(cancelEvent: PointerEvent) {
    if (cancelEvent.pointerId !== pointerId) return;
    cleanup();
    stopDragging();
  }

  window.addEventListener('pointermove', handleMove);
  window.addEventListener('pointerup', handleUp);
  window.addEventListener('pointercancel', handleCancel);
}

function pageDragFactor(dx: number): number {
  const index = PAGE_ORDER.indexOf(page.value);
  if (index === 0 && dx > 0) return 0.1;
  if (index === PAGE_ORDER.length - 1 && dx < 0) return 0.1;
  return 0.32;
}

function weekDragFactor(dx: number): number {
  if (viewWeek.value <= 1 && dx > 0) return 0.1;
  if (viewWeek.value >= MAX_WEEK && dx < 0) return 0.1;
  return 0.32;
}

function onPagePointerDown(event: PointerEvent) {
  if (dockMenuOpen.value) return;
  attachHorizontalSwipe(event, {
    onSwipe: (dx) => {
      const index = PAGE_ORDER.indexOf(page.value);
      if (dx < 0 && index < PAGE_ORDER.length - 1) {
        switchPage(PAGE_ORDER[index + 1], 'next');
      } else if (dx > 0 && index > 0) {
        switchPage(PAGE_ORDER[index - 1], 'prev');
      }
    },
    dragElement: pageViewportEl.value,
    dragFactor: pageDragFactor,
  });
}

function onGridPointerDown(event: PointerEvent) {
  attachHorizontalSwipe(event, {
    onSwipe: (dx) => {
      changeWeek(dx < 0 ? 1 : -1);
    },
    dragElement: gridEl.value,
    dragFactor: weekDragFactor,
  });
}

function changeDay(delta: number) {
  const next = ((selectedDay.value - 1 + delta + 7) % 7) + 1;
  if (next === selectedDay.value) return;
  playDayMotion(delta > 0 ? 'next' : 'prev');
  selectedDay.value = next;
}

function onDailyPointerDown(event: PointerEvent) {
  attachHorizontalSwipe(event, {
    onSwipe: (dx) => {
      changeDay(dx < 0 ? 1 : -1);
    },
  });
}

// ---------- 课程拖动：长按课程 → 拖到其他天/节，边缘自动滚动 ----------

function findDropCellAt(x: number, y: number): { day: number; period: number } | null {
  const grid = gridEl.value;
  if (!grid) return null;
  const cells = grid.querySelectorAll<HTMLElement>('.cell');
  for (const cell of cells) {
    const rect = cell.getBoundingClientRect();
    if (x >= rect.left && x <= rect.right && y >= rect.top && y <= rect.bottom) {
      const day = Number(cell.dataset.day);
      const period = Number(cell.dataset.period);
      if (Number.isInteger(day) && Number.isInteger(period)) {
        return { day, period };
      }
    }
  }
  return null;
}

function dropRangeForPeriod(course: Course, period: number): { start: number; end: number } {
  const span = Math.max(1, course.end - course.start + 1);
  let start = period;
  // 标准课程占连续两小节：落到任意一行时吸附到该大节（如第 4 节 → 3-4 节）
  if (span === 2) {
    start = period % 2 === 0 ? period - 1 : period;
  } else if (span > 1) {
    start = Math.min(period, PERIODS.length - span + 1);
  }
  start = Math.max(1, start);
  return { start, end: Math.min(PERIODS.length, start + span - 1) };
}

function updateCourseDragAt(x: number, y: number) {
  const drag = courseDrag.value;
  if (!drag) return;
  drag.x = x;
  drag.y = y;
  const cell = findDropCellAt(x, y);
  if (!cell) {
    drag.targetDay = null;
    drag.targetStart = null;
    drag.targetEnd = null;
    return;
  }
  const range = dropRangeForPeriod(drag.course, cell.period);
  drag.targetDay = cell.day;
  drag.targetStart = range.start;
  drag.targetEnd = range.end;
}

function isDragTargetCell(day: number, period: number): boolean {
  const drag = courseDrag.value;
  return (
    !!drag &&
    drag.targetDay === day &&
    drag.targetStart !== null &&
    drag.targetEnd !== null &&
    period >= drag.targetStart &&
    period <= drag.targetEnd
  );
}

function onCoursePointerDown(event: PointerEvent, course: Course) {
  if (page.value !== 'week' || showSplash.value || courseDragActive) return;
  if (event.pointerType === 'mouse' && event.button !== 0) return;

  const pointerId = event.pointerId;
  const startX = event.clientX;
  const startY = event.clientY;
  let lastX = startX;
  let lastY = startY;
  let active = false;
  let pressTimer: number | undefined;
  let rafId: number | undefined;

  function cleanup() {
    if (pressTimer) {
      window.clearTimeout(pressTimer);
      pressTimer = undefined;
    }
    if (rafId) {
      cancelAnimationFrame(rafId);
      rafId = undefined;
    }
    window.removeEventListener('pointermove', handleMove);
    window.removeEventListener('pointerup', handleUp);
    window.removeEventListener('pointercancel', handleCancel);
  }

  function finishDrag() {
    active = false;
    courseDragActive = false;
    courseDrag.value = null;
    gridEl.value?.classList.remove('course-dragging');
    cleanup();
  }

  function autoScrollTick() {
    if (!active) return;
    const grid = gridEl.value;
    if (grid) {
      const rect = grid.getBoundingClientRect();
      const edge = 58;
      let delta = 0;
      if (lastY < rect.top + edge && lastY > rect.top - 40) {
        delta = -Math.ceil((rect.top + edge - lastY) / 4);
      } else if (lastY > rect.bottom - edge && lastY < rect.bottom + 40) {
        delta = Math.ceil((lastY - (rect.bottom - edge)) / 4);
      }
      if (delta) {
        const before = grid.scrollTop;
        grid.scrollTop += Math.max(-16, Math.min(16, delta));
        if (grid.scrollTop !== before) {
          updateCourseDragAt(lastX, lastY);
        }
      }
    }
    rafId = requestAnimationFrame(autoScrollTick);
  }

  function activate() {
    pressTimer = undefined;
    active = true;
    courseDragActive = true;
    gridEl.value?.classList.add('course-dragging');
    courseDrag.value = {
      course,
      x: lastX,
      y: lastY,
      targetDay: course.day,
      targetStart: course.start,
      targetEnd: course.end,
    };
    updateCourseDragAt(lastX, lastY);
    rafId = requestAnimationFrame(autoScrollTick);
  }

  function handleMove(moveEvent: PointerEvent) {
    if (moveEvent.pointerId !== pointerId) return;
    lastX = moveEvent.clientX;
    lastY = moveEvent.clientY;
    if (!active) {
      // 还没到长按时间就明显移动：取消拖动，让原有左右滑切周继续工作
      if (Math.hypot(lastX - startX, lastY - startY) > 10) {
        cleanup();
      }
      return;
    }
    moveEvent.preventDefault();
    updateCourseDragAt(lastX, lastY);
  }

  function handleUp(upEvent: PointerEvent) {
    if (upEvent.pointerId !== pointerId) return;
    if (!active) {
      cleanup();
      return;
    }
    upEvent.preventDefault();
    suppressNextClick();

    const drag = courseDrag.value;
    if (
      drag &&
      drag.targetDay !== null &&
      drag.targetStart !== null &&
      drag.targetEnd !== null
    ) {
      const targetDay = drag.targetDay;
      const targetStart = drag.targetStart;
      const targetEnd = drag.targetEnd;
      const changed =
        targetDay !== course.day ||
        targetStart !== course.start ||
        targetEnd !== course.end;
      if (changed) {
        const conflict = courses.value.some(
          (item) =>
            item.id !== course.id &&
            item.day === targetDay &&
            item.start <= targetEnd &&
            item.end >= targetStart &&
            weeksOverlap(item.weeks, course.weeks),
        );
        if (conflict) {
          showToast('目标时间已有课程，未移动');
        } else {
          courses.value = courses.value.map((item) =>
            item.id === course.id
              ? { ...item, day: targetDay, start: targetStart, end: targetEnd }
              : item,
          );
          showToast(
            `已移动到 ${DAYS[targetDay - 1]} 第 ${targetStart}-${targetEnd} 节`,
          );
        }
      }
    }
    finishDrag();
  }

  function handleCancel(cancelEvent: PointerEvent) {
    if (cancelEvent.pointerId !== pointerId) return;
    finishDrag();
  }

  window.addEventListener('pointermove', handleMove, { passive: false });
  window.addEventListener('pointerup', handleUp);
  window.addEventListener('pointercancel', handleCancel);
  pressTimer = window.setTimeout(activate, 360);
}

function onRipplePointerDown(event: PointerEvent) {
  if (event.pointerType === 'mouse' && event.button !== 0) return;
  if (window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) return;
  const button = (event.target as Element | null)?.closest?.('button');
  if (!button || (button as HTMLButtonElement).disabled) return;

  const rect = button.getBoundingClientRect();
  if (!rect.width || !rect.height) return;
  const size = Math.max(rect.width, rect.height) * 1.8;
  const ripple = document.createElement('span');
  ripple.className = 'ripple';
  ripple.style.width = `${size}px`;
  ripple.style.height = `${size}px`;
  ripple.style.left = `${event.clientX - rect.left - size / 2}px`;
  ripple.style.top = `${event.clientY - rect.top - size / 2}px`;
  ripple.addEventListener('animationend', () => ripple.remove(), { once: true });
  window.setTimeout(() => ripple.remove(), 800);
  button.appendChild(ripple);
}

// ---------- 课程编辑 ----------

interface CourseForm {
  name: string;
  teacher: string;
  room: string;
  color: string;
  day: number;
  start: number;
  end: number;
  weeksText: string;
}

/**
 * 学校课表上“一节课”通常由连续两个小节组成：
 * (1,2) → 08:00–09:45、(3,4) → 10:15–12:00、(5,6) → 14:30–16:15、
 * (7,8) → 16:35–18:20、(9,10) → 18:25–20:10。
 * 点击任一空白格新建课程时，默认选中所属的那一对连续小节；
 * 底层仍按小节存储 start/end，这样已有导入数据和旧课程无需迁移。
 */
function pairRangeForPeriod(period: number): { start: number; end: number } {
  const total = PERIODS.length;
  const clamped = Math.min(total, Math.max(1, Math.trunc(period)));
  const start = clamped % 2 === 0 ? clamped - 1 : clamped;
  return { start, end: Math.min(total, start + 1) };
}

function emptyForm(day = 1, start = 1): CourseForm {
  // 无论是点击哪一个小节，都归一为它所属的连续两小节（例如点到第 4 节 → 第 3-4 节）。
  const pair = pairRangeForPeriod(start);
  return {
    name: '',
    teacher: '',
    room: '',
    color: COURSE_COLORS[(day + pair.start) % COURSE_COLORS.length],
    day,
    start: pair.start,
    end: pair.end,
    weeksText: '',
  };
}

const showEditor = ref(false);
const editingId = ref<string | null>(null);
const formError = ref('');
const form = ref<CourseForm>(emptyForm());

function openNew(day: number, start: number) {
  editingId.value = null;
  form.value = emptyForm(day, start);
  formError.value = '';
  showEditor.value = true;
}

function openEdit(course: Course) {
  editingId.value = course.id;
  form.value = {
    name: course.name,
    teacher: course.teacher ?? '',
    room: course.room ?? '',
    color: normalizeHexColor(course.color) ?? COURSE_COLORS[0],
    day: course.day,
    start: course.start,
    end: course.end,
    weeksText: formatWeeks(course.weeks),
  };
  formError.value = '';
  showEditor.value = true;
}

function closeEditor() {
  showEditor.value = false;
  editingId.value = null;
  formError.value = '';
  form.value = emptyForm();
}

function saveEditor() {
  const f = form.value;
  const name = f.name.trim();
  if (!name) {
    formError.value = '请填写课程名';
    return;
  }
  if (f.end < f.start) {
    formError.value = '结束节次不能早于开始节次';
    return;
  }
  let weeks: number[] | undefined;
  try {
    weeks = parseWeeks(f.weeksText);
  } catch (err) {
    formError.value = errorText(err) || '周次格式不正确';
    return;
  }
  const conflict = courses.value.some(
    (c) =>
      c.id !== editingId.value &&
      c.day === f.day &&
      c.start <= f.end &&
      c.end >= f.start &&
      weeksOverlap(c.weeks, weeks),
  );
  if (conflict) {
    formError.value = '这个时间段已经有课了（周次有重叠）';
    return;
  }
  const payload = {
    name,
    teacher: f.teacher.trim() || undefined,
    room: f.room.trim() || undefined,
    color: f.color,
    day: f.day,
    start: f.start,
    end: f.end,
    weeks,
  };
  if (editingId.value) {
    const id = editingId.value;
    courses.value = courses.value.map((c) => (c.id === id ? { ...c, ...payload } : c));
  } else {
    courses.value = [...courses.value, { id: createId(), ...payload }];
  }
  closeEditor();
}

function deleteEditing() {
  if (!editingId.value) return;
  if (!window.confirm('确定删除这门课程吗？')) return;
  courses.value = courses.value.filter((c) => c.id !== editingId.value);
  closeEditor();
}

// ---------- 导入教务课表 ----------

const showImport = ref(false);
const importLoading = ref(false);
const importError = ref('');
const importForm = ref({ username: '', password: '' });
const importSemesterStart = ref('');

function openImport() {
  importForm.value = { username: '', password: '' };
  importSemesterStart.value = settings.value.semesterStart ?? '';
  importError.value = '';
  showImport.value = true;
}

function closeImport() {
  if (importLoading.value) return;
  showImport.value = false;
  importForm.value.password = '';
  importSemesterStart.value = '';
  importError.value = '';
}

function normalizeImportSemesterStart() {
  if (!importSemesterStart.value) return;
  const normalized = normalizeToMonday(importSemesterStart.value);
  if (normalized) importSemesterStart.value = normalized;
}

function targetWeekForSemester(start: string): number {
  const info = getSemesterWeekInfo(start, now.value);
  if (info?.state === 'active' && info.week) return info.week;
  if (info?.state === 'before') return 1;
  if (info?.state === 'after') return MAX_WEEK;
  return viewWeek.value;
}

/**
 * 保存开学第一周周一并跳转到对应周次，再替换课程。
 * 用于教务导入和分享码导入两条链路。
 */
function applyImportedTimetable(
  nextCourses: Course[],
  semesterStartValue: string,
): boolean {
  const normalized = normalizeToMonday(semesterStartValue);
  if (!normalized) return false;
  now.value = new Date();
  const targetWeek = targetWeekForSemester(normalized);
  if (!saveCourses(nextCourses)) {
    showToast('保存课表失败：本地存储空间不足，请先清理壁纸或开屏图片');
    return false;
  }
  if (
    !persistSettings(
      { semesterStart: normalized, viewWeek: targetWeek },
      '保存开学第一周周一失败',
    )
  ) {
    saveCourses(courses.value);
    return false;
  }
  courses.value = nextCourses;
  return true;
}

async function submitImport() {
  importError.value = '';
  const username = importForm.value.username.trim();
  const password = importForm.value.password;
  if (!username || !password) {
    importError.value = '请填写学号和密码';
    return;
  }
  if (!importSemesterStart.value) {
    importError.value = '请先选择开学第一周周一（用于计算教学周和课程状态）';
    return;
  }
  const normalizedStart = normalizeToMonday(importSemesterStart.value);
  if (!normalizedStart) {
    importError.value = '开学第一周周一日期无效，请重新选择';
    return;
  }
  importSemesterStart.value = normalizedStart;
  if (!Capacitor.isNativePlatform()) {
    importError.value = '导入课表需要在安卓 App 内使用';
    return;
  }
  importLoading.value = true;
  try {
    const result = await JwxtImport.importTimetable({ username, password });
    let data: JwxtKbResponse;
    try {
      data = JSON.parse(result.data) as JwxtKbResponse;
    } catch {
      throw new Error('课表数据格式异常');
    }
    const summary = mapJwxtTimetable(data);
    if (!summary.courses.length) {
      throw new Error('没有可以导入的课程');
    }
    if (courses.value.length) {
      const ok = window.confirm(
        `导入 ${summary.courses.length} 门课程将覆盖当前课表的 ${courses.value.length} 门课程，继续吗？`,
      );
      if (!ok) return;
    }
    if (!applyImportedTimetable(summary.courses, normalizedStart)) {
      importError.value = '保存开学第一周周一失败，请稍后重试';
      return;
    }
    importForm.value.password = '';
    importSemesterStart.value = '';
    showImport.value = false;

    const parts = [
      `已导入 ${summary.courses.length} 门课程`,
      `开学第一周周一：${normalizedStart}`,
    ];
    if (summary.skipped) parts.push(`跳过 ${summary.skipped} 条异常记录`);
    if (summary.unknownWeeks) parts.push(`${summary.unknownWeeks} 条周次未识别，已按每周显示`);
    if (summary.practical) parts.push(`另有 ${summary.practical} 门实践课无固定时间，未导入`);
    showToast(parts.join('；'));
  } catch (err) {
    importError.value = errorText(err) || '导入失败，请稍后重试';
  } finally {
    importLoading.value = false;
  }
}

// ---------- 课表分享与分享码导入 ----------

const showShare = ref(false);
const showGuide = ref(false);
const showDiagnostics = ref(false);
const diagnosticsNote = ref('');

// ---------- 灵动岛 / 悬浮提醒（首次询问 + 外观设置） ----------

const showHudPrompt = ref(false);
const hudPromptBusy = ref(false);
const hudPromptError = ref('');
const hudStatus = ref<HudStatus>(createDefaultHudStatus());
const hudBusy = ref(false);
const hudError = ref('');
let hudPromptTimer: number | undefined;
// HUD 首次询问检查待执行：检查完成前也算启动弹层进行中，避免待弹更新抢先出现
let hudPromptCheckPending = false;
let guideAutoPending = false;
/** 与 HUD 提示文案保持一致：上课前 30 分钟开始显示胶囊/课前悬浮提醒 */
const HUD_LEAD_MINUTES = 30;

// ---------- 新版本摘要通知（原生后台检查 GitHub Release） ----------

const updateNotifyStatus = ref<UpdateNotifyStatus>(createDefaultUpdateNotifyStatus());
const updateNotifyBusy = ref(false);
const updateNotifyError = ref('');
let lastLoggedUpdateNotifyError = '';
let lastLoggedHudError = '';

// ---------- 右下角方形菜单：与底部页签同级，收纳导入/分享/学习/提醒/外观 ----------

interface DockMenuItem {
  id: 'import' | 'share' | 'reminders' | 'appearance' | 'guide' | 'diagnostics';
  label: string;
}

/**
 * 菜单项顺序按使用频率排：导入/分享最常用，外观与帮助靠后。
 * 学习已作为底部第三个页签，不再放进菜单；菜单列表只显示文字、竖向排列。
 * 用集中配置而不是散落的按钮，后续加功能只需往这里加一项。
 */
const dockMenuItems: DockMenuItem[] = [
  { id: 'import', label: '导入课表' },
  { id: 'share', label: '分享课表' },
  { id: 'reminders', label: '时间提醒' },
  { id: 'appearance', label: '外观' },
  { id: 'guide', label: '使用指导' },
  { id: 'diagnostics', label: '诊断反馈' },
];

const dockMenuOpen = ref(false);
const dockMenuEl = ref<HTMLElement | null>(null);
const dockMenuBtnEl = ref<HTMLButtonElement | null>(null);
let dockMenuFocusTimer: number | undefined;

function openDockMenu() {
  dockMenuOpen.value = true;
  if (dockMenuFocusTimer) window.clearTimeout(dockMenuFocusTimer);
  // 菜单打开后把焦点移到第一项，键盘/读屏用户可以直接选择
  dockMenuFocusTimer = window.setTimeout(() => {
    dockMenuFocusTimer = undefined;
    dockMenuEl.value?.querySelector<HTMLButtonElement>('button')?.focus();
  }, 30);
}

function closeDockMenu(restoreFocus = false) {
  if (dockMenuFocusTimer) {
    window.clearTimeout(dockMenuFocusTimer);
    dockMenuFocusTimer = undefined;
  }
  if (!dockMenuOpen.value) return;
  dockMenuOpen.value = false;
  if (restoreFocus) dockMenuBtnEl.value?.focus();
}

function toggleDockMenu() {
  if (dockMenuOpen.value) closeDockMenu(true);
  else openDockMenu();
}

function runDockAction(id: DockMenuItem['id']) {
  // 先收起菜单再执行动作，避免菜单浮层和弹窗叠在一起
  dockMenuOpen.value = false;
  diagnosticsNote.value = '';
  switch (id) {
    case 'import':
      openImport();
      break;
    case 'share':
      openShare('share');
      break;
    case 'reminders':
      openReminders();
      break;
    case 'appearance':
      openAppearance();
      break;
    case 'guide':
      showGuide.value = true;
      break;
    case 'diagnostics':
      showDiagnostics.value = true;
      break;
  }
}

/** 打开诊断面板；note 用于从学习页等位置带着上下文进来 */
function openDiagnostics(note = '') {
  dockMenuOpen.value = false;
  showAppearance.value = false;
  diagnosticsNote.value = note;
  showDiagnostics.value = true;
}

/** 「设置 → 使用指导」：随时回放基础引导，不改变已读状态判定（回放本身是用户主动行为） */
function playGuideFromAbout() {
  showAppearance.value = false;
  showGuide.value = true;
}

/** 学习页「反馈此问题」：关掉学习页，带着同步上下文打开诊断面板 */
function openLearningFeedback(note: string) {
  openDiagnostics(note);
}

// ---------- 灵动岛 / 悬浮提醒：首次询问与设置 ----------

async function refreshHudStatus() {
  try {
    const status = await getHudStatus();
    hudStatus.value = status;
    if (!status.needsOverlayPermission && hudError.value.includes('悬浮窗')) {
      hudError.value = '';
    }
    if (status.lastError && status.lastError !== lastLoggedHudError) {
      lastLoggedHudError = status.lastError;
      logDiagnostics('hud', 'warn', status.lastError, { code: 'hud-native-error' });
    }
  } catch {
    // 原生异常时保留上一次状态；HUD 是辅助能力，不能影响主流程
  }
}

function scheduleHudPromptCheck(delay = 500) {
  if (hudPromptTimer) window.clearTimeout(hudPromptTimer);
  // 非原生也调度：checkHudPrompt 会直接走 finally flush 待弹更新
  hudPromptCheckPending = true;
  hudPromptTimer = window.setTimeout(() => {
    hudPromptTimer = undefined;
    void checkHudPrompt();
  }, delay);
}

/**
 * 首次询问「是否启用灵动岛」：必须等开屏页和首次使用指导都关闭后再弹，
 * 并且只在原生记录 prompted=false 时弹一次；用户在弹层里点过任一按钮后不再主动询问。
 * 无论是否弹出询问，最终都尝试 flush 待弹更新；若弹出了询问，则等 skip/enable 关闭后再 flush。
 */
async function checkHudPrompt() {
  try {
    if (!isNativePlatform) return;
    if (
      showSplash.value ||
      showGuide.value ||
      guideAutoPending ||
      showHudPrompt.value
    ) {
      return;
    }
    await refreshHudStatus();
    // 已有更新弹窗时先不抢，等 closeUpdateModal 重新调度 HUD 询问
    if (
      showSplash.value ||
      showGuide.value ||
      guideAutoPending ||
      showHudPrompt.value ||
      showUpdate.value
    ) {
      return;
    }
    // 用户已经在设置里手动启用任意一项时，不再用首次询问打扰（同时视为已询问）
    if (hudStatus.value.islandEnabled || hudStatus.value.reminderEnabled) return;
    if (shouldPromptHud(hudStatus.value)) {
      hudPromptError.value = '';
      showHudPrompt.value = true;
      return;
    }
  } finally {
    // 先清 pending 再 flush：若 showHudPrompt 为 true，flushPendingAutoUpdate 会因启动弹层仍活跃而不抢弹更新
    hudPromptCheckPending = false;
    flushPendingAutoUpdate();
  }
}

function onGuideClosed() {
  guideAutoPending = false;
  if (guideTimer) {
    window.clearTimeout(guideTimer);
    guideTimer = undefined;
  }
  // 不直接 flush：由 checkHudPrompt 决定先弹 HUD 询问还是 flush 待弹更新
  scheduleHudPromptCheck(350);
}

async function enableHudFromPrompt(mode: 'system' | 'custom' = 'system') {
  if (hudPromptBusy.value) return;
  hudPromptBusy.value = true;
  hudPromptError.value = '';
  try {
    await markHudPrompted();
    // 系统实时胶囊/常驻通知需要通知权限；用户拒绝通知不阻塞后续授权
    try {
      await prepareNotificationPermission();
    } catch {
      // 用户拒绝通知时仍可继续
    }
    await setHudIslandMode(mode);
    let status = await setIslandEnabled(true);
    hudStatus.value = status;
    showHudPrompt.value = false;
    if (mode === 'custom' && status.needsOverlayPermission && !status.overlayAllowed) {
      const result = await requestOverlayPermission();
      hudStatus.value = await getHudStatus();
      if (!result.opened && !result.overlayAllowed && result.reason !== 'already_allowed') {
        hudPromptError.value =
          '无法打开系统悬浮窗权限页，请到「系统设置 → 应用 → 特殊应用权限 → 显示在其他应用的上层」中手动允许 ClassUp。';
        showHudPrompt.value = true;
      } else if (!result.overlayAllowed) {
        showToast('请在系统设置中允许“显示在其他应用的上层”，返回 App 后生效');
      }
    } else if (mode === 'system') {
      if (!status.liveUpdateSupported) {
        showToast('当前系统不支持系统实时胶囊，已开启常驻通知；可在外观中改用自定义悬浮胶囊');
      } else if (!status.promotedAllowed) {
        // 系统胶囊需要用户允许「实时更新」；打开系统设置页，返回后 getStatus 会重新 post 通知
        const result = await openHudLiveUpdateSettingsNative();
        if (result.opened) {
          showToast('请在系统设置中允许 ClassUp 的“实时更新”，返回后生效');
        } else {
          showToast('已开启系统实时胶囊；如未显示，请到系统通知设置中允许“实时更新”');
        }
      } else {
        showToast('系统实时胶囊已开启');
      }
    } else {
      showToast('自定义悬浮胶囊已开启');
    }
    await refreshHudStatus();
  } catch (err) {
    hudPromptError.value = errorText(err) || '开启实时胶囊失败，请稍后重试';
    logDiagnostics('hud', 'error', hudPromptError.value, { code: 'hud-enable-failed' });
    showHudPrompt.value = true;
  } finally {
    hudPromptBusy.value = false;
    // 开启流程结束（成功或失败）后再 flush 待弹更新；失败/权限未授予时 showHudPrompt 仍为 true，不会抢弹
    flushPendingAutoUpdate();
  }
}

async function skipHudPrompt() {
  if (hudPromptBusy.value) return;
  showHudPrompt.value = false;
  hudPromptError.value = '';
  try {
    hudStatus.value = await markHudPrompted();
  } catch {
    // 记录失败最多导致下次再问一次，不影响使用
  }
  flushPendingAutoUpdate();
}

/** 无锁内部悬浮窗授权流程：避免 toggleHudIsland / changeHudMode / toggleHudReminder 持锁调用时重入死锁。 */
async function openOverlayPermissionFlow() {
  const result = await requestOverlayPermission();
  if (!result.opened && !result.overlayAllowed && result.reason !== 'already_allowed') {
    hudError.value =
      '无法打开悬浮窗权限页，请到系统设置 → 应用 → 特殊应用权限 → 显示在其他应用的上层中手动允许 ClassUp。';
  } else if (!result.overlayAllowed) {
    showToast('请在系统设置中允许“显示在其他应用的上层”，返回 App 后生效');
  }
  await refreshHudStatus();
}

async function requestHudOverlay() {
  if (hudBusy.value) return;
  hudBusy.value = true;
  hudError.value = '';
  try {
    await openOverlayPermissionFlow();
  } catch (err) {
    hudError.value = errorText(err) || '打开悬浮窗权限设置失败';
    logDiagnostics('hud', 'error', hudError.value, { code: 'hud-overlay-settings-failed' });
  } finally {
    hudBusy.value = false;
  }
}

async function toggleHudIsland() {
  if (hudBusy.value) return;
  hudBusy.value = true;
  hudError.value = '';
  try {
    const next = !hudStatus.value.islandEnabled;
    if (next) {
      // 用户主动在设置中开启，等价于已回答首次询问，避免下次启动再弹
      try {
        await markHudPrompted();
      } catch {
        // 忽略：最多下次再询问一次
      }
      try {
        await prepareNotificationPermission();
      } catch {
        // 通知权限未授予时不阻塞悬浮窗/状态保存
      }
    }
    const status = await setIslandEnabled(next);
    hudStatus.value = status;
    if (next && status.needsOverlayPermission && !status.overlayAllowed) {
      await openOverlayPermissionFlow();
    } else if (next) {
      showToast(
        status.islandMode === 'system'
          ? status.liveUpdateSupported && !status.promotedAllowed
            ? '已开启系统实时胶囊；请在“系统实时更新设置”中允许实时更新'
            : '系统实时胶囊已开启'
          : '自定义悬浮胶囊已开启',
      );
    } else {
      showToast('实时胶囊已关闭');
    }
  } catch (err) {
    hudError.value = errorText(err) || '切换实时胶囊失败';
    logDiagnostics('hud', 'error', hudError.value, { code: 'hud-island-toggle-failed' });
  } finally {
    hudBusy.value = false;
  }
}

/** 切换胶囊样式：系统实时胶囊（Live Updates/厂商胶囊）与自定义悬浮胶囊；不改变总开关。 */
async function changeHudMode(mode: 'system' | 'custom') {
  if (hudBusy.value || hudStatus.value.islandMode === mode) return;
  hudBusy.value = true;
  hudError.value = '';
  try {
    try {
      await markHudPrompted();
    } catch {
      // 忽略
    }
    const wasEnabled = hudStatus.value.islandEnabled;
    const status = await setHudIslandMode(mode);
    hudStatus.value = status;
    if (wasEnabled && mode === 'custom' && status.needsOverlayPermission && !status.overlayAllowed) {
      await openOverlayPermissionFlow();
    } else if (mode === 'system') {
      if (!status.liveUpdateSupported) {
        showToast('当前系统不支持系统实时胶囊；可继续使用自定义悬浮胶囊');
      } else if (wasEnabled && !status.promotedAllowed) {
        showToast('已切换为系统胶囊；请在“系统实时更新设置”中允许实时更新');
      } else {
        showToast('已切换为系统实时胶囊');
      }
    } else {
      showToast('已切换为自定义悬浮胶囊');
    }
    await refreshHudStatus();
  } catch (err) {
    hudError.value = errorText(err) || '切换胶囊样式失败';
    logDiagnostics('hud', 'error', hudError.value, { code: 'hud-mode-toggle-failed' });
  } finally {
    hudBusy.value = false;
  }
}

/** 打开系统「实时更新 / Live updates」授权页；返回后刷新状态并重新 post 通知。 */
async function openHudLiveUpdateSettings() {
  if (hudBusy.value) return;
  hudBusy.value = true;
  hudError.value = '';
  try {
    const result = await openHudLiveUpdateSettingsNative();
    if (!result.opened) {
      hudError.value =
        '无法打开系统“实时更新”设置页，请到 系统设置 → 通知 → ClassUp 中查看/允许实时更新；或改用自定义悬浮胶囊。';
    } else {
      showToast('请在系统设置中允许 ClassUp 的“实时更新”，返回后生效');
    }
    await refreshHudStatus();
  } catch (err) {
    hudError.value = errorText(err) || '打开系统实时更新设置失败';
    logDiagnostics('hud', 'error', hudError.value, { code: 'hud-live-settings-failed' });
  } finally {
    hudBusy.value = false;
  }
}

async function toggleHudReminder() {
  if (hudBusy.value) return;
  hudBusy.value = true;
  hudError.value = '';
  try {
    const next = !hudStatus.value.reminderEnabled;
    if (next) {
      try {
        await markHudPrompted();
      } catch {
        // 忽略
      }
      try {
        await prepareNotificationPermission();
      } catch {
        // 通知未授权不阻塞悬浮窗授权
      }
    }
    const status = await setReminderEnabled(next);
    hudStatus.value = status;
    if (next && !status.overlayAllowed) {
      await openOverlayPermissionFlow();
    } else if (next) {
      showToast('课前悬浮提醒已开启');
    } else {
      showToast('课前悬浮提醒已关闭');
    }
  } catch (err) {
    hudError.value = errorText(err) || '切换悬浮提醒失败';
    logDiagnostics('hud', 'error', hudError.value, { code: 'hud-reminder-toggle-failed' });
  } finally {
    hudBusy.value = false;
  }
}

/** 记录「测试胶囊」失败：写入可见错误并落诊断（不抛出，避免打断 HUD 其他流程）。 */
function failHudCapsuleTest(
  message: string,
  extra?: Record<string, string | number | boolean>,
) {
  hudError.value = message;
  logDiagnostics('hud', 'error', message, {
    code: 'hud-capsule-test-failed',
    ...(extra ? { extra } : {}),
  });
}

/**
 * 「测试胶囊」：按当前胶囊样式触发一条示例提醒，用于确认权限是否完整。
 * - system：先申请通知权限，再调原生发系统胶囊/常驻通知（约 15 秒）；
 * - custom：调原生弹自定义悬浮胶囊（约 12 秒）；缺悬浮窗权限时引导授权后重试。
 */
async function runHudCapsuleTest() {
  if (hudBusy.value) return;
  hudBusy.value = true;
  hudError.value = '';
  const mode = hudStatus.value.islandMode;
  const unsupportedSystemMessage =
    '当前系统不支持系统实时胶囊（需要 Android 16+ 或厂商适配），无法发送测试胶囊；可切换到「自定义悬浮」后再测试。';
  const notificationsMessage = '通知权限未开启，请在系统设置中允许 ClassUp 发送通知后再测试。';
  const overlayMessage =
    mode === 'custom'
      ? '测试悬浮胶囊需要「显示在其他应用的上层」权限，授权后请再点一次「测试胶囊」。'
      : '测试胶囊需要「显示在其他应用的上层」权限，授权后请再点一次「测试胶囊」。';
  try {
    if (mode === 'system') {
      if (!hudStatus.value.liveUpdateSupported) {
        failHudCapsuleTest(unsupportedSystemMessage, { mode, reason: 'unsupported' });
        return;
      }
      try {
        await prepareNotificationPermission();
      } catch (err) {
        failHudCapsuleTest(errorText(err) || notificationsMessage, {
          mode,
          reason: 'notifications_disabled',
        });
        return;
      }
      const result = await testHudCapsuleNative('system');
      if (result.shown) {
        if (result.promotedAllowed) {
          showToast(
            result.mode === 'custom'
              ? '已弹出测试悬浮胶囊，约 12 秒后消失'
              : '已发送测试胶囊，约 15 秒后消失；请留意屏幕顶部',
          );
        } else {
          // 未允许「实时更新」时系统可能只显示普通通知，不会显示为系统胶囊。
          const message =
            '测试胶囊已发送（约 15 秒），但系统未允许本应用的「实时更新」，可能只显示普通通知；请点「系统实时更新设置」允许实时更新后再试。';
          hudError.value = message;
          showToast('已发送测试胶囊（约 15 秒），但系统未允许实时更新');
          logDiagnostics('hud', 'error', message, {
            code: 'hud-capsule-test-failed',
            extra: { mode, reason: 'promoted_not_allowed' },
          });
        }
        return;
      }
      if (result.reason === 'notifications_disabled' || !result.notificationsEnabled) {
        failHudCapsuleTest(notificationsMessage, { mode, reason: 'notifications_disabled' });
      } else if (result.reason === 'unsupported' || !result.liveUpdateSupported) {
        failHudCapsuleTest(unsupportedSystemMessage, { mode, reason: 'unsupported' });
      } else if (
        result.reason === 'promoted_not_allowed' ||
        result.reason === 'not_promoted' ||
        !result.promotedAllowed
      ) {
        failHudCapsuleTest(
          '系统未允许本应用的「实时更新」，无法显示系统胶囊；请点「系统实时更新设置」允许实时更新后再试。',
          { mode, reason: 'promoted_not_allowed' },
        );
      } else if (result.needsOverlayPermission || result.reason === 'no_overlay_permission') {
        await openOverlayPermissionFlow();
        failHudCapsuleTest(hudError.value || overlayMessage, {
          mode,
          reason: 'needs_overlay_permission',
        });
      } else {
        failHudCapsuleTest('测试胶囊未能显示，请检查通知权限与系统实时更新设置后重试。', {
          mode,
          reason: result.reason || 'not_shown',
        });
      }
      return;
    }

    const result = await testHudCapsuleNative('custom');
    if (result.needsOverlayPermission || result.reason === 'no_overlay_permission') {
      await openOverlayPermissionFlow();
      failHudCapsuleTest(hudError.value || overlayMessage, {
        mode,
        reason: 'needs_overlay_permission',
      });
      return;
    }
    if (result.reason === 'unsupported') {
      failHudCapsuleTest('当前设备不支持自定义悬浮胶囊，无法发送测试胶囊。', {
        mode,
        reason: 'unsupported',
      });
      return;
    }
    if (result.reason === 'notifications_disabled') {
      failHudCapsuleTest(notificationsMessage, { mode, reason: 'notifications_disabled' });
      return;
    }
    if (result.shown) {
      showToast(
        result.mode === 'system'
          ? '已发送测试胶囊，约 15 秒后消失；请留意屏幕顶部'
          : '已弹出测试悬浮胶囊，约 12 秒后消失',
      );
      return;
    }
    if (!result.notificationsEnabled) {
      failHudCapsuleTest(notificationsMessage, { mode, reason: 'notifications_disabled' });
      return;
    }
    failHudCapsuleTest('测试悬浮胶囊未能显示，请确认已授予悬浮窗权限后重试。', {
      mode,
      reason: result.reason || 'not_shown',
    });
  } catch (err) {
    failHudCapsuleTest(errorText(err) || '测试胶囊失败，请稍后重试', { mode });
  } finally {
    hudBusy.value = false;
  }
}

// ---------- 新版本摘要通知：原生后台检查 GitHub Release ----------

let lastManualCheckedAt = 0;
let manualCheckPending = false;
let lastForcedBgVersion = '';
let lastForcedBgAt = 0;
let pendingAutoUpdateModal = false;

function isStartupModalActive(): boolean {
  return (
    showSplash.value ||
    showGuide.value ||
    guideAutoPending ||
    showHudPrompt.value ||
    hudPromptCheckPending
  );
}

function flushPendingAutoUpdate() {
  if (pendingAutoUpdateModal && updateRelease.value && !isStartupModalActive()) {
    pendingAutoUpdateModal = false;
    showUpdate.value = true;
  }
}

async function initializeUpdateNotify() {
  const enabled = settings.value.updateNotifyEnabled ?? true;
  const interval = settings.value.updateNotifyIntervalHours ?? 12;
  updateNotifyStatus.value = await configureUpdateNotify({
    currentVersion: appVersion,
    enabled,
    intervalHours: interval,
  });
  await maybeShowUpdateFromBackgroundCheck();
}

async function refreshUpdateNotifyStatus(options: { skipAutoPrompt?: boolean } = {}) {
  const status = await getUpdateNotifyStatus();
  updateNotifyStatus.value = status;
  if (status.lastError && status.lastError !== lastLoggedUpdateNotifyError) {
    lastLoggedUpdateNotifyError = status.lastError;
    logDiagnostics('update', 'warn', status.lastError, { code: 'update-background-failed' });
  }
  if (!options.skipAutoPrompt) {
    await maybeShowUpdateFromBackgroundCheck();
  }
}

/**
 * 原生后台检查发现新版本后会发通知；用户点通知回到 App 时，即使 24 小时自动检查窗口
 * 还没到，也拉取一次完整更新说明（带节流防失败循环，已点过「稍后再说」的版本不再弹）。
 */
async function maybeShowUpdateFromBackgroundCheck(fromNotificationTap = false) {
  const latest = updateNotifyStatus.value.lastResultVersion;
  if (!latest || !isNewerVersion(latest, appVersion)) return;
  const cache = loadUpdateCache();
  if (!fromNotificationTap && cache.dismissedVersion === latest) return;
  if (showUpdate.value || updateChecking.value) return;
  const nowMs = Date.now();
  if (
    !fromNotificationTap &&
    lastForcedBgVersion === latest &&
    nowMs >= lastForcedBgAt &&
    nowMs - lastForcedBgAt < MANUAL_CHECK_COOLDOWN_MS
  ) {
    return;
  }
  lastForcedBgVersion = latest;
  lastForcedBgAt = nowMs;
  await runUpdateCheck(fromNotificationTap ? 'manual' : 'auto', { force: true });
}

async function toggleUpdateNotify() {
  if (updateNotifyBusy.value) return;
  updateNotifyBusy.value = true;
  updateNotifyError.value = '';
  try {
    const currentEnabled = isNativePlatform
      ? updateNotifyStatus.value.enabled
      : (settings.value.updateNotifyEnabled ?? true);
    const next = !currentEnabled;
    if (!persistSettings({ updateNotifyEnabled: next }, '保存新版本通知设置失败')) return;
    if (next) {
      try {
        await prepareNotificationPermission();
      } catch {
        // 通知权限未开启时保留开关，界面提示去开启；原生的后台检查仍会继续
      }
    }
    updateNotifyStatus.value = await setUpdateNotifyEnabled(next);
  } catch (err) {
    updateNotifyError.value = errorText(err) || '切换新版本通知失败';
  } finally {
    updateNotifyBusy.value = false;
  }
}

async function changeUpdateNotifyInterval(event: Event) {
  const select = event.target as HTMLSelectElement;
  const value = Number(select.value);
  if (value !== 6 && value !== 12 && value !== 24) return;
  if (
    !persistSettings({ updateNotifyIntervalHours: value }, '保存检查周期失败')
  ) {
    select.value = String(updateNotifyStatus.value.intervalHours);
    return;
  }
  updateNotifyBusy.value = true;
  updateNotifyError.value = '';
  try {
    updateNotifyStatus.value = await configureUpdateNotify({
      currentVersion: appVersion,
      enabled: settings.value.updateNotifyEnabled ?? true,
      intervalHours: value,
    });
  } catch (err) {
    updateNotifyError.value = errorText(err) || '保存检查周期失败';
  } finally {
    updateNotifyBusy.value = false;
  }
}

async function openUpdateNotifySettings() {
  try {
    await openNotificationSettings();
    await refreshUpdateNotifyStatus();
  } catch {
    // 打不开系统设置时保持当前提示，用户可手动到系统设置中开启
  }
}

function onDockMenuKeydown(event: KeyboardEvent) {
  if (!dockMenuOpen.value) return;
  if (event.key === 'Escape') {
    event.preventDefault();
    closeDockMenu(true);
    return;
  }
  if (event.key !== 'ArrowDown' && event.key !== 'ArrowUp') return;
  const buttons = Array.from(
    dockMenuEl.value?.querySelectorAll<HTMLButtonElement>('button') ?? [],
  );
  if (!buttons.length) return;
  const index = buttons.indexOf(document.activeElement as HTMLButtonElement);
  const delta = event.key === 'ArrowDown' ? 1 : -1;
  const next = (index + delta + buttons.length) % buttons.length;
  event.preventDefault();
  buttons[next].focus();
}
const shareMode = ref<'share' | 'import'>('share');
const shareTextValue = ref('');
const shareError = ref('');
const shareBusy = ref(false);
const shareScanBusy = ref(false);
const shareQrVisible = ref(false);
const shareQrLoading = ref(false);
const shareQrBusy = ref(false);
const shareQrDataUrl = ref('');
const shareQrText = ref('');
const shareQrError = ref('');
const shareQrSuggestion = ref('');
const shareImportInput = ref('');
const shareImportError = ref('');
const shareImportPreview = ref<SharedTimetable | null>(null);
const shareImportStart = ref('');

function refreshShareText() {
  shareError.value = '';
  if (!courses.value.length) {
    shareTextValue.value = '';
    return;
  }
  try {
    shareTextValue.value = buildShareText({
      courses: courses.value,
      semesterStart: semesterStart.value,
    });
  } catch (err) {
    shareTextValue.value = '';
    shareError.value = errorText(err) || '生成分享内容失败';
  }
}

function openShare(mode: 'share' | 'import' = 'share') {
  showShare.value = true;
  shareMode.value = mode;
  shareError.value = '';
  shareBusy.value = false;
  shareImportInput.value = '';
  shareImportError.value = '';
  shareImportPreview.value = null;
  shareImportStart.value = '';
  shareQrVisible.value = false;
  shareQrLoading.value = false;
  shareQrBusy.value = false;
  shareQrDataUrl.value = '';
  shareQrText.value = '';
  shareQrError.value = '';
  shareQrSuggestion.value = '';
  refreshShareText();
}

function closeShare() {
  showShare.value = false;
  shareError.value = '';
  shareImportError.value = '';
  shareImportPreview.value = null;
  shareImportInput.value = '';
  shareImportStart.value = '';
  shareQrVisible.value = false;
  shareQrLoading.value = false;
  shareQrBusy.value = false;
  shareQrDataUrl.value = '';
  shareQrText.value = '';
  shareQrError.value = '';
  shareQrSuggestion.value = '';
}

function switchShareMode(mode: 'share' | 'import') {
  shareMode.value = mode;
  if (mode === 'share' && !shareTextValue.value) refreshShareText();
}

function openShareFromImport() {
  if (importLoading.value) return;
  showImport.value = false;
  importForm.value.password = '';
  importError.value = '';
  importSemesterStart.value = '';
  openShare('import');
}

function selectShareText(event: FocusEvent) {
  const el = event.target as HTMLTextAreaElement | null;
  el?.select();
}

async function copyShareText() {
  if (!shareTextValue.value) refreshShareText();
  if (!shareTextValue.value) {
    shareError.value = shareError.value || '当前没有可分享的课程';
    return;
  }
  try {
    await writeClipboard(shareTextValue.value, '.share-text');
    shareError.value = '';
    showToast('分享内容已复制');
  } catch {
    shareError.value = '复制失败，请长按文本框手动复制';
  }
}

async function writeClipboard(text: string, fallbackSelector?: string): Promise<void> {
  if (navigator.clipboard?.writeText) {
    try {
      await navigator.clipboard.writeText(text);
      return;
    } catch {
      // Android WebView 下 clipboard API 拒绝时继续走 execCommand 兜底
    }
  }
  const existing = fallbackSelector
    ? document.querySelector<HTMLTextAreaElement>(fallbackSelector)
    : null;
  if (existing) {
    existing.focus();
    existing.select();
    if (document.execCommand('copy')) return;
  }
  const el = document.createElement('textarea');
  el.value = text;
  el.setAttribute('readonly', '');
  el.style.position = 'fixed';
  el.style.opacity = '0';
  document.body.appendChild(el);
  el.focus();
  el.select();
  const ok = document.execCommand('copy');
  document.body.removeChild(el);
  if (!ok) throw new Error('copy failed');
}

let shareQrSeq = 0;

async function generateShareQr() {
  const token = ++shareQrSeq;
  shareQrError.value = '';
  shareQrSuggestion.value = '';
  if (!courses.value.length) {
    shareQrDataUrl.value = '';
    shareQrText.value = '';
    shareQrError.value = '当前没有可分享的课程';
    return;
  }
  shareQrLoading.value = true;
  try {
    const result = await renderShareQrForTimetable({
      courses: courses.value,
      semesterStart: semesterStart.value,
    });
    if (token !== shareQrSeq || !showShare.value || !shareQrVisible.value) return;
    if (!result.ok) {
      shareQrDataUrl.value = '';
      shareQrText.value = '';
      shareQrError.value = result.error;
      shareQrSuggestion.value =
        result.suggestion ?? '可以改用文本分享或系统分享。';
    } else {
      shareQrDataUrl.value = result.dataUrl;
      shareQrText.value = result.text;
    }
  } catch (err) {
    if (token !== shareQrSeq || !showShare.value || !shareQrVisible.value) return;
    shareQrDataUrl.value = '';
    shareQrText.value = '';
    shareQrError.value = errorText(err) || '生成二维码失败，请改用文本分享';
  } finally {
    if (token === shareQrSeq) {
      shareQrLoading.value = false;
    }
  }
}

async function toggleShareQr() {
  if (shareQrVisible.value) {
    shareQrVisible.value = false;
    return;
  }
  shareQrVisible.value = true;
  await generateShareQr();
}

async function copyQrText() {
  if (!shareQrText.value) return;
  try {
    await writeClipboard(shareQrText.value);
    shareQrError.value = '';
    showToast('二维码分享文本已复制');
  } catch {
    shareQrError.value = '复制失败，请稍后重试或改用文本分享';
  }
}

async function shareQrImageAction() {
  if (!shareQrDataUrl.value || shareQrBusy.value) return;
  shareQrBusy.value = true;
  shareQrError.value = '';
  shareQrSuggestion.value = '';
  try {
    await shareQrImageNative(shareQrDataUrl.value, '分享课表二维码');
  } catch (err) {
    shareQrError.value = errorText(err) || '分享二维码图片失败';
  } finally {
    shareQrBusy.value = false;
  }
}

async function scanShareImport() {
  if (shareScanBusy.value) return;
  shareImportError.value = '';
  shareScanBusy.value = true;
  try {
    const text = await scanQrCode('将课表二维码放入取景框内');
    shareImportInput.value = text;
    parseShareImport();
  } catch (err) {
    const message = errorText(err) || '扫码失败，请重试';
    if (!message.includes('已取消')) {
      shareImportError.value = message;
    }
  } finally {
    shareScanBusy.value = false;
  }
}

async function shareCurrentTimetable() {
  if (!shareTextValue.value) refreshShareText();
  if (!shareTextValue.value) {
    shareError.value = shareError.value || '当前没有可分享的课程';
    return;
  }
  shareError.value = '';
  shareBusy.value = true;
  try {
    await shareTimetableText(shareTextValue.value, '分享课表');
  } catch (err) {
    if (err instanceof Error && err.name === 'AbortError') return;
    shareError.value = errorText(err) || '系统分享不可用，请手动复制上方分享内容';
  } finally {
    shareBusy.value = false;
  }
}

function onShareImportInput() {
  shareImportError.value = '';
  shareImportPreview.value = null;
}

function parseShareImport() {
  shareImportError.value = '';
  shareImportPreview.value = null;
  try {
    const result = parseShareInput(shareImportInput.value);
    shareImportPreview.value = result;
    const start = result.semesterStart ?? '';
    shareImportStart.value = start ? normalizeToMonday(start) ?? start : '';
  } catch (err) {
    shareImportError.value = errorText(err) || '分享码解析失败';
  }
}

function normalizeShareImportStart() {
  if (!shareImportStart.value) return;
  const normalized = normalizeToMonday(shareImportStart.value);
  if (normalized) shareImportStart.value = normalized;
  shareImportError.value = '';
}

function confirmShareImport() {
  const preview = shareImportPreview.value;
  if (!preview) {
    shareImportError.value = '请先解析分享码';
    return;
  }
  if (!shareImportStart.value) {
    shareImportError.value = '请选择开学第一周周一后再导入';
    return;
  }
  const normalizedStart = normalizeToMonday(shareImportStart.value);
  if (!normalizedStart) {
    shareImportError.value = '开学第一周周一日期无效，请重新选择';
    return;
  }
  shareImportStart.value = normalizedStart;
  if (courses.value.length) {
    const ok = window.confirm(
      `导入 ${preview.courses.length} 门分享课程将覆盖当前课表的 ${courses.value.length} 门课程，继续吗？`,
    );
    if (!ok) return;
  }
  if (!applyImportedTimetable(preview.courses, normalizedStart)) {
    shareImportError.value = '保存开学第一周周一失败，请稍后重试';
    return;
  }
  closeShare();
  showToast(
    `已导入分享课表 ${preview.courses.length} 门课程；开学第一周周一：${normalizedStart}`,
  );
}

// ---------- 时间提醒 ----------

function defaultReminderDatetime(): string {
  const date = new Date(Date.now() + 60 * 60 * 1000);
  date.setSeconds(0, 0);
  return toLocalDateTimeInput(date);
}

const showReminders = ref(false);
const reminders = ref<Reminder[]>(loadReminders());

watch(
  reminders,
  (list) => {
    if (!saveReminders(list)) {
      showToast('保存提醒失败：本地存储空间不足，请先清理壁纸或开屏图片');
    }
  },
  { deep: true },
);

const reminderLoading = ref(false);
const reminderError = ref('');
const reminderNotice = ref('');
const reminderForm = ref<{ title: string; datetime: string; repeat: ReminderRepeat }>({
  title: '',
  datetime: defaultReminderDatetime(),
  repeat: 'none',
});

let timeZoneName = '';
try {
  timeZoneName = Intl.DateTimeFormat().resolvedOptions().timeZone || '';
} catch {
  timeZoneName = '';
}

const sortedReminders = computed(() => {
  const currentNow = now.value;
  return [...reminders.value].sort(
    (a, b) => nextTriggerDate(a, currentNow).getTime() - nextTriggerDate(b, currentNow).getTime(),
  );
});

/**
 * 把时间提醒列表同步给原生：到点时仍由系统通知提醒，同时若已开启胶囊/悬浮提醒，
 * 原生会在系统胶囊或悬浮卡片中一并展示。
 * 仅原生调用；失败只记诊断，不影响本地提醒与系统通知。
 */
async function syncRemindersToHudCapsules() {
  if (!isNativePlatform) return;
  try {
    await syncHudReminderCapsulesNative(
      reminders.value.map((r) => ({
        id: r.id,
        title: r.title,
        datetime: r.datetime,
        repeat: r.repeat,
      })),
    );
  } catch (err) {
    logDiagnostics('hud', 'warn', errorText(err) || '同步时间提醒胶囊失败', {
      code: 'hud-reminder-capsule-sync-failed',
    });
  }
}

function openReminders() {
  reminderError.value = '';
  reminderNotice.value = '';
  const currentInput = parseReminderDate(reminderForm.value.datetime);
  if (!currentInput || currentInput.getTime() <= Date.now()) {
    reminderForm.value.datetime = defaultReminderDatetime();
  }
  showReminders.value = true;
  void migrateReminderSchedules(reminders.value);
}

function closeReminders() {
  showReminders.value = false;
}

function newNotificationId(): number {
  let id = 0;
  do {
    // 限定在 1..1,000,000,000，与原生固定通知 ID（0x48554431 / 0x554E4F54）彻底隔离不重叠
    id = Math.floor(Math.random() * 1_000_000_000) + 1;
  } while (reminders.value.some((r) => r.notificationId === id));
  return id;
}

function hasExpired(reminder: Reminder): boolean {
  if (reminder.repeat !== 'none') return false;
  const date = parseReminderDate(reminder.datetime);
  return date !== null && date.getTime() <= now.value.getTime();
}

function reminderTimeText(reminder: Reminder): string {
  const date = parseReminderDate(reminder.datetime);
  if (!date) return reminder.datetime;
  const pad = (n: number) => String(n).padStart(2, '0');
  const time = `${pad(date.getHours())}:${pad(date.getMinutes())}`;
  if (reminder.repeat === 'daily') return `每天 ${time}`;
  if (reminder.repeat === 'weekly') {
    const weekdayNames = ['日', '一', '二', '三', '四', '五', '六'];
    return `每周${weekdayNames[date.getDay()]} ${time}`;
  }
  return `${date.getMonth() + 1}月${date.getDate()}日 ${time}${hasExpired(reminder) ? '（已过期）' : ''}`;
}

async function addReminder() {
  reminderError.value = '';
  reminderNotice.value = '';
  const title = reminderForm.value.title.trim();
  const datetime = reminderForm.value.datetime;
  const repeat = reminderForm.value.repeat;
  if (!title) {
    reminderError.value = '请填写提醒内容';
    return;
  }
  const date = parseReminderDate(datetime);
  if (!date) {
    reminderError.value = '请选择提醒时间';
    return;
  }
  if (repeat === 'none' && date.getTime() <= Date.now()) {
    reminderError.value = '一次性的提醒时间需要晚于现在';
    return;
  }
  reminderLoading.value = true;
  try {
    await prepareNotificationPermission();
    if (repeat === 'none' && date.getTime() <= Date.now()) {
      reminderError.value = '一次性的提醒时间已过，请重新选择';
      return;
    }
    const reminder: Reminder = {
      id: createId(),
      title,
      datetime,
      repeat,
      notificationId: newNotificationId(),
    };
    const outcome = await scheduleReminder(reminder);
    const nextList = [...reminders.value, reminder];
    if (!saveReminders(nextList)) {
      await cancelReminderNotification(reminder.notificationId);
      reminderError.value = '保存提醒失败：本地存储空间不足，请先清理壁纸或开屏图片';
      return;
    }
    reminders.value = nextList;
    reminderForm.value = {
      title: '',
      datetime: defaultReminderDatetime(),
      repeat: 'none',
    };
    reminderNotice.value = outcome.warning
      ? '已添加提醒，但精确闹钟权限未开启，触发时间可能延迟几分钟'
      : '已添加提醒';
    void migrateReminderSchedules(reminders.value);
    void syncRemindersToHudCapsules();
  } catch (err) {
    reminderError.value = errorText(err) || '添加提醒失败';
  } finally {
    reminderLoading.value = false;
  }
}

async function removeReminder(reminder: Reminder) {
  reminders.value = reminders.value.filter((r) => r.id !== reminder.id);
  await cancelReminderNotification(reminder.notificationId);
  void syncRemindersToHudCapsules();
}

// ---------- 检查更新 ----------

async function runUpdateCheck(
  source: 'manual' | 'auto',
  options: { force?: boolean } = {},
) {
  if (updateChecking.value) return;
  const cache = loadUpdateCache();
  const now = Date.now();
  const nativeStatus = updateNotifyStatus.value;
  // GitHub 未认证 API 按 IP 限流（约 60 次/小时）。三重限流：
  // 1) 被 403/429 后按 Retry-After / X-RateLimit-Reset 退避（JS 缓存与原生状态取较晚者）；
  // 2) 手动检查 5 分钟冷却（JS 缓存 + 原生 lastCheckAt 共享，重启后仍生效）；
  // 3) 自动检查 24 小时一次，且原生后台 24 小时内检查过时不再重复请求。
  const backoffUntil = Math.max(
    cache.rateLimitedUntil ?? 0,
    nativeStatus.rateLimitedUntil ?? 0,
  );
  if (backoffUntil > now) {
    if (source === 'manual') {
      const minutes = Math.max(1, Math.ceil((backoffUntil - now) / 60_000));
      updateStatusFailed.value = true;
      updateStatusText.value = `GitHub 请求已限流，请约 ${minutes} 分钟后再试`;
    }
    return;
  }
  if (source === 'manual' && !options.force) {
    // 取最近一次手动检查、JS 缓存检查、原生后台检查时间，重启后仍生效；
    // 忽略未来时间戳（时钟回拨），避免冷却被永久锁死。
    const cacheCheckedAt = cache.lastCheckedAt ?? 0;
    const nativeCheckedAt = nativeStatus.lastCheckAt ?? 0;
    const lastAnyCheckAt = Math.max(
      lastManualCheckedAt > 0 && lastManualCheckedAt <= now ? lastManualCheckedAt : 0,
      cacheCheckedAt > 0 && cacheCheckedAt <= now ? cacheCheckedAt : 0,
      nativeCheckedAt > 0 && nativeCheckedAt <= now ? nativeCheckedAt : 0,
    );
    if (lastAnyCheckAt > 0 && now - lastAnyCheckAt < MANUAL_CHECK_COOLDOWN_MS) {
      const seconds = Math.max(
        1,
        Math.ceil((MANUAL_CHECK_COOLDOWN_MS - (now - lastAnyCheckAt)) / 1000),
      );
      updateStatusFailed.value = false;
      updateStatusText.value = `检查过于频繁，请 ${seconds} 秒后再试`;
      return;
    }
  }
  if (source === 'auto' && !options.force) {
    if (!shouldAutoCheck(cache, now)) return;
    // 原生后台已检查过（24h 内）就不再重复访问 GitHub；若原生发现新版本，
    // maybeShowUpdateFromBackgroundCheck 会以 force 方式拉取完整说明。
    if (
      nativeStatus.lastCheckAt > 0 &&
      now >= nativeStatus.lastCheckAt &&
      now - nativeStatus.lastCheckAt < AUTO_CHECK_INTERVAL_MS
    ) {
      return;
    }
  }

  updateChecking.value = true;
  if (source === 'manual') {
    updateStatusFailed.value = false;
    updateStatusText.value = '正在检查更新…';
  }

  try {
    const result = await checkForUpdate(appVersion);
    const checkedAt = Date.now();
    if (source === 'manual') {
      lastManualCheckedAt = checkedAt;
    }
    saveUpdateCache({
      ...cache,
      lastCheckedAt: checkedAt,
      rateLimitedUntil: undefined,
    });
    if (result.hasUpdate) {
      updateRelease.value = result.release;
      updateOpenError.value = '';
      if (source === 'manual') {
        updateStatusText.value = `发现新版本 v${result.release.version}`;
      }
      if (source === 'manual') {
        pendingAutoUpdateModal = false;
        showUpdate.value = true;
      } else if (cache.dismissedVersion !== result.release.version) {
        if (isStartupModalActive()) {
          pendingAutoUpdateModal = true;
        } else {
          showUpdate.value = true;
        }
      }
    } else if (source === 'manual') {
      updateStatusFailed.value = false;
      updateStatusText.value = `当前已是最新版本 v${appVersion}`;
      updateRelease.value = null;
    }
  } catch (err) {
    // 自动检查失败保持静默；手动检查展示原因；纯网络失败不锁死手动 5 分钟冷却
    const rateLimited = err instanceof UpdateRateLimitError;
    if (source === 'auto' || rateLimited) {
      const failedAt = Date.now();
      // 自动检查失败只记 lastAttemptAt 用于 24h 自动节流，不写 lastCheckedAt，
      // 否则会占用手动 5 分钟冷却；被限流时两者都写，退避与冷却共同生效。
      saveUpdateCache({
        ...cache,
        ...(source === 'auto' ? { lastAttemptAt: failedAt } : {}),
        ...(source === 'manual' && rateLimited ? { lastCheckedAt: failedAt } : {}),
        ...(rateLimited ? { rateLimitedUntil: err.retryAt } : {}),
      });
    }
    logDiagnostics('update', 'warn', errorText(err) || '检查更新失败', {
      code: rateLimited ? 'update-rate-limited' : 'update-check-failed',
      extra: { source, rateLimited },
    });
    if (source === 'manual') {
      updateStatusFailed.value = true;
      if (rateLimited) {
        const minutes = Math.max(1, Math.ceil((err.retryAt - Date.now()) / 60_000));
        updateStatusText.value = `GitHub 请求过于频繁，请约 ${minutes} 分钟后再试`;
      } else {
        updateStatusText.value =
          errorText(err) || '检查更新失败，请稍后重试';
      }
    }
  } finally {
    updateChecking.value = false;
  }
}

function checkUpdatesManually() {
  if (manualCheckPending || updateChecking.value) return;
  manualCheckPending = true;
  // 先同步原生后台状态（跳过自动抢弹窗，避免提前写入缓存把手动点击反锁 5 分钟）
  void (async () => {
    try {
      await refreshUpdateNotifyStatus({ skipAutoPrompt: true });
      await runUpdateCheck('manual');
    } finally {
      manualCheckPending = false;
    }
  })();
}

function autoCheckForUpdates() {
  // 先刷新原生后台检查状态，避免 App 回前台时与刚完成的后台检查重复请求 GitHub
  void (async () => {
    await refreshUpdateNotifyStatus();
    await runUpdateCheck('auto');
  })();
}

function closeUpdateModal() {
  if (updateRelease.value) {
    const cache = loadUpdateCache();
    saveUpdateCache({
      ...cache,
      dismissedVersion: updateRelease.value.version,
    });
  }
  showUpdate.value = false;
  updateOpenError.value = '';
  // 更新弹窗关闭后继续执行可能被它挡住的 HUD 首次询问（非原生/已询问会自动空跑）
  scheduleHudPromptCheck(250);
}

async function openUpdateLink(url: string | null | undefined) {
  if (!url) return;
  updateOpenError.value = '';
  try {
    await openExternalUrl(url);
  } catch (err) {
    updateOpenError.value =
      errorText(err) || '无法打开链接，请稍后重试';
  }
}

function downloadUpdate() {
  void openUpdateLink(updateRelease.value?.apkUrl);
}

function openReleasePage() {
  void openUpdateLink(updateRelease.value?.htmlUrl);
}

function openFallbackUpdate() {
  void openUpdateLink(FALLBACK_UPDATE.url);
}

async function copyFallbackPassword() {
  try {
    if (!navigator.clipboard?.writeText) {
      throw new Error('剪贴板不可用');
    }
    await navigator.clipboard.writeText(FALLBACK_UPDATE.password);
    showToast(`蓝奏云提取码已复制：${FALLBACK_UPDATE.password}`);
  } catch {
    // WebView 或浏览器剪贴板不可用时，至少把提取码显示出来，方便手动输入
    showToast(`蓝奏云提取码：${FALLBACK_UPDATE.password}`);
  }
}

// ---------- 外观：壁纸与主题色 ----------

const showAppearance = ref(false);
const appearanceError = ref('');
const wallpaperLoading = ref(false);
const wallpaperInput = ref<HTMLInputElement | null>(null);
const splashLoading = ref(false);
const splashInput = ref<HTMLInputElement | null>(null);
const widgetRefreshStatus = ref<WidgetRefreshStatus | null>(null);
const widgetPrecisionBusy = ref(false);
const widgetPrecisionError = ref('');

function openAppearance() {
  appearanceError.value = '';
  updateStatusText.value = '';
  updateStatusFailed.value = false;
  updateOpenError.value = '';
  updateNotifyError.value = '';
  hudError.value = '';
  widgetPrecisionError.value = '';
  void refreshWidgetPrecisionStatus();
  void refreshHudStatus();
  void refreshUpdateNotifyStatus({ skipAutoPrompt: true });
  showAppearance.value = true;
}

function closeAppearance() {
  if (wallpaperLoading.value || splashLoading.value) return;
  showAppearance.value = false;
  appearanceError.value = '';
}

function pickWallpaper() {
  if (wallpaperLoading.value) return;
  wallpaperInput.value?.click();
}

async function onWallpaperChange(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) return;
  appearanceError.value = '';
  wallpaperLoading.value = true;
  try {
    const dataUrl = await compressImageFile(file);
    if (!saveWallpaper(dataUrl)) {
      throw new Error('图片太大，保存失败，请换一张更小的图片');
    }
    wallpaper.value = dataUrl;
  } catch (err) {
    appearanceError.value = errorText(err) || '处理图片失败';
  } finally {
    wallpaperLoading.value = false;
  }
}

function removeWallpaper() {
  if (!wallpaper.value) return;
  if (!saveWallpaper(undefined)) {
    appearanceError.value = '移除壁纸失败';
    return;
  }
  wallpaper.value = undefined;
  appearanceError.value = '';
}

function clearSplashTimer() {
  if (splashTimer) {
    window.clearTimeout(splashTimer);
    splashTimer = undefined;
  }
}

let dismissingSplashPreview = false;

function dismissSplash() {
  clearSplashTimer();
  dismissingSplashPreview = splashPreview.value;
  showSplash.value = false;
  splashPreview.value = false;
}

function previewSplash() {
  clearSplashTimer();
  splashPreview.value = true;
  showSplash.value = true;
}

function scheduleSplashAutoDismiss() {
  clearSplashTimer();
  if (!showSplash.value || splashPreview.value) return;
  splashTimer = window.setTimeout(() => {
    dismissSplash();
  }, SPLASH_DURATION_MS);
}

function pickSplashImage() {
  if (splashLoading.value) return;
  splashInput.value?.click();
}

async function onSplashImageChange(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) return;
  appearanceError.value = '';
  splashLoading.value = true;
  try {
    const dataUrl = await compressImageFile(file, {
      maxSide: MAX_SPLASH_IMAGE_SIDE,
      maxDataUrlLength: MAX_SPLASH_IMAGE_LENGTH,
    });
    if (!saveSplashImage(dataUrl)) {
      throw new Error('图片太大，保存失败，请换一张更小的图片');
    }
    splashImage.value = dataUrl;
  } catch (err) {
    appearanceError.value = errorText(err) || '处理开屏图片失败';
  } finally {
    splashLoading.value = false;
  }
}

function removeSplashImage() {
  if (!splashImage.value) return;
  if (!saveSplashImage(undefined)) {
    appearanceError.value = '移除开屏图片失败';
    return;
  }
  splashImage.value = undefined;
  appearanceError.value = '';
}

function saveSplashSetting(patch: Partial<AppSettings>): boolean {
  const ok = persistSettings(patch, '保存开屏页设置失败');
  appearanceError.value = ok ? '' : '保存开屏页设置失败，可能是本地存储空间不足';
  return ok;
}

function setSplashStyle(style: SplashStyle) {
  if (splashStyle.value === style) return;
  saveSplashSetting({ splashStyle: style });
}

function toggleSplashEnabled() {
  saveSplashSetting({ splashEnabled: !splashEnabled.value });
}

async function refreshWidgetPrecisionStatus() {
  if (!isNativePlatform) return;
  try {
    const status = await getWidgetRefreshStatus();
    widgetRefreshStatus.value = status;
    if (!status.needsExactAlarmPermission) {
      widgetPrecisionError.value = '';
    }
  } catch {
    // 读取状态失败不阻塞外观设置；保留上一次状态/默认关闭
  }
}

async function toggleWidgetHighPrecision() {
  if (widgetPrecisionBusy.value) return;
  if (!widgetRefreshStatus.value) {
    await refreshWidgetPrecisionStatus();
  }
  const nextEnabled = !(widgetRefreshStatus.value?.highPrecision ?? false);
  widgetPrecisionBusy.value = true;
  widgetPrecisionError.value = '';
  try {
    const next = await setWidgetPrecision(nextEnabled);
    widgetRefreshStatus.value = next;
    if (nextEnabled && !next.exactAlarmAllowed) {
      widgetPrecisionError.value =
        '未授予“闹钟和提醒”权限，已自动降级为低功耗刷新';
    }
  } catch (err) {
    widgetPrecisionError.value =
      errorText(err) || '保存小组件刷新设置失败';
  } finally {
    widgetPrecisionBusy.value = false;
  }
}

async function openWidgetExactAlarmSettings() {
  try {
    const result = await openExactAlarmSettings();
    if (!result.opened) {
      widgetPrecisionError.value =
        '无法打开系统设置，请到“系统设置 → 应用 → 特殊应用权限 → 闹钟和提醒”中开启';
    } else {
      widgetPrecisionError.value = '';
    }
    await refreshWidgetPrecisionStatus();
    if (widgetRefreshStatus.value?.needsExactAlarmPermission) {
      widgetPrecisionError.value =
        '未授予“闹钟和提醒”权限，已自动降级为低功耗刷新';
    }
  } catch (err) {
    widgetPrecisionError.value =
      errorText(err) || '无法打开系统设置，请手动到系统设置中开启';
  }
}

function setAccent(color: string) {
  const normalized = normalizeHexColor(color);
  if (!normalized || normalized === accent.value) return;
  if (persistSettings({ accent: normalized }, '保存主题色失败')) {
    appearanceError.value = '';
  } else {
    appearanceError.value = '保存主题色失败，可能是本地存储空间不足';
  }
}

function onAccentInput(event: Event) {
  setAccent((event.target as HTMLInputElement).value);
}

function toggleLiquidGlass() {
  const enabled = !settings.value.liquidGlass;
  const ok = persistSettings(
    { liquidGlass: enabled },
    '保存液态玻璃设置失败',
  );
  appearanceError.value = ok ? '' : '保存液态玻璃设置失败，可能是本地存储空间不足';
}

function saveDisplaySetting(patch: Partial<AppSettings>): boolean {
  const ok = persistSettings(patch, '保存壁纸显示设置失败');
  appearanceError.value = ok ? '' : '保存壁纸显示设置失败，可能是本地存储空间不足';
  return ok;
}

function setWallpaperFit(fit: WallpaperFit) {
  if (wallpaperFit.value === fit) return;
  saveDisplaySetting({ wallpaperFit: fit });
}

function setWallpaperFocus(focus: WallpaperFocus) {
  if (wallpaperFocus.value === focus) return;
  saveDisplaySetting({ wallpaperFocus: focus });
}

function onWallpaperVeilInput(event: Event) {
  const input = event.target as HTMLInputElement;
  const raw = Number(input.value);
  const value = Number.isFinite(raw)
    ? Math.min(60, Math.max(0, Math.round(raw)))
    : wallpaperVeil.value;
  if (!saveDisplaySetting({ wallpaperVeil: value })) {
    input.value = String(wallpaperVeil.value);
  }
}

// ---------- 提示 ----------

const toast = ref('');
let toastTimer: number | undefined;

function showToast(message: string) {
  toast.value = message;
  if (toastTimer) window.clearTimeout(toastTimer);
  toastTimer = window.setTimeout(() => {
    toast.value = '';
  }, 5200);
}

// ---------- 小组件同步与分钟级刷新 ----------

async function syncScheduleWidget() {
  if (!isNativePlatform) return;
  try {
    const { payload, progress } = buildWidgetData({
      courses: courses.value,
      week: actualWeek.value,
      weekLabel: widgetWeekLabel.value,
      todayWeekday: todayNumber.value,
      now: now.value,
    });
    await pushScheduleWidget(payload, progress);
    // 灵动岛/悬浮提醒与小组件共用同一份今日课程数据；原生只按当前时间重算显示
    await syncHudSchedule({
      date: payload.date,
      leadMinutes: HUD_LEAD_MINUTES,
      courses: payload.todayCourses.map((course) => ({
        name: course.name,
        room: course.room,
        startMinutes: course.startMinutes,
        endMinutes: course.endMinutes,
      })),
    });
  } catch {
    // 小组件同步失败不影响 App 主流程；下次刷新会重试
  }
}

const widgetPinBusy = ref(false);

async function addWidgetShortcut() {
  if (widgetPinBusy.value) return;
  if (!isNativePlatform) {
    showToast('请在安卓 App 内添加桌面小组件');
    return;
  }
  widgetPinBusy.value = true;
  try {
    await syncScheduleWidget();
    const result = await requestPinScheduleWidget();
    if (!result.supported) {
      showToast('当前桌面不支持一键添加，请长按桌面 → 小组件 → 选择 ClassUp 今日课程');
    } else if (result.requested) {
      showToast('已打开系统确认框，按提示把小组件添加到桌面');
    } else {
      showToast('未能打开添加确认框，请长按桌面 → 小组件手动添加');
    }
  } catch {
    showToast('打开小组件添加失败，请长按桌面 → 小组件手动添加');
  } finally {
    widgetPinBusy.value = false;
  }
}

let clockTimer: number | undefined;

function scheduleClockTick() {
  if (clockTimer) window.clearTimeout(clockTimer);
  // 对齐到下一分钟；课程开始/结束和日期切换都会在分钟边界触发重新计算。
  const delay = Math.max(500, 60_000 - (Date.now() % 60_000) + 120);
  clockTimer = window.setTimeout(() => {
    now.value = new Date();
    scheduleClockTick();
  }, delay);
}

let wasDocumentHidden = false;
let lastForegroundRefreshAt = 0;

function refreshOnForeground(fromHidden: boolean) {
  const nowMs = Date.now();
  if (nowMs - lastForegroundRefreshAt < 400) return;
  lastForegroundRefreshAt = nowMs;
  now.value = new Date();
  scheduleClockTick();
  // 仅当真正从后台切回时才重置周次，避免关闭 window.confirm() 触发 focus 劫持正在查看的周次
  if (fromHidden) {
    syncViewWeekToCurrent(now.value);
  }
  autoCheckForUpdates();
  void refreshWidgetPrecisionStatus();
  void refreshHudStatus();
  void syncRemindersToHudCapsules();
}

let guideTimer: number | undefined;

/**
 * 首次安装/首次升级到当前引导版本时自动展示使用指导；已有开屏页时往后顺延，
 * 避免两层浮层同时出现。用户点「跳过」也会记录已读，不会每次启动都打扰。
 */
function scheduleFirstRunGuide() {
  if (!shouldAutoShowGuide()) return;
  const delay = showSplash.value ? 2400 : 900;
  guideTimer = window.setTimeout(() => {
    guideTimer = undefined;
    if (showGuide.value || !shouldAutoShowGuide()) {
      guideAutoPending = false;
      // 自动指导不再展示（或已被手动打开）时补一次 HUD 检查，避免待弹更新永远不 flush
      scheduleHudPromptCheck(350);
      return;
    }
    showGuide.value = true;
  }, delay);
}

function handleVisibilityChange() {
  if (document.visibilityState === 'hidden') {
    wasDocumentHidden = true;
    return;
  }
  if (document.visibilityState === 'visible') {
    const fromHidden = wasDocumentHidden;
    wasDocumentHidden = false;
    refreshOnForeground(fromHidden);
  }
}

function handleWindowFocus() {
  if (document.visibilityState === 'visible' && wasDocumentHidden) {
    wasDocumentHidden = false;
    refreshOnForeground(true);
  }
}

watch(
  [now, courses, actualWeek, widgetWeekLabel, todayNumber],
  () => {
    void syncScheduleWidget();
  },
  { deep: true },
);

watch(todayNumber, (nextDay, previousDay) => {
  if (selectedDay.value === previousDay) selectedDay.value = nextDay;
});

// 开屏页关闭后检查是否需要首次询问灵动岛（预览开屏页关闭不触发）
watch(showSplash, (visible) => {
  if (visible) return;
  if (dismissingSplashPreview) {
    dismissingSplashPreview = false;
    flushPendingAutoUpdate();
    return;
  }
  // 只调度检查，由 checkHudPrompt 决定先弹 HUD 询问还是 flush 待弹更新
  scheduleHudPromptCheck(500);
});

let removeUpdateTapListener: (() => void) | null = null;

onMounted(() => {
  now.value = new Date();
  syncViewWeekToCurrent(now.value);
  scheduleClockTick();
  scheduleSplashAutoDismiss();
  autoUpdateTimer = window.setTimeout(() => {
    autoCheckForUpdates();
  }, 1500);
  guideAutoPending = shouldAutoShowGuide();
  // 没有自动指导时立刻把 HUD 询问标记为待执行，让启动自动检查发现的更新先挂起，
  // 保证 Splash → Guide → HUD 首次询问 → 更新弹窗严格串行
  if (!guideAutoPending) scheduleHudPromptCheck(900);
  document.addEventListener('visibilitychange', handleVisibilityChange);
  window.addEventListener('focus', handleWindowFocus);
  document.addEventListener('keydown', onDockMenuKeydown);
  void migrateReminderSchedules(reminders.value);
  void syncRemindersToHudCapsules();
  scheduleFirstRunGuide();
  void refreshHudStatus();
  void addUpdateNotificationTapListener((status) => {
    updateNotifyStatus.value = status;
    void maybeShowUpdateFromBackgroundCheck(true);
  }).then((unlisten) => {
    removeUpdateTapListener = unlisten;
  });
  void initializeUpdateNotify();
});

onBeforeUnmount(() => {
  if (clockTimer) window.clearTimeout(clockTimer);
  if (weekMotionTimer) window.clearTimeout(weekMotionTimer);
  if (pageMotionTimer) window.clearTimeout(pageMotionTimer);
  if (dayMotionTimer) window.clearTimeout(dayMotionTimer);
  if (suppressClickTimer) window.clearTimeout(suppressClickTimer);
  if (toastTimer) window.clearTimeout(toastTimer);
  if (dockMenuFocusTimer) window.clearTimeout(dockMenuFocusTimer);
  if (autoUpdateTimer) window.clearTimeout(autoUpdateTimer);
  if (guideTimer) window.clearTimeout(guideTimer);
  if (hudPromptTimer) window.clearTimeout(hudPromptTimer);
  hudPromptCheckPending = false;
  clearSplashTimer();
  removeUpdateTapListener?.();
  removeUpdateTapListener = null;
  document.removeEventListener('visibilitychange', handleVisibilityChange);
  window.removeEventListener('focus', handleWindowFocus);
  document.removeEventListener('keydown', onDockMenuKeydown);
});
</script>

<template>
  <div
    class="app"
    :class="{ 'has-wallpaper': !!wallpaper, 'liquid-glass': !!settings.liquidGlass }"
    :style="appStyle"
    @click.capture="onCaptureClick"
    @pointerdown="onRipplePointerDown"
  >
    <!-- 开屏页：默认关闭，可在外观中开启；开启后冷启动展示 2 秒，点击可跳过 -->
    <Transition name="splash-fade">
      <div
        v-if="showSplash"
        class="splash"
        :class="`splash-${splashStyle}`"
        role="dialog"
        aria-modal="true"
        :aria-label="splashPreview ? '开屏页预览' : '开屏页'"
        @click="dismissSplash"
      >
        <template v-if="splashStyle === 'poster'">
          <img
            v-if="splashImage"
            class="splash-poster-image"
            :src="splashImage"
            alt=""
            draggable="false"
            decoding="async"
          />
          <div class="splash-scrim" aria-hidden="true" />
        </template>

        <template v-else-if="splashStyle === 'card'">
          <img
            v-if="splashImage"
            class="splash-card-bg"
            :src="splashImage"
            alt=""
            draggable="false"
            decoding="async"
          />
          <div
            class="splash-photo-card"
            :class="{ 'splash-photo-card-fallback': !splashImage }"
            aria-hidden="true"
          >
            <img
              v-if="splashImage"
              :src="splashImage"
              alt=""
              draggable="false"
              decoding="async"
            />
            <template v-else>
              <span class="splash-ring" />
              <span class="splash-ring splash-ring-small" />
            </template>
          </div>
        </template>

        <template v-else>
          <span class="splash-orb splash-orb-a" aria-hidden="true" />
          <span class="splash-orb splash-orb-b" aria-hidden="true" />
        </template>

        <div class="splash-brand">
          <span class="splash-mark" aria-hidden="true">C</span>
          <div class="splash-brand-copy">
            <div class="splash-title">ClassUp</div>
            <div class="splash-subtitle">让每一天的课程一目了然</div>
          </div>
        </div>

        <div class="splash-skip">
          {{ splashPreview ? '点击关闭预览' : '点击跳过' }}
        </div>
      </div>
    </Transition>

    <div
      v-if="wallpaper"
      class="wallpaper"
      :class="{ 'wallpaper-contain': wallpaperFit === 'contain' }"
      aria-hidden="true"
    >
      <img
        v-if="wallpaperFit === 'contain'"
        class="wallpaper-fill"
        :src="wallpaper"
        alt=""
        draggable="false"
        decoding="async"
      />
      <img
        class="wallpaper-image"
        :src="wallpaper"
        alt=""
        draggable="false"
        decoding="async"
      />
    </div>

    <div class="shell">
      <section v-if="page !== 'learning'" class="today-panel" aria-label="今日进度与课程">
        <div class="today-meter-head">
          <div class="today-meter-title">
            <strong>今日进度</strong>
            <span>
              {{ dayProgressPercent }}% ·
              {{ dayProgress.elapsedMinutes }}/{{ dayProgress.totalMinutes }} 分钟
            </span>
          </div>
          <span class="today-meter-count">
            已上 {{ doneTodayCount }}/{{ todayCoursesActual.length }} 节
          </span>
        </div>
        <div
          class="today-track"
          role="progressbar"
          aria-label="今日课程时长进度"
          aria-valuemin="0"
          aria-valuemax="100"
          :aria-valuenow="dayProgressPercent"
        >
          <span class="today-fill" :style="{ width: dayProgressPercent + '%' }" />
        </div>
        <div v-if="nextCourseInfo" class="today-next">
          <div class="today-next-info">
            <div class="today-next-title">
              <span class="today-tag">
                {{ nextCourseInfo.ongoing ? '当前课程' : '下一节课' }}
              </span>
              <strong>{{ nextCourseInfo.course.name }}</strong>
            </div>
            <span class="today-next-meta">
              {{ nextCourseInfo.dayLabel }} {{ nextCourseInfo.timeRange }}
              <template v-if="nextCourseInfo.room"> · {{ nextCourseInfo.room }}</template>
              <template v-else> · 未填教室</template>
            </span>
          </div>
        </div>
        <div v-else-if="actualWeek === null" class="today-next today-next-empty">
          <span>{{ widgetWeekLabel }}</span>
        </div>
        <div class="today-footer-row">
          <button
            type="button"
            class="today-widget-btn"
            :disabled="widgetPinBusy"
            @click="addWidgetShortcut"
          >
            {{ widgetPinBusy ? '正在打开添加确认…' : '＋ 添加桌面小组件' }}
          </button>
          <button
            type="button"
            class="week-pill"
            :title="weekRangeText ? '跳转周次与校历（' + weekRangeText + '）' : '跳转周次与校历'"
            aria-haspopup="dialog"
            @click="openWeekJump"
          >
            <span class="week-pill-main">第 {{ viewWeek }} 周</span>
            <span v-if="weekRangeText" class="week-pill-range">{{ weekRangeText }}</span>
          </button>
        </div>
      </section>

      <div
        ref="pageViewportEl"
        class="page-viewport"
        :class="pageMotion ? 'page-slide-' + pageMotion : ''"
      >
      <main
        v-if="page === 'week'"
        ref="gridEl"
        class="grid"
        :class="weekMotion ? 'week-slide-' + weekMotion : ''"
        :style="{ gridTemplateRows: weekRowTemplate }"
        @pointerdown="onGridPointerDown"
      >
        <div class="corner" />
        <div
          v-for="(day, di) in DAYS"
          :key="'day-' + di"
          class="day-head"
          :style="{ gridColumn: di + 2, gridRow: 1 }"
        >
          <span class="day-name">{{ day }}</span>
          <span v-if="weekDateLabels[di]" class="day-date">{{ weekDateLabels[di] }}</span>
        </div>

        <template v-for="group in weekRowLayout" :key="'week-group-' + group.key">
          <div
            class="group-label"
            :style="{ gridColumn: '1 / -1', gridRow: group.labelRow }"
          >
            {{ group.label }}
          </div>
        </template>

        <!-- 时间列按大节显示（两小节合并），但下方仍保留每个小节的空白格 -->
        <div
          v-for="block in weekPeriodBlocks"
          :key="'period-block-' + block.key"
          class="period period-block"
          :style="{ gridColumn: 1, gridRow: `${block.row} / span ${block.span}` }"
        >
          <span class="period-index">{{ block.label }}</span>
          <span class="period-time">{{ block.start }}–{{ block.end }}</span>
        </div>

        <template v-for="slot in weekSlotRows" :key="'period-' + slot.period">
          <button
            v-for="(_day, di) in DAYS"
            :key="`cell-${slot.period}-${di}`"
            type="button"
            class="cell"
            :class="{
              'drag-target': isDragTargetCell(di + 1, slot.period),
              'drag-target-blocked':
                isDragTargetCell(di + 1, slot.period) && courseDragConflict,
            }"
            :data-day="di + 1"
            :data-period="slot.period"
            :aria-label="`${DAYS[di]}第 ${slot.period} 节，添加课程`"
            :style="{ gridColumn: di + 2, gridRow: slot.row }"
            @click="openNew(di + 1, slot.period)"
          />
        </template>

        <button
          v-for="course in visibleCourses"
          :key="course.id"
          type="button"
          class="course"
          :class="[
            statusFor(course),
            {
              'has-sticker': !!courseStickerLabel(course),
              dragging: courseDrag?.course.id === course.id,
            },
          ]"
          :style="{
            gridColumn: course.day + 1,
            gridRow: weekCourseRow(course),
            background: course.color,
          }"
          @pointerdown="onCoursePointerDown($event, course)"
          @contextmenu.prevent
          @click="openEdit(course)"
        >
          <span
            v-if="courseStickerLabel(course)"
            class="course-sticker"
            :title="`${courseStickerLabel(course)}课程`"
          >{{ courseStickerLabel(course) }}</span>
          <strong>{{ course.name }}</strong>
          <span v-if="course.room">@{{ course.room }}</span>
          <span v-if="course.teacher">{{ course.teacher }}</span>
          <span v-if="courseStatusLabel(course)" class="course-state">
            {{ courseStatusLabel(course) }}
          </span>
        </button>
      </main>

      <section
        v-else-if="page === 'day'"
        class="daily"
        :class="weekMotion ? 'week-slide-' + weekMotion : ''"
        aria-label="每日课程"
        @pointerdown="onDailyPointerDown"
      >
        <div class="day-chips" role="tablist" aria-label="选择星期">
          <button
            v-for="(day, i) in DAYS"
            :key="day"
            type="button"
            class="day-chip"
            role="tab"
            :class="{
              active: selectedDay === i + 1,
              today: todayNumber === i + 1 && viewingCurrentWeek,
            }"
            :aria-selected="selectedDay === i + 1"
            :aria-label="dayChipLabel(i)"
            @click="selectedDay = i + 1"
          >
            <span class="day-chip-name">{{ day }}</span>
            <span v-if="weekDateLabels[i]" class="day-chip-date">{{ weekDateLabels[i] }}</span>
          </button>
        </div>

        <div
          :key="selectedDay"
          class="day-content"
          :class="dayMotion ? 'day-slide-' + dayMotion : ''"
        >
          <div v-if="dailyCourses.length" class="day-schedule">
            <div
              class="day-schedule-inner"
              :style="{ gridTemplateRows: dayRowTemplate }"
            >
              <template v-for="group in dayRowLayout" :key="'day-group-' + group.key">
                <div
                  class="group-label"
                  :style="{ gridColumn: '1 / -1', gridRow: group.labelRow }"
                >
                  {{ group.label }}
                </div>
              </template>

              <!-- 时间列按大节显示（两小节合并），下方仍保留每个小节的空白格 -->
              <div
                v-for="block in dayPeriodBlocks"
                :key="'day-period-block-' + block.key"
                class="day-time day-period-block"
                :style="{ gridColumn: 1, gridRow: `${block.row} / span ${block.span}` }"
              >
                <span class="day-period-index">{{ block.label }}</span>
                <span class="day-period-time">{{ block.start }}–{{ block.end }}</span>
              </div>

              <template v-for="slot in daySlotRows" :key="'day-period-' + slot.period">
                <div class="day-slot" :style="{ gridColumn: 2, gridRow: slot.row }" />
              </template>

              <button
                v-for="course in dailyCourses"
                :key="course.id"
                type="button"
                class="day-course"
                :class="[statusFor(course), { 'has-sticker': !!courseStickerLabel(course) }]"
                :style="{
                  gridColumn: 2,
                  gridRow: dayCourseRow(course),
                  background: course.color,
                }"
                @click="openEdit(course)"
              >
                <span
                  v-if="courseStickerLabel(course)"
                  class="course-sticker"
                  :title="`${courseStickerLabel(course)}课程`"
                >{{ courseStickerLabel(course) }}</span>
                <strong>{{ course.name }}</strong>
                <span v-if="course.room">@{{ course.room }}</span>
                <span v-if="course.teacher">{{ course.teacher }}</span>
                <span v-if="courseStatusLabel(course)" class="course-state">
                  {{ courseStatusLabel(course) }}
                </span>
              </button>
            </div>
          </div>
          <div v-else class="day-empty">{{ DAYS[selectedDay - 1] }}没有课</div>
        </div>
      </section>

      <!-- 学习作为底部第三个页签常驻挂载，切页保留筛选/排序与同步状态，避免卸载重拉触发 BUSY -->
      <LearningSheet
        :open="page === 'learning'"
        embedded
        @feedback="openLearningFeedback"
      />
      </div>

      <Transition name="dock-menu-fade">
        <div v-if="dockMenuOpen" class="dock-menu-scrim" @click="closeDockMenu(true)" />
      </Transition>

      <footer class="foot">
        <Transition name="dock-menu-pop">
          <nav
            v-if="dockMenuOpen"
            ref="dockMenuEl"
            class="dock-menu-panel"
            role="menu"
            aria-label="更多功能"
          >
            <p class="dock-menu-title" aria-hidden="true">更多功能</p>
            <button
              v-for="item in dockMenuItems"
              :key="item.id"
              type="button"
              class="dock-menu-item"
              role="menuitem"
              @click="runDockAction(item.id)"
            >
              <span class="dock-menu-item-label">{{ item.label }}</span>
            </button>
          </nav>
        </Transition>

        <!--
          底部停靠栏：左侧是页面页签，右侧是方形「更多功能」按钮（与页签同级、固定右下角）。
          学习是第三个页签；导入/分享/提醒/外观等收进右侧菜单，避免底栏堆一排 pill 按钮。
        -->
        <div class="dock">
          <div
            class="page-tabs"
            role="tablist"
            aria-label="视图"
            @pointerdown="onPagePointerDown"
          >
            <span
              class="tab-indicator"
              :class="{ mid: page === 'day', right: page === 'learning' }"
              aria-hidden="true"
            />
            <button
              type="button"
              class="tab"
              role="tab"
              :class="{ active: page === 'week' }"
              :aria-selected="page === 'week'"
              @click="switchPage('week')"
            >
              周课表
            </button>
            <button
              type="button"
              class="tab"
              role="tab"
              :class="{ active: page === 'day' }"
              :aria-selected="page === 'day'"
              @click="switchPage('day')"
            >
              每日课程
            </button>
            <button
              type="button"
              class="tab"
              role="tab"
              :class="{ active: page === 'learning' }"
              :aria-selected="page === 'learning'"
              @click="switchPage('learning')"
            >
              学习
            </button>
          </div>

          <button
            ref="dockMenuBtnEl"
            type="button"
            class="dock-menu-btn"
            :class="{ open: dockMenuOpen }"
            aria-haspopup="menu"
            :aria-expanded="dockMenuOpen"
            aria-label="更多功能：导入课表、分享课表、时间提醒、外观"
            @click.stop="toggleDockMenu"
          >
            <span class="dock-menu-glyph" aria-hidden="true">
              <i /><i /><i />
            </span>
          </button>
        </div>
      </footer>
    </div>

    <!-- 课程编辑 -->
    <div v-if="showEditor" class="overlay" @click.self="closeEditor">
      <form class="editor" role="dialog" aria-modal="true" @submit.prevent="saveEditor">
        <h2>{{ editingId ? '编辑课程' : '添加课程' }}</h2>

        <label class="field">
          <span>课程名</span>
          <input
            v-model="form.name"
            type="text"
            maxlength="30"
            placeholder="如：高等数学"
            autofocus
          />
        </label>

        <div class="row">
          <label class="field">
            <span>老师</span>
            <input v-model="form.teacher" type="text" maxlength="20" placeholder="可不填" />
          </label>
          <label class="field">
            <span>教室</span>
            <input v-model="form.room" type="text" maxlength="20" placeholder="可不填" />
          </label>
        </div>

        <div class="row">
          <label class="field">
            <span>星期</span>
            <select v-model.number="form.day">
              <option v-for="(day, i) in DAYS" :key="day" :value="i + 1">{{ day }}</option>
            </select>
          </label>
          <label class="field">
            <span>开始节次</span>
            <select v-model.number="form.start">
              <option v-for="(_, i) in PERIODS" :key="i" :value="i + 1">第 {{ i + 1 }} 节</option>
            </select>
          </label>
          <label class="field">
            <span>结束节次</span>
            <select v-model.number="form.end">
              <option v-for="(_, i) in PERIODS" :key="i" :value="i + 1">第 {{ i + 1 }} 节</option>
            </select>
          </label>
        </div>
        <p class="hint">
          课表上一门课通常占连续两小节（如第 1-2 节 08:00–09:45）；点击空白格新建时会自动选中连续两节，
          也可手动调整结束节次。
        </p>

        <label class="field">
          <span>上课周次</span>
          <input
            v-model="form.weeksText"
            type="text"
            maxlength="40"
            placeholder="留空表示每周；如 1-18、1-17单、2-18双"
          />
        </label>

        <fieldset class="field colors">
          <legend>颜色</legend>
          <div class="swatches">
            <button
              v-for="color in COURSE_COLORS"
              :key="color"
              type="button"
              class="swatch"
              :class="{ active: form.color === color }"
              :style="{ background: color }"
              :aria-label="`选择颜色 ${color}`"
              :aria-pressed="form.color === color"
              @click="form.color = color"
            />
            <label class="color-picker" title="自定义颜色">
              <input
                v-model="form.color"
                type="color"
                aria-label="自定义课程颜色"
              />
              <span>自定义</span>
            </label>
          </div>
        </fieldset>

        <p v-if="formError" class="error">{{ formError }}</p>

        <div class="buttons">
          <button v-if="editingId" type="button" class="btn danger" @click="deleteEditing">
            删除
          </button>
          <span class="spacer" />
          <button type="button" class="btn" @click="closeEditor">取消</button>
          <button type="submit" class="btn primary">保存</button>
        </div>
      </form>
    </div>

    <!-- 导入教务课表 -->
    <div v-if="showImport" class="overlay" @click.self="closeImport">
      <form class="editor" role="dialog" aria-modal="true" @submit.prevent="submitImport">
        <h2>导入课表</h2>
        <p class="note">
          使用学校统一身份认证读取本学期个人课表。密码只用于本次登录，不会保存在本机。
          导入会覆盖当前课表，没有固定时间的实践课会被跳过。
        </p>
        <p class="hint import-share-hint">
          已有同学分享的课表？
          <button
            type="button"
            class="link-btn"
            :disabled="importLoading"
            @click="openShareFromImport"
          >
            用分享码导入（无需登录）
          </button>
        </p>

        <label class="field">
          <span>学号</span>
          <input
            v-model="importForm.username"
            type="text"
            maxlength="30"
            autocomplete="off"
            placeholder="教务系统账号"
            autofocus
          />
        </label>

        <label class="field">
          <span>密码</span>
          <input
            v-model="importForm.password"
            type="password"
            maxlength="100"
            autocomplete="off"
            placeholder="教务系统密码"
          />
        </label>

        <label class="field">
          <span>开学第一周周一</span>
          <input
            v-model="importSemesterStart"
            type="date"
            aria-required="true"
            :disabled="importLoading"
            @change="normalizeImportSemesterStart"
          />
        </label>
        <p class="hint">
          用于计算教学周、日期和课程状态；如果选择的不是周一，会自动调整到该周周一。导入成功后会跳到当前周。
        </p>

        <p v-if="importError" class="error">{{ importError }}</p>

        <div class="buttons">
          <span class="spacer" />
          <button type="button" class="btn" :disabled="importLoading" @click="closeImport">
            取消
          </button>
          <button type="submit" class="btn primary" :disabled="importLoading">
            {{ importLoading ? '导入中…' : '登录并导入' }}
          </button>
        </div>
      </form>
    </div>

    <!-- 分享课表 / 分享码导入 -->
    <div v-if="showShare" class="overlay" @click.self="closeShare">
      <div class="editor" role="dialog" aria-modal="true" aria-label="分享课表">
        <h2>分享课表</h2>
        <div class="share-mode">
          <div class="segmented" role="tablist" aria-label="分享课表方式">
            <button
              type="button"
              class="seg-btn"
              role="tab"
              :class="{ active: shareMode === 'share' }"
              :aria-selected="shareMode === 'share'"
              @click="switchShareMode('share')"
            >
              分享给同学
            </button>
            <button
              type="button"
              class="seg-btn"
              role="tab"
              :class="{ active: shareMode === 'import' }"
              :aria-selected="shareMode === 'import'"
              @click="switchShareMode('import')"
            >
              用分享码导入
            </button>
          </div>
        </div>

        <template v-if="shareMode === 'share'">
          <p class="note">
            把当前课表和开学第一周周一生成分享内容。同学复制后，在「用分享码导入」粘贴即可，
            不需要登录教务系统。
          </p>
          <p v-if="!semesterStart && courses.length" class="hint">
            尚未设置开学第一周周一，分享内容会标记为“未设置”，对方导入时需要自行选择。
          </p>
          <template v-if="courses.length">
            <label class="field">
              <span>分享内容</span>
              <textarea
                class="share-text"
                :value="shareTextValue"
                rows="7"
                readonly
                spellcheck="false"
                @focus="selectShareText"
              ></textarea>
            </label>
            <p class="hint">
              分享内容只包含课程信息和开学第一周周一，不包含学号、密码。点击「系统分享」会打开手机分享面板。
            </p>
            <div v-if="shareQrVisible" class="share-qr-panel">
              <div v-if="shareQrLoading" class="hint share-qr-loading">
                正在生成二维码…
              </div>
              <template v-else-if="shareQrDataUrl">
                <img
                  class="share-qr-image"
                  :src="shareQrDataUrl"
                  alt="ClassUp 课表分享二维码"
                />
                <p class="hint">
                  同学用 ClassUp 打开「分享课表 → 用分享码导入 → 扫码导入」扫描即可；
                  二维码只包含课表分享码，不包含学号、密码。
                </p>
                <div class="buttons share-buttons share-qr-actions">
                  <span class="spacer" />
                  <button
                    v-if="isNativePlatform"
                    type="button"
                    class="btn small"
                    :disabled="shareQrBusy"
                    @click="shareQrImageAction"
                  >
                    {{ shareQrBusy ? '正在打开…' : '分享二维码图片' }}
                  </button>
                  <button type="button" class="btn small" @click="copyQrText">
                    复制二维码文本
                  </button>
                </div>
              </template>
              <template v-else-if="shareQrError">
                <p class="error">{{ shareQrError }}</p>
                <p v-if="shareQrSuggestion" class="hint">{{ shareQrSuggestion }}</p>
              </template>
            </div>
            <p v-if="shareError" class="error">{{ shareError }}</p>
          </template>
          <p v-else class="note">当前还没有可分享的课程。</p>
          <div class="buttons share-buttons">
            <span class="spacer" />
            <button type="button" class="btn" @click="closeShare">关闭</button>
            <button
              type="button"
              class="btn"
              :disabled="!courses.length"
              @click="copyShareText"
            >
              复制内容
            </button>
            <button
              type="button"
              class="btn"
              :disabled="!courses.length || shareQrLoading"
              @click="toggleShareQr"
            >
              {{ shareQrVisible ? '收起二维码' : '生成二维码' }}
            </button>
            <button
              type="button"
              class="btn primary"
              :disabled="!courses.length || shareBusy"
              @click="shareCurrentTimetable"
            >
              {{ shareBusy ? '正在打开…' : '系统分享' }}
            </button>
          </div>
        </template>

        <template v-else>
          <p class="note">
            粘贴同学发来的整段分享内容，解析后可以预览课程数量并确认开学第一周周一；导入会覆盖当前课表。
          </p>
          <label class="field">
            <span>分享内容 / 分享码</span>
            <textarea
              v-model="shareImportInput"
              class="share-text"
              rows="5"
              placeholder="粘贴 A 分享的整段内容"
              spellcheck="false"
              @input="onShareImportInput"
            ></textarea>
          </label>
          <p v-if="shareImportError" class="error">{{ shareImportError }}</p>
          <template v-if="shareImportPreview">
            <div class="share-summary">
              <strong>已解析 {{ shareImportPreview.courses.length }} 门课程</strong>
              <span>
                {{
                  shareImportPreview.semesterStart
                    ? '分享码已包含开学第一周周一，请确认或修改'
                    : '分享码未包含开学第一周周一，请选择'
                }}
              </span>
            </div>
            <label class="field">
              <span>开学第一周周一</span>
              <input
                v-model="shareImportStart"
                type="date"
                aria-required="true"
                @change="normalizeShareImportStart"
              />
            </label>
            <p class="hint">
              如果不是周一，会自动调整到该周周一；导入会覆盖当前课表<template v-if="courses.length">（当前 {{ courses.length }} 门）</template>。
            </p>
          </template>
          <div class="buttons share-buttons">
            <span class="spacer" />
            <button type="button" class="btn" @click="closeShare">取消</button>
            <button
              type="button"
              class="btn"
              :disabled="shareScanBusy"
              @click="scanShareImport"
            >
              {{ shareScanBusy ? '扫码中…' : '扫码导入' }}
            </button>
            <button
              type="button"
              class="btn"
              :disabled="!shareImportInput.trim()"
              @click="parseShareImport"
            >
              解析分享码
            </button>
            <button
              v-if="shareImportPreview"
              type="button"
              class="btn primary"
              @click="confirmShareImport"
            >
              导入并覆盖
            </button>
          </div>
        </template>
      </div>
    </div>

    <!-- 跳转周次 -->
    <div v-if="showWeekJump" class="overlay" @click.self="closeWeekJump">
      <div class="editor" role="dialog" aria-modal="true" aria-label="跳转周次">
        <h2>跳转周次</h2>
        <div class="week-grid">
          <button
            v-for="week in MAX_WEEK"
            :key="week"
            type="button"
            class="week-choice"
            :class="{ active: week === viewWeek, current: week === currentWeek }"
            :aria-label="week === currentWeek ? '第 ' + week + ' 周（本周）' : '第 ' + week + ' 周'"
            @click="jumpToWeek(week)"
          >
            {{ week }}
          </button>
        </div>
        <p class="hint">左右滑动课表也可以切换周次。</p>
        <section class="semester-setting">
          <label class="field">
            <span>开学第一周周一</span>
            <input
              type="date"
              :value="semesterStart ?? ''"
              @change="onSemesterStartChange"
            />
          </label>
          <p class="hint">设置后会显示每天日期，并标出本周；选择其他日期会自动调整到所在周的周一。</p>
          <p v-if="semesterNotice" class="notice">{{ semesterNotice }}</p>
          <div v-if="semesterStart" class="semester-status">
            <span>{{ semesterStatusText }}</span>
            <button
              v-if="currentWeek"
              type="button"
              class="btn small"
              @click="jumpToCurrentWeek"
            >
              回到本周
            </button>
            <button
              type="button"
              class="btn small danger"
              @click="clearSemesterStart"
            >
              清除
            </button>
          </div>
        </section>
        <div class="buttons">
          <span class="spacer" />
          <button type="button" class="btn" @click="closeWeekJump">关闭</button>
        </div>
      </div>
    </div>

    <!-- 外观 -->
    <div v-if="showAppearance" class="overlay" @click.self="closeAppearance">
      <div class="editor" role="dialog" aria-modal="true" aria-label="外观设置">
        <h2>外观</h2>

        <section class="appearance-section">
          <h3>壁纸</h3>
          <div
            v-if="wallpaper"
            class="wallpaper-preview"
            :style="{ backgroundImage: `url(${wallpaper})` }"
          />
          <div class="buttons">
            <button
              type="button"
              class="btn"
              :disabled="wallpaperLoading"
              @click="pickWallpaper"
            >
              {{ wallpaperLoading ? '处理中…' : '选择图片' }}
            </button>
            <button
              v-if="wallpaper"
              type="button"
              class="btn danger"
              :disabled="wallpaperLoading"
              @click="removeWallpaper"
            >
              移除壁纸
            </button>
          </div>
          <input
            ref="wallpaperInput"
            class="file-input"
            type="file"
            accept="image/*"
            @change="onWallpaperChange"
          />
          <p class="hint">图片只在本机压缩保存，不会上传；优先使用 WebP 以保留更多细节。</p>
        </section>

        <section v-if="wallpaper" class="appearance-section">
          <h3>壁纸显示</h3>
          <div class="display-row">
            <span class="display-label">显示方式</span>
            <div class="segmented" role="group" aria-label="壁纸显示方式">
              <button
                type="button"
                class="seg-btn"
                :class="{ active: wallpaperFit === 'cover' }"
                :aria-pressed="wallpaperFit === 'cover'"
                @click="setWallpaperFit('cover')"
              >
                铺满屏幕
              </button>
              <button
                type="button"
                class="seg-btn"
                :class="{ active: wallpaperFit === 'contain' }"
                :aria-pressed="wallpaperFit === 'contain'"
                @click="setWallpaperFit('contain')"
              >
                完整显示
              </button>
            </div>
          </div>
          <div class="display-row">
            <span class="display-label">画面焦点</span>
            <div class="segmented" role="group" aria-label="壁纸画面焦点">
              <button
                type="button"
                class="seg-btn"
                :class="{ active: wallpaperFocus === 'top' }"
                :aria-pressed="wallpaperFocus === 'top'"
                @click="setWallpaperFocus('top')"
              >
                顶部
              </button>
              <button
                type="button"
                class="seg-btn"
                :class="{ active: wallpaperFocus === 'center' }"
                :aria-pressed="wallpaperFocus === 'center'"
                @click="setWallpaperFocus('center')"
              >
                居中
              </button>
              <button
                type="button"
                class="seg-btn"
                :class="{ active: wallpaperFocus === 'bottom' }"
                :aria-pressed="wallpaperFocus === 'bottom'"
                @click="setWallpaperFocus('bottom')"
              >
                底部
              </button>
            </div>
          </div>
          <div class="veil-row">
            <div class="veil-head">
              <span>壁纸淡化</span>
              <strong>{{ wallpaperVeil }}%</strong>
            </div>
            <input
              class="range"
              type="range"
              min="0"
              max="60"
              step="5"
              :value="wallpaperVeil"
              aria-label="壁纸淡化程度"
              @input="onWallpaperVeilInput"
            />
          </div>
          <p class="hint">“完整显示”会用同一张壁纸的模糊背景填满两侧；淡化值越高，壁纸越淡、文字越清楚。</p>
        </section>

        <section class="appearance-section">
          <h3>液态玻璃</h3>
          <div class="setting-row">
            <div class="setting-copy">
              <strong>磨砂玻璃质感</strong>
              <p class="hint">开启后课表、底栏和弹窗会变成半透明磨砂玻璃，壁纸会透出来；关闭时也会显示壁纸。</p>
            </div>
            <button
              type="button"
              class="switch"
              role="switch"
              :class="{ on: !!settings.liquidGlass }"
              :aria-checked="!!settings.liquidGlass"
              aria-label="液态玻璃效果"
              @click="toggleLiquidGlass"
            >
              <span class="switch-knob" />
            </button>
          </div>
        </section>

        <section class="appearance-section">
          <h3>开屏页</h3>
          <div
            v-if="splashImage"
            class="splash-image-preview"
            :style="{ backgroundImage: `url(${splashImage})` }"
          />
          <div class="buttons splash-setting-buttons">
            <button
              type="button"
              class="btn"
              :disabled="splashLoading"
              @click="pickSplashImage"
            >
              {{ splashLoading ? '处理中…' : '选择开屏图片' }}
            </button>
            <button
              v-if="splashImage"
              type="button"
              class="btn danger"
              :disabled="splashLoading"
              @click="removeSplashImage"
            >
              移除图片
            </button>
            <button type="button" class="btn" @click="previewSplash">
              预览开屏页
            </button>
          </div>
          <input
            ref="splashInput"
            class="file-input"
            type="file"
            accept="image/*"
            @change="onSplashImageChange"
          />
          <div class="display-row">
            <span class="display-label">样式</span>
            <div class="segmented" role="group" aria-label="开屏页样式">
              <button
                v-for="style in SPLASH_STYLES"
                :key="style.value"
                type="button"
                class="seg-btn"
                :class="{ active: splashStyle === style.value }"
                :aria-pressed="splashStyle === style.value"
                @click="setSplashStyle(style.value)"
              >
                {{ style.label }}
              </button>
            </div>
          </div>
          <div class="setting-row">
            <div class="setting-copy">
              <strong>启动时显示</strong>
              <p class="hint">
                冷启动先展示开屏页，约 2 秒后自动进入；点击开屏页可立即跳过。
              </p>
            </div>
            <button
              type="button"
              class="switch"
              role="switch"
              :class="{ on: splashEnabled }"
              :aria-checked="splashEnabled"
              aria-label="启动时显示开屏页"
              @click="toggleSplashEnabled"
            >
              <span class="switch-knob" />
            </button>
          </div>
          <p class="hint">
            {{ splashStyleHint }} 图片只在本机压缩保存，不会上传。
          </p>
        </section>

        <section v-if="isNativePlatform" class="appearance-section">
          <h3>实时胶囊与悬浮提醒</h3>
          <div class="setting-row hud-mode-row">
            <div class="setting-copy">
              <strong>胶囊样式</strong>
              <p class="hint">
                系统胶囊优先走 Android 16+ 实时更新（Live Updates），在支持的系统/厂商上可显示为
                流体云、超级岛、原子岛等；自定义悬浮胶囊用于旧系统兜底。
              </p>
            </div>
            <div class="hud-mode-switch" role="group" aria-label="胶囊样式">
              <button
                type="button"
                class="hud-mode-btn"
                :class="{ active: hudStatus.islandMode === 'system' }"
                :aria-pressed="hudStatus.islandMode === 'system'"
                :disabled="hudBusy"
                @click="changeHudMode('system')"
              >
                系统胶囊
              </button>
              <button
                type="button"
                class="hud-mode-btn"
                :class="{ active: hudStatus.islandMode === 'custom' }"
                :aria-pressed="hudStatus.islandMode === 'custom'"
                :disabled="hudBusy"
                @click="changeHudMode('custom')"
              >
                自定义悬浮
              </button>
            </div>
          </div>
          <p v-if="hudStatus.islandMode === 'system'" class="hint">
            <template v-if="!hudStatus.liveUpdateSupported">
              当前系统不支持系统实时胶囊（需要 Android 16+ 或厂商适配）；可改用「自定义悬浮」。
            </template>
            <template v-else-if="!hudStatus.promotedAllowed">
              系统实时胶囊需要允许本应用的「实时更新」；未允许时只会显示普通常驻通知。
              点下方「系统实时更新设置」开启。
            </template>
            <template v-else>
              系统已允许本应用发布实时更新；是否显示为流体云/超级岛/原子岛等系统胶囊由系统与厂商决定。
              {{ hudStatus.liveUpdateActive ? '当前处于显示时段。' : '当前不在显示时段。' }}
            </template>
          </p>
          <p v-else class="hint">
            自定义悬浮胶囊显示在屏幕顶部，可点击展开；需要「显示在其他应用的上层」权限。
          </p>
          <div class="setting-row">
            <div class="setting-copy">
              <strong>启用实时胶囊</strong>
              <p class="hint">
                上课期间和课前 30 分钟展示当前/下一节课与剩余时间；系统胶囊由系统/厂商决定样式，
                自定义胶囊可点击展开课程详情。时间提醒到点仍会发送系统通知，若已开启胶囊/悬浮提醒，
                也会显示系统胶囊或悬浮卡片。
              </p>
            </div>
            <button
              type="button"
              class="switch"
              role="switch"
              :class="{ on: hudStatus.islandEnabled }"
              :aria-checked="hudStatus.islandEnabled"
              :disabled="hudBusy"
              aria-label="启用实时胶囊"
              @click="toggleHudIsland"
            >
              <span class="switch-knob" />
            </button>
          </div>
          <div class="setting-row">
            <div class="setting-copy">
              <strong>课前悬浮提醒</strong>
              <p class="hint">
                课程开始前 30 分钟弹出可拖动的悬浮卡片，可点「知道了」或「打开 App」；
                时间提醒到点仍会发送系统通知，同时若已开启胶囊/悬浮提醒，会显示系统胶囊或悬浮卡片。
              </p>
            </div>
            <button
              type="button"
              class="switch"
              role="switch"
              :class="{ on: hudStatus.reminderEnabled }"
              :aria-checked="hudStatus.reminderEnabled"
              :disabled="hudBusy"
              aria-label="课前悬浮提醒"
              @click="toggleHudReminder"
            >
              <span class="switch-knob" />
            </button>
          </div>
          <p class="hint">
            状态：{{
              hudStatus.islandMode === 'system'
                ? hudStatus.liveUpdateSupported
                  ? hudStatus.promotedAllowed
                    ? '系统实时更新已允许'
                    : '系统实时更新未允许'
                  : '系统不支持系统胶囊'
                : hudStatus.overlayAllowed
                  ? '已授予悬浮窗权限'
                  : '未授予悬浮窗权限'
            }}
            ·
            <template v-if="hudStatus.islandMode === 'custom'">
              悬浮胶囊{{ hudStatus.islandVisible ? '显示中' : '当前未显示' }}
            </template>
            <template v-else>
              系统胶囊{{ hudStatus.liveUpdateActive ? '显示时段中' : '当前未显示' }}
            </template>
            ·
            服务{{ hudStatus.serviceRunning ? '运行中' : '未运行' }}
            <template v-if="hudStatus.nextTriggerAt">
              · 下次唤醒：{{ hudStatus.nextTriggerLabel }}
            </template>
          </p>
          <p
            v-if="
              hudError ||
              hudStatus.lastError ||
              (hudStatus.needsOverlayPermission && !hudStatus.overlayAllowed)
            "
            class="hint"
          >
            {{
              hudError ||
              hudStatus.lastError ||
              '课前悬浮提醒或自定义悬浮胶囊需要授予「显示在其他应用的上层」权限。'
            }}
          </p>
          <p class="hint">
            「测试胶囊」会按当前样式发送示例：系统胶囊约 15 秒，自定义悬浮约 12 秒；
            用于确认权限与系统实时更新设置是否生效。
          </p>
          <div class="buttons hud-buttons">
            <button
              type="button"
              class="btn small"
              :disabled="hudBusy"
              @click="runHudCapsuleTest"
            >
              测试胶囊
            </button>
            <button
              v-if="hudStatus.islandMode === 'system' && hudStatus.liveUpdateSupported"
              type="button"
              class="btn small"
              :disabled="hudBusy"
              @click="openHudLiveUpdateSettings"
            >
              系统实时更新设置
            </button>
            <button
              v-if="
                (hudStatus.islandMode === 'custom' || hudStatus.reminderEnabled) &&
                !hudStatus.overlayAllowed
              "
              type="button"
              class="btn small"
              :disabled="hudBusy"
              @click="requestHudOverlay"
            >
              去授权悬浮窗
            </button>
            <button type="button" class="btn small" :disabled="hudBusy" @click="openUpdateNotifySettings">
              通知权限设置
            </button>
          </div>
        </section>

        <section v-if="isNativePlatform" class="appearance-section">
          <h3>桌面小组件</h3>
          <div class="setting-row">
            <div class="setting-copy">
              <strong>高精度刷新</strong>
              <p class="hint">
                默认低功耗：在课程开始/结束和每日零点附近刷新，系统可能延迟几分钟。
                开启后按课程边界精确刷新，上课期间每分钟更新进度；需要“闹钟和提醒”权限，耗电略增。
              </p>
            </div>
            <button
              type="button"
              class="switch"
              role="switch"
              :class="{ on: !!widgetRefreshStatus?.highPrecision }"
              :aria-checked="!!widgetRefreshStatus?.highPrecision"
              :disabled="widgetPrecisionBusy || !widgetRefreshStatus"
              aria-label="小组件高精度刷新"
              @click="toggleWidgetHighPrecision"
            >
              <span class="switch-knob" />
            </button>
          </div>
          <p v-if="widgetRefreshStatus" class="hint">
            下次刷新：{{ widgetRefreshStatus.nextRefreshLabel }}（{{
              widgetRefreshStatus.effectivePrecision === 'exact'
                ? '高精度'
                : '低功耗，可能延迟'
            }}）<template v-if="!widgetRefreshStatus.widgetCount"> · 尚未添加小组件</template>
          </p>
          <div
            v-if="widgetRefreshStatus?.needsExactAlarmPermission || widgetPrecisionError"
            class="update-fallback"
          >
            <p class="hint">
              {{
                widgetPrecisionError ||
                '未授予“闹钟和提醒”权限，已自动降级为低功耗刷新。'
              }}
            </p>
            <div class="buttons update-fallback-actions">
              <button
                type="button"
                class="btn small"
                @click="openWidgetExactAlarmSettings"
              >
                去开启
              </button>
            </div>
          </div>
        </section>

        <section class="appearance-section">
          <h3>主题色（色盘）</h3>
          <div class="swatches">
            <button
              v-for="color in THEME_COLORS"
              :key="color"
              type="button"
              class="swatch"
              :class="{ active: accent === color }"
              :style="{ background: color }"
              :aria-label="`主题色 ${color}`"
              :aria-pressed="accent === color"
              @click="setAccent(color)"
            />
            <label class="color-picker" title="自定义主题色">
              <input
                type="color"
                :value="accent"
                aria-label="自定义主题色"
                @input="onAccentInput"
              />
              <span>自定义</span>
            </label>
          </div>
        </section>

        <section class="appearance-section">
          <h3>设置</h3>
          <div class="about-card">
            <div class="about-head">
              <strong>ClassUp</strong>
              <span class="about-version">v{{ appVersion }}</span>
            </div>
            <p class="hint">作者：{{ authorName }}</p>
            <p class="hint contributors">
              重要贡献者：
              <template v-for="(contributor, index) in contributors" :key="contributor.name">
                <a
                  class="contributor-link"
                  :href="contributor.url"
                  target="_blank"
                  rel="noopener noreferrer"
                  @click.prevent="openContributor(contributor.url)"
                >{{ contributor.name }}</a><span v-if="index < contributors.length - 1">、</span>
              </template>
            </p>
            <p v-if="authorEmail" class="hint">邮箱：{{ authorEmail }}</p>
            <div class="about-links">
              <a
                class="btn small"
                :href="repoUrl"
                :target="repoLinkTarget"
                :rel="repoLinkTarget ? 'noopener noreferrer' : undefined"
              >
                GitHub 仓库
              </a>
              <button
                type="button"
                class="btn small"
                :disabled="updateChecking"
                @click="checkUpdatesManually"
              >
                {{ updateChecking ? '检查中…' : '检查更新' }}
              </button>
              <button
                type="button"
                class="btn small"
                @click="playGuideFromAbout"
              >
                使用指导
              </button>
              <button
                type="button"
                class="btn small"
                @click="openDiagnostics()"
              >
                诊断与反馈
              </button>
              <a
                v-if="authorEmail"
                class="btn small"
                :href="`mailto:${authorEmail}`"
              >
                联系作者
              </a>
            </div>
            <div v-if="isNativePlatform" class="about-notify">
              <div class="setting-row">
                <div class="setting-copy">
                  <strong>新版本摘要通知</strong>
                  <p class="hint">
                    后台通过原生闹钟检查 GitHub Release，发现新版本时发一条带更新摘要的系统通知；
                    不依赖后端，也不会上传任何数据。
                  </p>
                </div>
                <button
                  type="button"
                  class="switch"
                  role="switch"
                  :class="{ on: updateNotifyStatus.enabled }"
                  :aria-checked="updateNotifyStatus.enabled"
                  :disabled="updateNotifyBusy"
                  aria-label="新版本摘要通知"
                  @click="toggleUpdateNotify"
                >
                  <span class="switch-knob" />
                </button>
              </div>
              <div class="about-notify-row">
                <label class="about-interval">
                  <span>检查周期</span>
                  <select
                    :value="updateNotifyStatus.intervalHours"
                    :disabled="updateNotifyBusy || !updateNotifyStatus.enabled"
                    aria-label="后台检查周期"
                    @change="changeUpdateNotifyInterval"
                  >
                    <option :value="6">每 6 小时</option>
                    <option :value="12">每 12 小时</option>
                    <option :value="24">每 24 小时</option>
                  </select>
                </label>
                <span class="hint">
                  下次检查：{{ updateNotifyStatus.nextCheckLabel }}
                </span>
              </div>
              <p v-if="updateNotifyStatus.lastError" class="hint">
                上次后台检查：{{ updateNotifyStatus.lastError }}
              </p>
              <p
                v-if="updateNotifyStatus.rateLimitedUntil > Date.now()"
                class="hint"
              >
                GitHub 请求已限流，自动检查已退避到 {{ updateNotifyStatus.nextCheckLabel }}；
                5 分钟内手动检查也不会重复请求。
              </p>
              <p
                v-if="updateNotifyStatus.enabled && updateNotifyStatus.notifyPermission !== 'granted'"
                class="hint"
              >
                系统通知未开启，新版本通知可能不会显示。
              </p>
              <div
                v-if="updateNotifyStatus.enabled && updateNotifyStatus.notifyPermission !== 'granted'"
                class="buttons"
              >
                <button type="button" class="btn small" @click="openUpdateNotifySettings">
                  去开启通知
                </button>
              </div>
              <p v-if="updateNotifyError" class="error">{{ updateNotifyError }}</p>
            </div>
            <p
              v-if="updateStatusText"
              :class="updateStatusFailed ? 'error update-status' : 'hint update-status'"
            >
              {{ updateStatusText }}
            </p>
            <p v-if="updateOpenError" class="error">{{ updateOpenError }}</p>
            <div v-if="updateStatusFailed" class="update-fallback about-fallback">
              <p class="hint">
                GitHub 暂时不可用，可改用蓝奏云备用下载；提取码
                <strong>{{ FALLBACK_UPDATE.password }}</strong>
              </p>
              <div class="buttons update-fallback-actions">
                <button
                  type="button"
                  class="btn small"
                  @click="openFallbackUpdate"
                >
                  打开蓝奏云
                </button>
                <button
                  type="button"
                  class="btn small"
                  @click="copyFallbackPassword"
                >
                  复制提取码
                </button>
              </div>
            </div>
            <p class="hint about-copy">© 2026 ClassUp · 仅供学习交流</p>
          </div>
        </section>

        <p v-if="appearanceError" class="error">{{ appearanceError }}</p>

        <div class="buttons">
          <span class="spacer" />
          <button type="button" class="btn primary" @click="closeAppearance">完成</button>
        </div>
      </div>
    </div>

    <!-- 时间提醒 -->
    <div v-if="showReminders" class="overlay" @click.self="closeReminders">
      <form class="editor" role="dialog" aria-modal="true" @submit.prevent="addReminder">
        <h2>时间提醒</h2>
        <p class="note">
          自由添加提醒时间，到点由手机本地通知提醒你；若已开启实时胶囊或悬浮提醒，
          也会同步显示系统胶囊或悬浮卡片。
        </p>

        <label class="field">
          <span>提醒内容</span>
          <input
            v-model="reminderForm.title"
            type="text"
            maxlength="40"
            placeholder="如：高数课带作业"
            autofocus
          />
        </label>

        <div class="row">
          <label class="field">
            <span>时间</span>
            <input v-model="reminderForm.datetime" type="datetime-local" />
          </label>
          <label class="field">
            <span>重复</span>
            <select v-model="reminderForm.repeat">
              <option value="none">仅一次</option>
              <option value="daily">每天</option>
              <option value="weekly">每周</option>
            </select>
          </label>
        </div>

        <p class="hint">
          提醒按手机本地时间{{ timeZoneName ? `（${timeZoneName}）` : '' }}触发；选择“每天/每周”时只使用所选时刻，每周提醒还会使用所选星期。
        </p>

        <p v-if="reminderError" class="error">{{ reminderError }}</p>
        <p v-if="reminderNotice" class="notice">{{ reminderNotice }}</p>

        <div class="buttons">
          <button type="submit" class="btn primary" :disabled="reminderLoading">
            {{ reminderLoading ? '保存中…' : '添加提醒' }}
          </button>
          <span class="spacer" />
          <button type="button" class="btn" @click="closeReminders">关闭</button>
        </div>

        <div v-if="sortedReminders.length" class="reminder-list">
          <div v-for="reminder in sortedReminders" :key="reminder.id" class="reminder-item">
            <div class="reminder-main">
              <strong>{{ reminder.title }}</strong>
              <span>{{ reminderTimeText(reminder) }}</span>
            </div>
            <button
              type="button"
              class="btn danger small"
              @click="removeReminder(reminder)"
            >
              删除
            </button>
          </div>
        </div>
        <p v-else class="hint">还没有提醒。</p>

        <p class="hint">
          需要允许通知权限；安卓手机如果未开启“闹钟和提醒”权限，提醒可能延迟几分钟。
          时间提醒到点仍会发送系统通知；若已开启胶囊/悬浮提醒，也会显示系统胶囊或悬浮卡片
          （系统胶囊/灵动岛样式依赖系统与厂商支持）。可在外观 →「实时胶囊与悬浮提醒」中
          点「测试胶囊」发送约 15 秒示例验证。
        </p>
      </form>
    </div>

    <!-- 拖动课程时的浮层预览 -->
    <div
      v-if="courseDrag"
      class="course-drag-ghost"
      :style="{
        left: `${courseDrag.x}px`,
        top: `${courseDrag.y}px`,
        background: courseDrag.course.color,
      }"
      aria-hidden="true"
    >
      <strong>{{ courseDrag.course.name }}</strong>
      <span v-if="courseDrag.course.room">@{{ courseDrag.course.room }}</span>
      <span class="course-drag-hint">
        <template v-if="courseDrag.targetDay !== null">
          → {{ DAYS[courseDrag.targetDay - 1] }} {{ courseDrag.targetStart }}–{{
            courseDrag.targetEnd
          }}
          节{{ courseDragConflict ? '（冲突）' : '' }}
        </template>
        <template v-else>拖动到课表格子</template>
      </span>
    </div>

    <!-- 发现新版本 -->
    <div v-if="showUpdate && updateRelease" class="overlay" @click.self="closeUpdateModal">
      <div class="editor update-editor" role="dialog" aria-modal="true" aria-label="发现新版本">
        <h2>发现新版本</h2>
        <div class="update-head">
          <span class="update-version">v{{ updateRelease.version }}</span>
          <strong>{{ updateRelease.name }}</strong>
        </div>
        <p class="hint">
          当前版本 v{{ appVersion }}。升级不会覆盖你的课表、提醒和外观设置。
        </p>
        <div v-if="updateRelease.body" class="update-notes">{{ updateRelease.body }}</div>
        <p v-else class="hint">本次发布没有填写更新说明，可以前往 GitHub Releases 查看。</p>
        <p class="hint">
          点击「下载 APK」会在浏览器打开下载；安装时如系统提示，请允许安装来自此来源的应用。
          下载完成后按系统提示覆盖安装即可。
        </p>
        <div class="update-fallback">
          <p class="hint">
            GitHub 下载慢或打不开时，可使用蓝奏云备用下载；提取码
            <strong>{{ FALLBACK_UPDATE.password }}</strong>
          </p>
          <div class="buttons update-fallback-actions">
            <button
              type="button"
              class="btn small"
              @click="openFallbackUpdate"
            >
              打开蓝奏云
            </button>
            <button
              type="button"
              class="btn small"
              @click="copyFallbackPassword"
            >
              复制提取码
            </button>
          </div>
        </div>
        <p v-if="updateOpenError" class="error">{{ updateOpenError }}</p>
        <div class="buttons update-buttons">
          <span class="spacer" />
          <button type="button" class="btn" @click="closeUpdateModal">稍后再说</button>
          <button
            v-if="updateRelease.apkUrl"
            type="button"
            class="btn"
            @click="openReleasePage"
          >
            查看发布页
          </button>
          <button
            v-if="updateRelease.apkUrl"
            type="button"
            class="btn primary"
            @click="downloadUpdate"
          >
            下载 APK
          </button>
          <button
            v-else
            type="button"
            class="btn primary"
            @click="openReleasePage"
          >
            前往 GitHub Releases
          </button>
        </div>
      </div>
    </div>

    <Guide v-model:open="showGuide" @close="onGuideClosed" />
    <HudPrompt
      v-model:open="showHudPrompt"
      :busy="hudPromptBusy"
      :error="hudPromptError"
      :system-supported="hudStatus.liveUpdateSupported"
      @enable="enableHudFromPrompt"
      @skip="skipHudPrompt"
    />
    <DiagnosticsPanel v-model:open="showDiagnostics" :initial-note="diagnosticsNote" />

    <div v-if="toast" class="toast" role="status">{{ toast }}</div>
  </div>
</template>

<style scoped>
.app {
  position: relative;
  height: 100%;
}

.wallpaper {
  position: fixed;
  inset: 0;
  z-index: 0;
  overflow: hidden;
  background: #eef1f6;
  pointer-events: none;
}

.wallpaper-image,
.wallpaper-fill {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  display: block;
  object-fit: cover;
  object-position: var(--wallpaper-focus, center center);
  pointer-events: none;
  -webkit-user-select: none;
  user-select: none;
  -webkit-user-drag: none;
}

.wallpaper-contain .wallpaper-image {
  object-fit: contain;
}

.wallpaper-fill {
  filter: blur(28px) brightness(0.78) saturate(1.15);
  transform: scale(1.12);
}

.wallpaper::after {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(
    180deg,
    rgba(245, 246, 248, var(--wallpaper-veil, 0.24)),
    rgba(245, 246, 248, calc(var(--wallpaper-veil, 0.24) * 0.55))
  );
}

.shell {
  position: relative;
  z-index: 1;
  height: 100%;
  max-width: 720px;
  margin: 0 auto;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  padding: env(safe-area-inset-top) env(safe-area-inset-right) 0 env(safe-area-inset-left);
}

.today-panel {
  flex: none;
  margin: 8px 8px 8px;
  padding: 9px 12px 10px;
  display: flex;
  flex-direction: column;
  gap: 7px;
  border-radius: 14px;
  background: var(--surface);
  box-shadow: 0 4px 14px rgba(15, 23, 42, 0.04);
}

.today-meter-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.today-meter-title {
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}

.today-meter-title strong {
  font-size: 13px;
  color: var(--text);
  white-space: nowrap;
}

.today-meter-title span {
  font-size: 11px;
  color: var(--muted);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.today-meter-count {
  font-size: 11px;
  color: var(--muted);
  white-space: nowrap;
}

.today-track {
  position: relative;
  height: 5px;
  border-radius: 999px;
  background: #e8ecf2;
  overflow: hidden;
}

.today-fill {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--brand);
  transition: width 0.35s ease;
}

.today-next {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
  min-width: 0;
}

.today-next-info {
  flex: 1 1 150px;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.today-next-title {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.today-tag {
  flex: none;
  padding: 2px 6px;
  border-radius: 999px;
  background: var(--brand-soft);
  color: var(--brand);
  font-size: 9px;
  font-weight: 700;
  line-height: 1.2;
  white-space: nowrap;
}

.today-next-title strong {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
  color: var(--text);
}

.today-next-meta {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 11px;
  color: var(--muted);
}

.today-next-empty {
  color: var(--muted);
  font-size: 12px;
}

.today-widget-btn {
  align-self: center;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  padding: 5px 10px;
  border: 1px dashed var(--brand-border);
  border-radius: 999px;
  background: var(--brand-soft);
  color: var(--brand);
  font: inherit;
  font-size: 11px;
  line-height: 1.2;
  cursor: pointer;
}

.today-widget-btn:disabled {
  opacity: 0.6;
  cursor: default;
}

.today-footer-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

/*
 * 底部停靠栏：页签占满左侧，右侧留出固定宽度的方形菜单按钮。
 * 安全区加在整条 dock 上，方形按钮保持真正的正方形（不随安全区被拉长）。
 */
.dock {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 0 6px env(safe-area-inset-bottom) 0;
  border-top: 1px solid var(--line);
  background: rgba(255, 255, 255, 0.92);
  touch-action: pan-y;
  -webkit-user-select: none;
  user-select: none;
}

.page-tabs {
  position: relative;
  display: flex;
  flex: 1;
  min-width: 0;
  align-items: stretch;
  border-top: 0;
  background: transparent;
  white-space: nowrap;
  touch-action: pan-y;
}

.dock-menu-btn {
  flex: none;
  width: 52px;
  height: 52px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 0;
  /* 三条杠按钮与三个页签同风格：无边框、无底色，仅保留文字级配色与正方形点击区 */
  border: 0;
  border-radius: 0;
  background: transparent;
  color: var(--muted);
  cursor: pointer;
  touch-action: manipulation;
  transition: transform 160ms cubic-bezier(0.22, 0.61, 0.36, 1), color 160ms ease;
}

.dock-menu-btn:active {
  transform: scale(0.94);
}

.dock-menu-btn:hover,
.dock-menu-btn:focus-visible {
  color: var(--brand);
  outline: none;
}

.dock-menu-btn.open {
  background: transparent;
  color: var(--brand);
}

.dock-menu-glyph {
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 4px;
  width: 18px;
  height: 16px;
  transition: transform 200ms ease;
}

.dock-menu-glyph i {
  display: block;
  width: 100%;
  height: 2px;
  border-radius: 2px;
  background: currentColor;
}

.dock-menu-btn.open .dock-menu-glyph {
  transform: rotate(90deg);
}

/* 菜单遮罩：点击空白关闭；不覆盖底部停靠栏，方便再次点按钮收起 */
.dock-menu-scrim {
  position: fixed;
  inset: 0;
  z-index: 8;
  background: rgba(16, 22, 36, 0.18);
  animation: dock-scrim-in 140ms ease-out;
}

.dock-menu-panel {
  position: absolute;
  right: 10px;
  bottom: calc(100% + 12px);
  z-index: 10;
  width: min(196px, calc(100vw - 20px));
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 6px;
  border-radius: 18px;
  background: var(--surface);
  box-shadow: 0 18px 42px rgba(15, 23, 42, 0.24);
  transform-origin: bottom right;
  animation: dock-menu-in 180ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.dock-menu-title {
  margin: 0 2px 4px;
  padding: 7px 9px 8px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: var(--muted);
  border-bottom: 1px solid var(--line);
}

.dock-menu-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-width: 0;
  padding: 11px 10px;
  font: inherit;
  font-size: 13.5px;
  font-weight: 500;
  line-height: 1.25;
  text-align: left;
  color: var(--text);
  background: transparent;
  border: 0;
  border-radius: 10px;
  cursor: pointer;
}

.dock-menu-item:hover,
.dock-menu-item:focus-visible {
  background: var(--brand-soft);
  outline: none;
}

.dock-menu-item:active {
  background: var(--brand-soft);
  transform: scale(0.98);
}

@keyframes dock-scrim-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

@keyframes dock-menu-in {
  from {
    opacity: 0;
    transform: scale(0.88) translateY(8px);
  }
  to {
    opacity: 1;
    transform: scale(1) translateY(0);
  }
}

.dock-menu-fade-enter-active,
.dock-menu-fade-leave-active {
  transition: opacity 140ms ease;
}

.dock-menu-fade-enter-from,
.dock-menu-fade-leave-to {
  opacity: 0;
}

.dock-menu-pop-enter-active,
.dock-menu-pop-leave-active {
  transition: opacity 140ms ease, transform 140ms ease;
}

.dock-menu-pop-enter-from,
.dock-menu-pop-leave-to {
  opacity: 0;
  transform: scale(0.9) translateY(8px);
}

.tab {
  flex: 1;
  min-width: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font: inherit;
  font-size: 14px;
  line-height: 1;
  min-height: 52px;
  padding: 0;
  border: 0;
  border-radius: 0;
  background: transparent;
  color: var(--muted);
  cursor: pointer;
  touch-action: pan-y;
}

.tab.active {
  background: transparent;
  color: var(--brand);
  font-weight: 600;
}

.tab-indicator {
  position: absolute;
  top: 0;
  left: 0;
  z-index: 1;
  width: 33.3333%;
  height: 3px;
  border-radius: 0 0 3px 3px;
  background: var(--brand);
  transform: translateX(0);
  transition: transform 280ms cubic-bezier(0.22, 0.61, 0.36, 1);
  pointer-events: none;
}

.tab-indicator.mid {
  transform: translateX(100%);
}

.tab-indicator.right {
  transform: translateX(200%);
}

.week-pill {
  display: inline-flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  font: inherit;
  font-size: 12px;
  line-height: 1;
  color: var(--brand);
  background: transparent;
  border: 1px solid transparent;
  padding: 8px 12px;
  border-radius: 999px;
  cursor: pointer;
  white-space: nowrap;
}

.week-pill:active {
  opacity: 0.65;
}

.week-pill-main {
  font-weight: 500;
}

.week-pill-range {
  font-size: 9px;
  line-height: 1;
  font-weight: 500;
  opacity: 0.72;
}

.page-viewport {
  flex: 1;
  min-height: 0;
  width: 100%;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  transition: transform 220ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.grid {
  flex: 1;
  min-height: 0;
  margin: 0 8px;
  display: grid;
  grid-template-columns: 46px repeat(7, minmax(0, 1fr));
  grid-template-rows: minmax(28px, auto) repeat(10, minmax(42px, 1fr));
  gap: 2px;
  overflow-y: auto;
  background: var(--surface);
  border-radius: 14px;
  padding: 4px;
  touch-action: pan-y;
  -webkit-user-select: none;
  user-select: none;
  transition: transform 220ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.grid.swiping,
.page-viewport.swiping {
  transition: none !important;
}

.grid.course-dragging,
.grid.course-dragging .course {
  touch-action: none;
}

.group-label {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 1px 3px;
  font-size: 10px;
  font-weight: 600;
  line-height: 1.2;
  letter-spacing: 0.02em;
  color: var(--muted);
  white-space: nowrap;
}

.group-label::after {
  content: '';
  flex: 1;
  height: 1px;
  border-radius: 1px;
  background: var(--line);
}

.corner,
.day-head {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 1px;
  padding: 1px 0;
  font-size: 11px;
  line-height: 1.1;
  color: var(--muted);
}

.day-date {
  font-size: 9px;
  line-height: 1;
  font-variant-numeric: tabular-nums;
  opacity: 0.82;
}

.period {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
}

.period-index {
  font-size: 12px;
  font-weight: 600;
}

.period-time {
  font-size: 8px;
  color: var(--muted);
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.period-block {
  gap: 2px;
}

.cell {
  background: #fafbfc;
  border-radius: 6px;
  border: 0;
  padding: 0;
  width: 100%;
  height: 100%;
  cursor: pointer;
}

.cell:active {
  background: var(--brand-soft);
}

.cell.drag-target {
  background: var(--brand-soft);
  box-shadow: inset 0 0 0 2px var(--brand);
}

.cell.drag-target-blocked {
  background: rgba(214, 69, 69, 0.12);
  box-shadow: inset 0 0 0 2px #d64545;
}

.course {
  touch-action: pan-y;
  -webkit-touch-callout: none;
  cursor: grab;
  z-index: 1;
  overflow: hidden;
  border-radius: 8px;
  border: 0;
  padding: 4px;
  width: 100%;
  height: 100%;
  color: #fff;
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 1px;
  font-size: 10px;
  line-height: 1.25;
  min-width: 0;
  text-align: left;
  cursor: pointer;
}

.course.dragging {
  opacity: 0.28;
}

.course-drag-ghost {
  position: fixed;
  z-index: 80;
  display: flex;
  flex-direction: column;
  gap: 2px;
  width: 94px;
  padding: 6px 7px;
  border-radius: 11px;
  color: #fff;
  font-size: 10px;
  line-height: 1.25;
  box-shadow: 0 14px 34px rgba(15, 23, 42, 0.3);
  transform: translate(-50%, -68%);
  pointer-events: none;
  opacity: 0.97;
}

.course-drag-ghost strong {
  font-size: 11px;
  font-weight: 700;
  word-break: break-all;
}

.course-drag-ghost span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  opacity: 0.9;
}

.course-drag-ghost .course-drag-hint {
  margin-top: 2px;
  padding-top: 3px;
  border-top: 1px solid rgba(255, 255, 255, 0.25);
  font-size: 8.5px;
  white-space: normal;
}

.course:active {
  filter: brightness(0.94);
}

.course strong {
  font-size: 11px;
  font-weight: 600;
  word-break: break-all;
}

.course.has-sticker strong,
.day-course.has-sticker strong {
  padding-right: 19px;
}

.course .course-sticker,
.day-course .course-sticker {
  position: absolute;
  top: 3px;
  right: 3px;
  z-index: 2;
  padding: 1px 4px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.92);
  color: #1f2430;
  font-size: 7.5px;
  font-weight: 700;
  line-height: 1.35;
  letter-spacing: 0.02em;
  opacity: 1;
  overflow: visible;
  box-shadow: 0 2px 6px rgba(15, 23, 42, 0.18);
  pointer-events: none;
}

.day-course .course-sticker {
  top: 8px;
  right: 8px;
  padding: 2px 6px;
  font-size: 9px;
}

.course span {
  opacity: 0.92;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.daily {
  flex: 1;
  min-height: 0;
  margin: 0 8px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  touch-action: pan-y;
  -webkit-user-select: none;
  user-select: none;
}

.day-chips {
  display: flex;
  gap: 4px;
}

.day-chip {
  position: relative;
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  font: inherit;
  font-size: 11px;
  line-height: 1;
  padding: 7px 0 12px;
  text-align: center;
  color: var(--muted);
  background: rgba(255, 255, 255, 0.78);
  border: 1px solid var(--line);
  border-radius: 10px;
  cursor: pointer;
  white-space: nowrap;
}

.day-chip-date {
  font-size: 9px;
  line-height: 1;
  font-weight: 400;
  font-variant-numeric: tabular-nums;
  opacity: 0.72;
}

.day-chip.active .day-chip-date {
  opacity: 0.9;
}

.day-chip.active {
  background: var(--brand);
  border-color: var(--brand);
  color: #fff;
  font-weight: 600;
}

.day-chip.today::after {
  content: '';
  position: absolute;
  left: 50%;
  bottom: 4px;
  width: 4px;
  height: 4px;
  border-radius: 50%;
  transform: translateX(-50%);
  background: currentColor;
  opacity: 0.85;
}

.day-content {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  animation: day-in 220ms ease-out;
}

.day-content.day-slide-next {
  animation: page-slide-next 260ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.day-content.day-slide-prev {
  animation: page-slide-prev 260ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.day-schedule {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  border-radius: 14px;
  background: var(--surface);
  padding: 4px;
  -webkit-overflow-scrolling: touch;
  touch-action: pan-y;
}

.day-schedule-inner {
  display: grid;
  grid-template-columns: 58px minmax(0, 1fr);
  grid-template-rows: repeat(10, minmax(44px, 1fr));
  gap: 2px;
  min-height: 100%;
}

.day-time {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
}

.day-period-index {
  font-size: 12px;
  font-weight: 600;
  color: var(--text);
}

.day-period-time {
  font-size: 10px;
  color: var(--muted);
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.day-period-block {
  gap: 2px;
}

.day-slot {
  background: #fafbfc;
  border-radius: 8px;
}

.day-course {
  z-index: 1;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  min-width: 0;
  padding: 10px 12px;
  border: 0;
  border-radius: 10px;
  color: #fff;
  font-size: 12px;
  line-height: 1.3;
  text-align: left;
  overflow: hidden;
  cursor: pointer;
}

.day-course strong {
  font-size: 13px;
  font-weight: 600;
  word-break: break-all;
}

.day-course span {
  opacity: 0.92;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.day-empty {
  flex: 1;
  min-height: 0;
  display: grid;
  place-items: center;
  border-radius: 14px;
  background: var(--surface);
  color: var(--muted);
  font-size: 14px;
}

.foot {
  position: relative;
  z-index: 9;
  display: flex;
  flex-direction: column;
  gap: 0;
  padding: 0;
  flex: none;
}

.overlay {
  position: fixed;
  inset: 0;
  z-index: 10;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: max(16px, env(safe-area-inset-top)) max(16px, env(safe-area-inset-right))
    max(16px, env(safe-area-inset-bottom)) max(16px, env(safe-area-inset-left));
  background: rgba(20, 25, 40, 0.45);
  animation: overlay-in 160ms ease-out;
}

.editor {
  width: 100%;
  max-width: 380px;
  max-height: 90vh;
  overflow-y: auto;
  background: #fff;
  border-radius: 16px;
  padding: 18px 16px 14px;
  box-shadow: 0 18px 50px rgba(0, 0, 0, 0.22);
  display: flex;
  flex-direction: column;
  gap: 12px;
  animation: editor-in 220ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.editor h2 {
  margin: 0;
  font-size: 16px;
}

.editor h3 {
  margin: 0 0 6px;
  font-size: 13px;
  color: var(--text);
}

.field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 12px;
  color: var(--muted);
  flex: 1;
  min-width: 0;
}

.field input,
.field select,
.field textarea {
  width: 100%;
  min-width: 0;
  font: inherit;
  font-size: 14px;
  color: var(--text);
  padding: 8px 10px;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: #fff;
}

.field input:focus,
.field select:focus,
.field textarea:focus {
  outline: 2px solid var(--brand-ring);
  border-color: var(--brand);
}

.share-mode {
  display: flex;
}

.share-text {
  font-family: ui-monospace, 'SFMono-Regular', Consolas, monospace !important;
  font-size: 11px !important;
  line-height: 1.5;
  word-break: break-all;
  background: #fafbfc !important;
  resize: vertical;
}

.share-summary {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 9px 10px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: #f7f8fa;
  font-size: 12px;
}

.share-summary strong {
  color: var(--text);
  font-size: 12px;
}

.share-summary span {
  color: var(--muted);
  font-size: 11px;
  line-height: 1.45;
}

.share-buttons {
  flex-wrap: wrap;
}

.share-qr-panel {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding: 10px;
  border: 1px solid var(--line);
  border-radius: 12px;
  background: #f7f8fa;
}

.share-qr-panel .hint {
  text-align: center;
}

.share-qr-image {
  display: block;
  width: min(100%, 240px);
  height: auto;
  padding: 6px;
  border-radius: 10px;
  background: #fff;
  box-shadow: 0 4px 16px rgba(15, 23, 42, 0.08);
}

.share-qr-loading {
  padding: 20px 0;
}

.share-qr-actions {
  width: 100%;
  margin-top: 0;
}

.link-btn {
  padding: 0;
  border: 0;
  background: none;
  color: var(--brand);
  font: inherit;
  text-decoration: underline;
  text-underline-offset: 2px;
  cursor: pointer;
}

.link-btn:disabled {
  opacity: 0.6;
  cursor: default;
}

.row {
  display: flex;
  gap: 8px;
}

.colors {
  border: 0;
  padding: 0;
  margin: 0;
}

.colors legend {
  padding: 0;
  margin-bottom: 4px;
  font-size: 12px;
  color: var(--muted);
}

.swatches {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.swatch {
  width: 28px;
  height: 28px;
  padding: 0;
  border: 0;
  border-radius: 50%;
  cursor: pointer;
  box-shadow: inset 0 0 0 2px rgba(255, 255, 255, 0.5);
}

.swatch.active {
  box-shadow: 0 0 0 2px #fff, 0 0 0 4px var(--text);
}

.color-picker {
  display: inline-flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  font-size: 10px;
  color: var(--muted);
  cursor: pointer;
}

.color-picker input[type='color'] {
  width: 30px;
  height: 30px;
  padding: 0;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: #fff;
  cursor: pointer;
}

.file-input {
  display: none;
}

.error {
  margin: 0;
  font-size: 12px;
  color: #d64545;
}

.notice {
  margin: 0;
  font-size: 12px;
  color: #2f7d4f;
  line-height: 1.5;
}

.note {
  margin: 0;
  font-size: 12px;
  color: #5a6275;
  line-height: 1.5;
}

.hint {
  margin: 0;
  font-size: 11px;
  line-height: 1.5;
  color: var(--muted);
}

.buttons {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 2px;
}

.spacer {
  flex: 1;
}

.btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font: inherit;
  font-size: 14px;
  padding: 8px 14px;
  border-radius: 8px;
  border: 1px solid var(--line);
  background: #fff;
  color: var(--text);
  cursor: pointer;
  text-decoration: none;
}

.btn.primary {
  background: var(--brand);
  border-color: var(--brand);
  color: #fff;
}

.btn.danger {
  background: #fff;
  border-color: #f0c4c4;
  color: #d64545;
}

.btn.small {
  font-size: 12px;
  padding: 5px 10px;
}

.btn:disabled {
  opacity: 0.55;
  cursor: default;
}

.reminder-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-top: 10px;
  border-top: 1px solid var(--line);
}

.reminder-item {
  display: flex;
  align-items: center;
  gap: 8px;
}

.reminder-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-size: 12px;
  color: var(--muted);
}

.reminder-main strong {
  font-size: 14px;
  color: var(--text);
  font-weight: 600;
  word-break: break-all;
}

.week-grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 8px;
}

.week-choice {
  font: inherit;
  font-size: 14px;
  padding: 10px 0;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: #f7f8fa;
  color: var(--text);
  cursor: pointer;
}

.week-choice.active {
  background: var(--brand);
  border-color: var(--brand);
  color: #fff;
  font-weight: 600;
}

.week-choice.current:not(.active) {
  border-color: var(--brand);
  color: var(--brand);
  box-shadow: 0 0 0 2px var(--brand-ring);
  font-weight: 600;
}

.semester-setting {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-top: 10px;
  border-top: 1px solid var(--line);
}

.semester-status {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 12px;
  color: var(--muted);
}

.semester-status > span {
  flex: 1;
  min-width: 110px;
}

.appearance-section {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.appearance-section + .appearance-section {
  padding-top: 12px;
  border-top: 1px solid var(--line);
}

.display-row {
  display: flex;
  align-items: center;
  gap: 10px;
}

.display-label {
  flex: none;
  min-width: 56px;
  font-size: 12px;
  color: var(--muted);
}

.segmented {
  flex: 1;
  min-width: 0;
  display: flex;
  gap: 2px;
  padding: 2px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: #f2f4f7;
}

.seg-btn {
  flex: 1;
  min-width: 0;
  padding: 7px 4px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--muted);
  font: inherit;
  font-size: 12px;
  line-height: 1.2;
  white-space: nowrap;
  cursor: pointer;
}

.seg-btn.active {
  background: var(--brand);
  color: #fff;
  font-weight: 600;
  box-shadow: 0 1px 4px rgba(15, 23, 42, 0.12);
}

.veil-row {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.veil-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  color: var(--muted);
}

.veil-head strong {
  font-size: 12px;
  font-weight: 600;
  color: var(--text);
  font-variant-numeric: tabular-nums;
}

.range {
  width: 100%;
  height: 28px;
  margin: 0;
  accent-color: var(--brand);
  cursor: pointer;
}

.about-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 12px;
  border: 1px solid var(--line);
  border-radius: 12px;
  background: #fafbfc;
}

.about-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
}

.about-head strong {
  font-size: 16px;
  color: var(--text);
}

.about-version {
  font-size: 11px;
  color: var(--muted);
  font-variant-numeric: tabular-nums;
}

.about-links {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 2px;
}

.about-links .btn:active {
  opacity: 0.75;
}

.contributors {
  margin-top: 0;
}

.contributor-link {
  color: var(--brand);
  font-weight: 600;
  text-decoration: none;
}

.contributor-link:active {
  opacity: 0.75;
}

.about-notify {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 4px;
  padding-top: 10px;
  border-top: 1px dashed var(--line);
}

.about-notify .setting-copy .hint {
  margin: 0;
}

.about-notify-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.about-interval {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--muted);
}

.about-interval select {
  font: inherit;
  font-size: 12px;
  padding: 5px 8px;
  color: var(--text);
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 8px;
}

.about-notify .hint {
  margin: 0;
}

.about-copy {
  opacity: 0.82;
}

.update-status {
  word-break: break-word;
}

.update-head {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 8px;
}

.update-version {
  font-size: 16px;
  font-weight: 700;
  color: var(--brand);
  font-variant-numeric: tabular-nums;
}

.update-head strong {
  min-width: 0;
  font-size: 13px;
  color: var(--text);
  word-break: break-word;
}

.update-notes {
  max-height: 220px;
  overflow-y: auto;
  padding: 10px 12px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: #f7f8fa;
  font-size: 12px;
  line-height: 1.6;
  color: var(--text);
  white-space: pre-wrap;
  word-break: break-word;
}

.update-buttons {
  flex-wrap: wrap;
}

.update-fallback {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 9px 11px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: #f7f8fa;
}

.update-fallback p {
  margin: 0;
}

.update-fallback strong {
  color: var(--text);
  font-variant-numeric: tabular-nums;
  word-break: break-all;
}

.update-fallback-actions {
  margin-top: 0;
  flex-wrap: wrap;
}

.setting-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
}

.hud-mode-row {
  align-items: flex-start;
}

.hud-mode-switch {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 3px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.06);
}

.hud-mode-btn {
  font: inherit;
  font-size: 12px;
  line-height: 1;
  padding: 7px 10px;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: var(--muted);
  cursor: pointer;
  white-space: nowrap;
}

.hud-mode-btn.active {
  background: #fff;
  color: var(--brand);
  font-weight: 600;
  box-shadow: 0 1px 4px rgba(15, 23, 42, 0.12);
}

.hud-mode-btn:disabled {
  opacity: 0.55;
}

.hud-buttons {
  flex-wrap: wrap;
}

.setting-copy {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.setting-copy strong {
  font-size: 14px;
  color: var(--text);
}

.switch {
  flex: none;
  width: 48px;
  height: 28px;
  padding: 0;
  border: 1px solid transparent;
  border-radius: 999px;
  background: #dfe3ea;
  cursor: pointer;
  transition:
    background-color 0.22s ease,
    box-shadow 0.22s ease;
}

.switch.on {
  background: var(--brand);
  box-shadow: 0 0 0 3px var(--brand-ring);
}

.switch-knob {
  position: absolute;
  top: 3px;
  left: 3px;
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: #fff;
  box-shadow: 0 2px 6px rgba(15, 23, 42, 0.22);
  transition: transform 0.22s cubic-bezier(0.22, 0.61, 0.36, 1);
}

.switch.on .switch-knob {
  transform: translateX(20px);
}

.wallpaper-preview {
  height: 120px;
  border-radius: 12px;
  border: 1px solid var(--line);
  background-color: #eef1f6;
  background-size: cover;
  background-position: var(--wallpaper-focus, center);
}

.splash-image-preview {
  height: 110px;
  border-radius: 12px;
  border: 1px solid var(--line);
  background-color: #eef1f6;
  background-size: cover;
  background-position: center;
}

.splash-setting-buttons {
  flex-wrap: wrap;
}

.splash {
  position: fixed;
  inset: 0;
  z-index: 100;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  justify-content: flex-end;
  padding:
    calc(24px + env(safe-area-inset-top))
    calc(22px + env(safe-area-inset-right))
    calc(34px + env(safe-area-inset-bottom))
    calc(22px + env(safe-area-inset-left));
  overflow: hidden;
  color: #fff;
  background: linear-gradient(155deg, var(--brand) 0%, #25365f 54%, #141b2e 100%);
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
  -webkit-user-select: none;
  user-select: none;
}

.splash::before,
.splash::after {
  content: '';
  position: absolute;
  z-index: 0;
  border-radius: 50%;
  pointer-events: none;
}

.splash::before {
  top: -20vw;
  right: -22vw;
  width: 70vw;
  height: 70vw;
  max-width: 520px;
  max-height: 520px;
  background: radial-gradient(circle at 35% 35%, rgba(255, 255, 255, 0.34), rgba(255, 255, 255, 0) 68%);
}

.splash::after {
  bottom: -18vw;
  left: -24vw;
  width: 58vw;
  height: 58vw;
  max-width: 440px;
  max-height: 440px;
  background: radial-gradient(circle at 60% 40%, rgba(255, 255, 255, 0.18), rgba(255, 255, 255, 0) 70%);
}

.splash-poster-image,
.splash-card-bg {
  position: absolute;
  inset: 0;
  z-index: 0;
  width: 100%;
  height: 100%;
  object-fit: cover;
  pointer-events: none;
  -webkit-user-drag: none;
}

.splash-poster-image {
  animation: splash-zoom 5.5s ease-out both;
}

.splash-scrim {
  position: absolute;
  inset: 0;
  z-index: 1;
  background: linear-gradient(
    180deg,
    rgba(6, 10, 22, 0.12) 0%,
    rgba(6, 10, 22, 0.06) 36%,
    rgba(6, 10, 22, 0.68) 100%
  );
  pointer-events: none;
}

.splash-brand {
  position: relative;
  z-index: 2;
  display: flex;
  align-items: center;
  gap: 12px;
  max-width: 100%;
  text-align: left;
  animation: splash-rise 0.55s 0.06s ease-out both;
}

.splash-brand-copy {
  min-width: 0;
}

.splash-mark {
  flex: none;
  display: grid;
  place-items: center;
  width: 48px;
  height: 48px;
  border-radius: 15px;
  background: rgba(255, 255, 255, 0.94);
  color: var(--brand);
  font-size: 23px;
  font-weight: 800;
  line-height: 1;
  letter-spacing: -0.04em;
  box-shadow: 0 10px 30px rgba(0, 0, 0, 0.2);
  animation: splash-pop 0.55s cubic-bezier(0.22, 0.61, 0.36, 1) both;
}

.splash-title {
  font-size: 30px;
  font-weight: 800;
  line-height: 1.08;
  letter-spacing: -0.02em;
  text-shadow: 0 2px 18px rgba(0, 0, 0, 0.24);
}

.splash-subtitle {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.4;
  opacity: 0.86;
  text-shadow: 0 1px 10px rgba(0, 0, 0, 0.28);
}

.splash-skip {
  position: absolute;
  top: calc(14px + env(safe-area-inset-top));
  right: calc(14px + env(safe-area-inset-right));
  z-index: 3;
  padding: 6px 11px;
  border-radius: 999px;
  background: rgba(0, 0, 0, 0.26);
  color: rgba(255, 255, 255, 0.92);
  font-size: 10px;
  line-height: 1.2;
  letter-spacing: 0.02em;
  pointer-events: none;
}

/* 居中卡片样式 */
.splash-card {
  align-items: center;
  justify-content: center;
  gap: 18px;
}

.splash-card::before {
  inset: 0;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  width: auto;
  height: auto;
  max-width: none;
  max-height: none;
  border-radius: 0;
  background: linear-gradient(180deg, rgba(8, 12, 24, 0.28), rgba(8, 12, 24, 0.56));
  z-index: 1;
}

.splash-card::after {
  display: none;
}

.splash-card-bg {
  filter: blur(28px) brightness(0.62) saturate(1.12);
  transform: scale(1.15);
}

.splash-photo-card {
  position: relative;
  z-index: 2;
  display: grid;
  place-items: center;
  width: min(62vw, 236px);
  aspect-ratio: 3 / 4;
  overflow: hidden;
  border: 4px solid rgba(255, 255, 255, 0.72);
  border-radius: 24px;
  background: #1b2744;
  box-shadow: 0 24px 60px rgba(0, 0, 0, 0.38);
  animation: splash-pop 0.55s cubic-bezier(0.22, 0.61, 0.36, 1) both;
}

.splash-photo-card img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
  -webkit-user-drag: none;
}

.splash-photo-card-fallback {
  background:
    radial-gradient(circle at 25% 20%, rgba(255, 255, 255, 0.28), transparent 52%),
    linear-gradient(145deg, var(--brand), #24345c);
}

.splash-ring {
  position: absolute;
  width: 68%;
  aspect-ratio: 1;
  border: 1px solid rgba(255, 255, 255, 0.42);
  border-radius: 50%;
}

.splash-ring-small {
  width: 42%;
  border-color: rgba(255, 255, 255, 0.28);
}

.splash-card .splash-brand {
  align-items: center;
  gap: 10px;
  animation-delay: 0.12s;
}

.splash-card .splash-mark {
  width: 40px;
  height: 40px;
  border-radius: 13px;
  font-size: 19px;
}

.splash-card .splash-title {
  font-size: 24px;
}

.splash-card .splash-subtitle {
  font-size: 11px;
}

/* 极简标志样式 */
.splash-minimal {
  align-items: center;
  justify-content: center;
  text-align: center;
  background: linear-gradient(150deg, var(--brand) 0%, #2a3c69 56%, #151d33 100%);
}

.splash-minimal .splash-brand {
  flex-direction: column;
  gap: 14px;
  text-align: center;
  animation-delay: 0.06s;
}

.splash-minimal .splash-mark {
  width: 72px;
  height: 72px;
  border-radius: 22px;
  font-size: 35px;
}

.splash-minimal .splash-title {
  font-size: 38px;
}

.splash-minimal .splash-subtitle {
  margin-top: 7px;
  font-size: 13px;
}

.splash-orb {
  position: absolute;
  z-index: 1;
  border-radius: 50%;
  pointer-events: none;
  filter: blur(2px);
}

.splash-orb-a {
  top: -16vw;
  right: -18vw;
  width: 62vw;
  height: 62vw;
  max-width: 460px;
  max-height: 460px;
  background: radial-gradient(circle at 35% 35%, rgba(255, 255, 255, 0.34), rgba(255, 255, 255, 0) 68%);
}

.splash-orb-b {
  bottom: -20vw;
  left: -22vw;
  width: 68vw;
  height: 68vw;
  max-width: 500px;
  max-height: 500px;
  background: radial-gradient(circle at 60% 40%, rgba(255, 255, 255, 0.18), rgba(255, 255, 255, 0) 70%);
}

.splash-fade-enter-active,
.splash-fade-leave-active {
  transition: opacity 0.32s ease;
}

.splash-fade-enter-from,
.splash-fade-leave-to {
  opacity: 0;
}

@keyframes splash-pop {
  from {
    opacity: 0;
    transform: scale(0.82) translateY(8px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

@keyframes splash-rise {
  from {
    opacity: 0;
    transform: translateY(14px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

@keyframes splash-zoom {
  from {
    transform: scale(1.08);
  }
  to {
    transform: scale(1);
  }
}

.toast {
  position: fixed;
  left: 50%;
  bottom: calc(68px + env(safe-area-inset-bottom));
  transform: translateX(-50%);
  z-index: 20;
  pointer-events: none;
  max-width: min(92vw, 520px);
  padding: 10px 14px;
  border-radius: 10px;
  background: rgba(31, 36, 48, 0.92);
  color: #fff;
  font-size: 12px;
  line-height: 1.5;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.2);
  animation: toast-in 200ms ease-out;
}

/* ---------- 壁纸覆盖所有版面（非玻璃） ---------- */
.has-wallpaper .grid,
.has-wallpaper .day-schedule,
.has-wallpaper .day-empty {
  background: rgba(255, 255, 255, 0.48);
}

.has-wallpaper .cell,
.has-wallpaper .day-slot {
  background: rgba(255, 255, 255, 0.32);
}

.has-wallpaper .cell:active {
  background: var(--brand-soft);
}

.has-wallpaper .dock {
  background: rgba(255, 255, 255, 0.66);
  border-top-color: rgba(255, 255, 255, 0.55);
}

.has-wallpaper .day-chip {
  background: rgba(255, 255, 255, 0.52);
  color: #4d5565;
}

.has-wallpaper .day-chip.active {
  background: var(--brand);
  border-color: var(--brand);
  color: #fff;
}

.has-wallpaper .tab {
  color: #4d5565;
}

.has-wallpaper .tab.active {
  color: var(--brand);
}

.has-wallpaper .editor {
  background: rgba(255, 255, 255, 0.9);
}

.has-wallpaper .overlay {
  background: rgba(20, 25, 40, 0.32);
}

.has-wallpaper .week-choice {
  background: rgba(255, 255, 255, 0.55);
}

.has-wallpaper .btn:not(.primary):not(.danger) {
  background: rgba(255, 255, 255, 0.7);
}

.has-wallpaper .segmented {
  background: rgba(255, 255, 255, 0.48);
  border-color: rgba(255, 255, 255, 0.55);
}

.has-wallpaper .seg-btn {
  color: #4d5565;
}

.has-wallpaper .seg-btn.active {
  color: #fff;
}

.has-wallpaper .about-card {
  background: rgba(255, 255, 255, 0.4);
  border-color: rgba(255, 255, 255, 0.55);
}

.has-wallpaper .update-notes {
  background: rgba(255, 255, 255, 0.36);
  border-color: rgba(255, 255, 255, 0.5);
}

.has-wallpaper .update-fallback {
  background: rgba(255, 255, 255, 0.32);
  border-color: rgba(255, 255, 255, 0.5);
}

.has-wallpaper .today-panel {
  background: rgba(255, 255, 255, 0.52);
}

.has-wallpaper .today-track {
  background: rgba(255, 255, 255, 0.45);
}

.has-wallpaper .group-label::after {
  background: rgba(255, 255, 255, 0.55);
}

/* ---------- 液态玻璃（Liquid Glass） ---------- */
.liquid-glass .wallpaper::after {
  background: linear-gradient(
    180deg,
    rgba(245, 246, 248, calc(var(--wallpaper-veil, 0.24) * 0.65)),
    rgba(245, 246, 248, calc(var(--wallpaper-veil, 0.24) * 0.25))
  );
}

.liquid-glass .grid,
.liquid-glass .day-schedule,
.liquid-glass .day-empty {
  background: linear-gradient(
    135deg,
    rgba(255, 255, 255, 0.46),
    rgba(255, 255, 255, 0.2) 46%,
    rgba(255, 255, 255, 0.34)
  );
  border: 1px solid rgba(255, 255, 255, 0.55);
  box-shadow:
    0 10px 28px rgba(15, 23, 42, 0.1),
    inset 0 1px 0 rgba(255, 255, 255, 0.55);
  -webkit-backdrop-filter: blur(20px) saturate(160%);
  backdrop-filter: blur(20px) saturate(160%);
}

.liquid-glass .dock {
  background: linear-gradient(
    180deg,
    rgba(255, 255, 255, 0.48),
    rgba(255, 255, 255, 0.28)
  );
  border-top: 1px solid rgba(255, 255, 255, 0.55);
  box-shadow:
    0 -8px 24px rgba(15, 23, 42, 0.08),
    inset 0 1px 0 rgba(255, 255, 255, 0.55);
  -webkit-backdrop-filter: blur(20px) saturate(160%);
  backdrop-filter: blur(20px) saturate(160%);
}

.liquid-glass .cell,
.liquid-glass .day-slot {
  background: rgba(255, 255, 255, 0.18);
  border: 1px solid rgba(255, 255, 255, 0.24);
}

.liquid-glass .cell:active {
  background: var(--brand-soft);
}

.liquid-glass .day-chip {
  background: rgba(255, 255, 255, 0.34);
  border-color: rgba(255, 255, 255, 0.5);
  color: #374151;
  -webkit-backdrop-filter: blur(12px) saturate(160%);
  backdrop-filter: blur(12px) saturate(160%);
}

.liquid-glass .day-chip.active {
  background: var(--brand);
  border-color: var(--brand);
  color: #fff;
}

.liquid-glass .tab {
  color: #374151;
}

.liquid-glass .tab.active {
  color: var(--brand);
}

.liquid-glass .editor {
  background: linear-gradient(
    150deg,
    rgba(255, 255, 255, 0.72),
    rgba(255, 255, 255, 0.5)
  );
  border: 1px solid rgba(255, 255, 255, 0.62);
  box-shadow:
    0 22px 60px rgba(15, 23, 42, 0.24),
    inset 0 1px 0 rgba(255, 255, 255, 0.65);
  -webkit-backdrop-filter: blur(26px) saturate(160%);
  backdrop-filter: blur(26px) saturate(160%);
}

.liquid-glass .overlay {
  background: rgba(20, 25, 40, 0.24);
  -webkit-backdrop-filter: blur(7px);
  backdrop-filter: blur(7px);
}

.liquid-glass .week-choice {
  background: rgba(255, 255, 255, 0.36);
  border-color: rgba(255, 255, 255, 0.48);
}

.liquid-glass .week-choice.active {
  background: var(--brand);
  border-color: var(--brand);
}

.liquid-glass .btn:not(.primary):not(.danger) {
  background: rgba(255, 255, 255, 0.46);
  border-color: rgba(255, 255, 255, 0.55);
}

.liquid-glass .course,
.liquid-glass .day-course {
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.26),
    0 5px 14px rgba(15, 23, 42, 0.12);
}

.liquid-glass .switch {
  background: rgba(255, 255, 255, 0.42);
  border-color: rgba(255, 255, 255, 0.55);
}

.liquid-glass .switch.on {
  background: var(--brand);
}

.liquid-glass .segmented {
  background: rgba(255, 255, 255, 0.26);
  border-color: rgba(255, 255, 255, 0.45);
}

.liquid-glass .seg-btn {
  color: #374151;
}

.liquid-glass .seg-btn.active {
  color: #fff;
}

.liquid-glass .about-card {
  background: rgba(255, 255, 255, 0.26);
  border-color: rgba(255, 255, 255, 0.5);
}

.liquid-glass .update-notes {
  background: rgba(255, 255, 255, 0.24);
  border-color: rgba(255, 255, 255, 0.45);
}

.liquid-glass .update-fallback {
  background: rgba(255, 255, 255, 0.22);
  border-color: rgba(255, 255, 255, 0.45);
}

.liquid-glass .today-panel {
  background: linear-gradient(
    135deg,
    rgba(255, 255, 255, 0.46),
    rgba(255, 255, 255, 0.2) 46%,
    rgba(255, 255, 255, 0.34)
  );
  border: 1px solid rgba(255, 255, 255, 0.55);
  box-shadow:
    0 10px 28px rgba(15, 23, 42, 0.1),
    inset 0 1px 0 rgba(255, 255, 255, 0.55);
  -webkit-backdrop-filter: blur(20px) saturate(160%);
  backdrop-filter: blur(20px) saturate(160%);
}

.liquid-glass .today-track {
  background: rgba(255, 255, 255, 0.32);
}

.liquid-glass .group-label::after {
  background: rgba(255, 255, 255, 0.5);
}

/* ---------- 课程状态：已结束置灰、进行中高亮 ---------- */
.course-state {
  margin-top: auto;
  align-self: flex-start;
  font-size: 8.5px;
  font-weight: 700;
  line-height: 1.15;
  white-space: nowrap;
}

.day-course .course-state {
  margin-top: 2px;
  font-size: 10px;
}

.course.ended,
.day-course.ended {
  filter: grayscale(1);
  opacity: 0.58;
}

.course.ended strong,
.day-course.ended strong {
  text-decoration: line-through;
}

.course.ongoing,
.day-course.ongoing {
  z-index: 2;
  box-shadow:
    0 0 0 2px #fff,
    0 0 0 4px var(--brand),
    0 8px 20px rgba(15, 23, 42, 0.18);
}

@keyframes day-in {
  from {
    opacity: 0;
    transform: translateY(6px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

.week-slide-next {
  animation: week-slide-next 260ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.week-slide-prev {
  animation: week-slide-prev 260ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.page-slide-next {
  animation: page-slide-next 260ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.page-slide-prev {
  animation: page-slide-prev 260ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

@keyframes week-slide-next {
  from {
    opacity: 0.45;
    transform: translateX(26px);
  }
  to {
    opacity: 1;
    transform: translateX(0);
  }
}

@keyframes week-slide-prev {
  from {
    opacity: 0.45;
    transform: translateX(-26px);
  }
  to {
    opacity: 1;
    transform: translateX(0);
  }
}

@keyframes page-slide-next {
  from {
    opacity: 0.4;
    transform: translateX(36px);
  }
  to {
    opacity: 1;
    transform: translateX(0);
  }
}

@keyframes page-slide-prev {
  from {
    opacity: 0.4;
    transform: translateX(-36px);
  }
  to {
    opacity: 1;
    transform: translateX(0);
  }
}

@keyframes overlay-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

@keyframes editor-in {
  from {
    opacity: 0;
    transform: translateY(10px) scale(0.98);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}

@keyframes toast-in {
  from {
    opacity: 0;
    transform: translate(-50%, 8px);
  }
  to {
    opacity: 1;
    transform: translate(-50%, 0);
  }
}
</style>
