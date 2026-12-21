import { Capacitor } from '@capacitor/core';
import { LocalNotifications } from '@capacitor/local-notifications';

/**
 * 申请通知权限（HUD 胶囊、课前悬浮提醒、版本更新摘要等通知使用）。
 * Web 环境直接报错；原生通知渠道由各原生模块自行创建。
 */
export async function prepareNotificationPermission(): Promise<void> {
  if (!Capacitor.isNativePlatform()) {
    throw new Error('通知功能需要在 ClassUp App 内使用');
  }
  const current = await LocalNotifications.checkPermissions();
  if (current.display !== 'granted') {
    const requested = await LocalNotifications.requestPermissions();
    if (requested.display !== 'granted') {
      throw new Error('通知权限未开启，请在系统设置中允许 ClassUp 发送通知');
    }
  }
}
