import { Capacitor, registerPlugin } from '@capacitor/core';

/** 原生 OpenExternal 插件：用系统浏览器/默认应用打开外部链接 */
export interface OpenExternalPlugin {
  openUrl(options: { url: string }): Promise<void>;
}

const OpenExternal = registerPlugin<OpenExternalPlugin>('OpenExternal');

/**
 * 允许打开的外链协议白名单。
 *
 * - `https/http`：更新页、GitHub Issue 等网页；
 * - `mailto`：诊断反馈邮件（只有收件人由代码固定，避免被接口数据改写）。
 *
 * 明确拒绝 `javascript:`、`file:`、`content:`、`intent:` 等自定义 scheme，
 * 防止把远端返回内容当成任意跳转/调用入口。
 */
export function isSafeExternalUrl(url: unknown): url is string {
  return typeof url === 'string' && /^(https?:\/\/|mailto:)[^\s]+$/i.test(url);
}

/**
 * 打开外部链接。原生端走 OpenExternal 插件（ACTION_VIEW）；浏览器预览时用新标签页，
 * 弹窗被拦截或邮箱处理器不存在时抛出可展示的中文错误，由调用方提示复制内容。
 */
export async function openExternal(url: string): Promise<void> {
  if (!isSafeExternalUrl(url)) {
    throw new Error('不支持的链接地址');
  }
  if (Capacitor.isPluginAvailable('OpenExternal')) {
    await OpenExternal.openUrl({ url });
    return;
  }
  if (/^mailto:/i.test(url)) {
    const link = document.createElement('a');
    link.href = url;
    link.rel = 'noopener noreferrer';
    link.style.display = 'none';
    document.body.appendChild(link);
    link.click();
    link.remove();
    return;
  }
  const opened = window.open(url, '_blank');
  if (opened) opened.opener = null;
  if (!opened) {
    throw new Error('浏览器阻止了新窗口，请手动打开链接');
  }
}
