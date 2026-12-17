export interface Course {
  id: string;
  name: string;
  teacher?: string;
  room?: string;
  color: string;
  /** 1 = 周一 … 7 = 周日 */
  day: number;
  /** 起始节次，从 1 开始 */
  start: number;
  /** 结束节次（含） */
  end: number;
  /** 上课周次；不设置表示每周都上 */
  weeks?: number[];
}

export type ReminderRepeat = 'none' | 'daily' | 'weekly';

export interface Reminder {
  id: string;
  title: string;
  /** 本地时间，格式 YYYY-MM-DDTHH:mm */
  datetime: string;
  repeat: ReminderRepeat;
  /** Capacitor LocalNotifications 使用的数字 id */
  notificationId: number;
}
