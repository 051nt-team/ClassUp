import { Capacitor } from '@capacitor/core';
import { LocalNotifications } from '@capacitor/local-notifications';
import type { Reminder } from './types';
import { parseReminderDate } from './reminders';

const CHANNEL_ID = 'classup-reminders';
const SCHEDULE_VERSION_KEY = 'classup.reminders.scheduleVersion';
const CURRENT_SCHEDULE_VERSION = '2';

export interface ScheduleOutcome {
  warning?: string;
}

async function ensureChannel(): Promise<void> {
  await LocalNotifications.createChannel({
    id: CHANNEL_ID,
    name: '课程提醒',
    description: 'ClassUp 的课程与自定义时间提醒',
    importance: 4,
    visibility: 1,
    vibration: true,
  });
}

/** 申请通知权限并按需创建通知渠道；浏览器环境直接报错 */
export async function prepareNotificationPermission(): Promise<void> {
  if (!Capacitor.isNativePlatform()) {
    throw new Error('提醒功能需要在安卓 App 内使用');
  }
  const current = await LocalNotifications.checkPermissions();
  if (current.display !== 'granted') {
    const requested = await LocalNotifications.requestPermissions();
    if (requested.display !== 'granted') {
      throw new Error('通知权限未开启，请在系统设置中允许 ClassUp 发送通知');
    }
  }
  await ensureChannel();
}

/** 把提醒交给系统调度；重复提醒用 on 规则，一次性提醒用 at */
export async function scheduleReminder(reminder: Reminder): Promise<ScheduleOutcome> {
  const at = parseReminderDate(reminder.datetime);
  if (!at) throw new Error('提醒时间格式不正确');

  const on = { hour: at.getHours(), minute: at.getMinutes(), second: 0 };
  const schedule =
    reminder.repeat === 'none'
      ? { at, allowWhileIdle: true }
      : reminder.repeat === 'daily'
        ? { on, allowWhileIdle: true }
        : { on: { ...on, weekday: at.getDay() + 1 }, allowWhileIdle: true };

  const result = await LocalNotifications.schedule({
    notifications: [
      {
        id: reminder.notificationId,
        title: reminder.title,
        body: reminder.repeat === 'none' ? '时间到了' : 'ClassUp 课程提醒',
        schedule,
        channelId: CHANNEL_ID,
        autoCancel: true,
      },
    ],
  });
  return { warning: result.warning?.message };
}

export async function cancelReminderNotification(notificationId: number): Promise<void> {
  if (!Capacitor.isNativePlatform()) return;
  try {
    await LocalNotifications.cancel({ notifications: [{ id: notificationId }] });
  } catch {
    // 取消失败不影响本地列表清理
  }
}

/**
 * 旧版本安排每日/每周提醒时没有清零秒数，会固定偏移到添加提醒时的秒数。
 * 升级后仅在已有权限时静默重新调度一次，避免弹出权限窗口；不满足条件时下次再试。
 */
export async function migrateReminderSchedules(reminders: Reminder[]): Promise<void> {
  if (!Capacitor.isNativePlatform()) return;
  try {
    if (localStorage.getItem(SCHEDULE_VERSION_KEY) === CURRENT_SCHEDULE_VERSION) return;
    if (!reminders.length) {
      localStorage.setItem(SCHEDULE_VERSION_KEY, CURRENT_SCHEDULE_VERSION);
      return;
    }
    const permission = await LocalNotifications.checkPermissions();
    if (permission.display !== 'granted') return;
    const exact = await LocalNotifications.checkExactNotificationSetting();
    if (exact.exact_alarm !== 'granted') return;

    await ensureChannel();
    const now = Date.now();
    for (const reminder of reminders) {
      if (reminder.repeat === 'none') {
        const at = parseReminderDate(reminder.datetime);
        if (!at || at.getTime() <= now) continue;
      }
      await scheduleReminder(reminder);
    }
    localStorage.setItem(SCHEDULE_VERSION_KEY, CURRENT_SCHEDULE_VERSION);
  } catch {
    // 迁移失败不打断正常使用，下次启动会继续尝试
  }
}
