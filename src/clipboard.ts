import { Capacitor, registerPlugin } from '@capacitor/core';

/**
 * 原生剪贴板插件：Android WebView 的 navigator.clipboard / execCommand('copy')
 * 在部分系统（如 ColorOS）会被拒绝，复制提取码/分享内容会失败；原生 ClipboardManager
 * 写入稳定可用。只写入纯文本，不读取剪贴板内容。
 */
interface ClassUpClipboardPlugin {
  copy(options: { text: string }): Promise<{ copied?: boolean }>;
}

const ClassUpClipboard = registerPlugin<ClassUpClipboardPlugin>('Clipboard');

/** 仅在原生端写入剪贴板；浏览器返回 reject 交给 DOM 兜底。 */
export async function copyTextNative(text: string): Promise<void> {
  if (!Capacitor.isNativePlatform()) {
    throw new Error('not native');
  }
  const result = await ClassUpClipboard.copy({ text: String(text) });
  if (result && result.copied === false) {
    throw new Error('copy failed');
  }
}

/**
 * 复制纯文本：原生优先走 ClipboardPlugin；浏览器/WebView 回退 navigator.clipboard，
 * 再回退临时 textarea + execCommand。失败时抛出异常，由调用方提示手动复制。
 */
export async function copyText(text: string): Promise<void> {
  const value = String(text);
  if (Capacitor.isNativePlatform()) {
    try {
      await copyTextNative(value);
      return;
    } catch {
      // 原生桥不可用时继续尝试 WebView API/execCommand
    }
  }
  if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
    try {
      await navigator.clipboard.writeText(value);
      return;
    } catch {
      // Android WebView 可能拒绝剪贴板权限，继续走 execCommand 兜底
    }
  }
  if (typeof document === 'undefined') {
    throw new Error('clipboard unavailable');
  }
  const el = document.createElement('textarea');
  el.value = value;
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
