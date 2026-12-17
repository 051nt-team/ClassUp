import { Capacitor, registerPlugin } from '@capacitor/core';

export * from './share-code';

export interface ShareTimetablePlugin {
  shareText(options: { text: string; title?: string }): Promise<void>;
}

const ShareTimetable = registerPlugin<ShareTimetablePlugin>('ShareTimetable');

/**
 * 调用系统分享面板分享课表；浏览器预览优先使用 Web Share API。
 * 不支持时抛出错误，由调用方提示用户手动复制分享内容。
 */
export async function shareTimetableText(text: string, title = '分享课表'): Promise<void> {
  if (!text.trim()) {
    throw new Error('当前没有可分享的课程');
  }
  if (Capacitor.isNativePlatform()) {
    await ShareTimetable.shareText({ text, title });
    return;
  }
  if (
    typeof navigator !== 'undefined' &&
    typeof navigator.share === 'function'
  ) {
    await navigator.share({ title, text });
    return;
  }
  throw new Error('当前环境不支持系统分享，请手动复制下方分享内容');
}
