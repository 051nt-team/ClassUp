import { Capacitor, registerPlugin } from '@capacitor/core';

export interface ScheduleWidgetPlugin {
  updateSchedule(options: { payload: string; progress: number }): Promise<void>;
  clearSchedule(): Promise<void>;
  requestPinWidget(): Promise<{ supported: boolean; requested: boolean }>;
}

export const ScheduleWidget = registerPlugin<ScheduleWidgetPlugin>('ScheduleWidget');

export interface PinWidgetResult {
  supported: boolean;
  requested: boolean;
}

/** 仅在安卓原生端写入小组件数据；浏览器预览直接跳过 */
export async function pushScheduleWidget(
  payload: unknown,
  progress: number,
): Promise<void> {
  if (!Capacitor.isNativePlatform()) return;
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
  if (!Capacitor.isNativePlatform()) {
    return { supported: false, requested: false };
  }
  try {
    const result = await ScheduleWidget.requestPinWidget();
    return {
      supported: !!result?.supported,
      requested: !!result?.requested,
    };
  } catch {
    return { supported: false, requested: false };
  }
}
