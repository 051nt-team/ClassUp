import { isAllowedUpdateUrl } from './update-core';
import { openExternal } from './external';

export * from './update-core';

/**
 * 在系统浏览器中打开 GitHub Release / APK 下载地址，或固定的蓝奏云备用下载地址。
 * 只允许白名单内的地址，避免把 Release 接口返回内容当成任意跳转。
 * 实际打开动作交给 external.ts，保证 mailto 等其它入口使用同一套协议校验。
 */
export async function openExternalUrl(url: string): Promise<void> {
  if (!isAllowedUpdateUrl(url)) {
    throw new Error('不支持的链接地址');
  }
  await openExternal(url);
}
