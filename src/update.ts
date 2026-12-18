import { Capacitor, registerPlugin } from '@capacitor/core';
import { isAllowedUpdateUrl } from './update-core';

export * from './update-core';

export interface OpenExternalPlugin {
  openUrl(options: { url: string }): Promise<void>;
}

const OpenExternal = registerPlugin<OpenExternalPlugin>('OpenExternal');

/**
 * 在系统浏览器中打开 GitHub Release / APK 下载地址，或固定的蓝奏云备用下载地址。
 * 只允许白名单内的地址，避免把 Release 接口返回内容当成任意跳转。
 */
export async function openExternalUrl(url: string): Promise<void> {
  if (!isAllowedUpdateUrl(url)) {
    throw new Error('不支持的链接地址');
  }
  if (Capacitor.isNativePlatform()) {
    await OpenExternal.openUrl({ url });
    return;
  }
  const opened = window.open(url, '_blank');
  if (opened) opened.opener = null;
  if (!opened) {
    throw new Error('浏览器阻止了新窗口，请手动打开更新页面或蓝奏云备用下载');
  }
}
