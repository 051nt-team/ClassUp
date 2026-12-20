import { Capacitor, registerPlugin } from '@capacitor/core';

export interface QrScanPlugin {
  scan(options?: { prompt?: string }): Promise<
    { text: string } | { cancelled: true }
  >;
}

export interface ShareTimetableNativePlugin {
  shareText(options: { text: string; title?: string }): Promise<void>;
  shareImage(options: {
    imageDataUrl?: string;
    base64?: string;
    fileName?: string;
    title?: string;
  }): Promise<{ fileName?: string }>;
}

const QrScan = registerPlugin<QrScanPlugin>('QrScan');
export const ShareTimetableNative =
  registerPlugin<ShareTimetableNativePlugin>('ShareTimetable');

/** 打开原生相机扫描二维码；用户取消时抛出可识别的“已取消扫码” */
export async function scanQrCode(prompt?: string): Promise<string> {
  if (!Capacitor.isPluginAvailable('QrScan')) {
    throw new Error('二维码扫码目前仅支持 ClassUp 安卓和 iOS 端');
  }
  const result = await QrScan.scan(
    prompt ? { prompt } : undefined,
  );
  if (!result || 'cancelled' in result) {
    throw new Error('已取消扫码');
  }
  if (!result.text || !result.text.trim()) {
    throw new Error('未识别到二维码内容，请重试');
  }
  return result.text.trim();
}

/** 把二维码 PNG data URL 通过系统分享面板发送（需要原生 App） */
export async function shareQrImage(
  imageDataUrl: string,
  title = '分享课表二维码',
): Promise<void> {
  if (!Capacitor.isPluginAvailable('ShareTimetable')) {
    throw new Error('当前环境不支持二维码图片分享');
  }
  if (!imageDataUrl.startsWith('data:image/png;base64,')) {
    throw new Error('二维码图片格式不正确');
  }
  await ShareTimetableNative.shareImage({
    imageDataUrl,
    fileName: 'classup-timetable-qr.png',
    title,
  });
}
