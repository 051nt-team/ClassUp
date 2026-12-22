import packageInfo from '../package.json';
import { FEEDBACK_EMAIL } from './guide';

/**
 * 本机诊断日志与问题反馈。
 *
 * 设计原则（重要）：
 * 1. 默认只保存在本机，**不会自动上传**；只有用户主动点「邮件发送 / 提 Issue / 复制」时才带走内容。
 * 2. 只记录结构化诊断信息：模块、步骤、错误码、HTTP 状态、数量、warnings；不记录
 *    账号、密码、Cookie、任务标题/正文、考试题目、课表内容、二维码内容等隐私数据。
 * 3. 写入前统一走 {@link redact}，把疑似 cookie/token/session/密码片段和过长内容替换掉，
 *    即使调用方不小心传了敏感字符串，也不会被原样保存。
 * 4. 采用环形缓存（默认 200 条 / 约 128KB），写满后丢弃最旧记录，避免占满 localStorage。
 */

export const DIAGNOSTICS_KEY = 'classup.diagnostics.v1';
/** 诊断日志版本：结构调整时递增，读取时版本不符直接丢弃旧数据 */
export const DIAGNOSTICS_VERSION = 1;
/** 最多保留的日志条数 */
export const MAX_DIAGNOSTIC_ENTRIES = 200;
/** 单条消息最大字符数（超出截断并标注） */
export const MAX_DIAGNOSTIC_MESSAGE_LENGTH = 400;
/** 全部日志的序列化长度上限（约 128KB） */
export const MAX_DIAGNOSTICS_BYTES = 128 * 1024;

export type DiagnosticLevel = 'info' | 'warn' | 'error';

export interface DiagnosticEntry {
  /** 记录时间（epoch ms） */
  t: number;
  level: DiagnosticLevel;
  /** 模块：learning / update / widget / share / scan / hud / guide / other */
  module: string;
  /** 短错误码或阶段名，如 AUTH_EXPIRED、parse-exams */
  code?: string;
  /** 可读描述（已脱敏） */
  message: string;
  /** 附加上下文字典（只放数字/布尔/短枚举，不放正文） */
  extra?: Record<string, string | number | boolean>;
}

interface DiagnosticsStore {
  v: number;
  entries: DiagnosticEntry[];
}

const SENSITIVE_PATTERNS: { re: RegExp; to: string }[] = [
  // Cookie / Set-Cookie 头（脱敏整行值，避免遇分号截断漏出后续 JSESSIONID / vc3 / uf）
  { re: /((?:set-)?cookie\s*[:=]\s*)([^\n\r]{4,})/gi, to: '$1<已隐藏>' },
  // 常见凭证键值（同时覆盖 key=value 与 JSON "key":"value" 形式）
  {
    re: /(["']?\b(?:password|passwd|pwd|token|access_token|refresh_token|session|sessionid|jsessionid|secret|ticket|authorization|workenc|examenc|stuenc|vc3|uf|_d|_uid)\b["']?\s*[:=]\s*["']?)([^"&\s,;\}\r\n]{2,})/gi,
    to: '$1<已隐藏>',
  },
  // Bearer / Basic 认证
  { re: /\b(bearer|basic)\s+[A-Za-z0-9._~+/=-]{8,}/gi, to: '$1 <已隐藏>' },
  // 仅对真实 http(s) URL 的查询串整体脱敏，避免误伤用户补充说明里的普通英文问号
  { re: /(https?:\/\/[^\s"'<>]*\?)[^\s"'<>]+/gi, to: '$1<参数已隐藏>' },
  // 学号/手机号这类长数字串（覆盖 8 位及以上学号）
  { re: /\b\d{8,}\b/g, to: '<数字已隐藏>' },
  // 邮箱（作者邮箱除外，但为简单起见统一隐藏后由报告页脚单独给出）
  { re: /[\w.+-]+@[\w-]+\.[\w.-]+/g, to: '<邮箱已隐藏>' },
];

/** 替换孤立代理码元，防止后续 encodeURIComponent 抛出 URIError */
function sanitizeSurrogates(text: string): string {
  let out = '';
  for (let i = 0; i < text.length; i += 1) {
    const code = text.charCodeAt(i);
    if (code >= 0xd800 && code <= 0xdbff) {
      const next = i + 1 < text.length ? text.charCodeAt(i + 1) : 0;
      if (next >= 0xdc00 && next <= 0xdfff) {
        out += text[i] + text[i + 1];
        i += 1;
      } else {
        out += '\uFFFD';
      }
    } else if (code >= 0xdc00 && code <= 0xdfff) {
      out += '\uFFFD';
    } else {
      out += text[i];
    }
  }
  return out;
}

/** 按 UTF-16 安全截断，绝不把 emoji 等代理对切半 */
function safeSlice(text: string, maxUnits: number): string {
  if (maxUnits <= 0) return '';
  if (maxUnits >= text.length) return text;
  let end = maxUnits;
  const code = text.charCodeAt(end - 1);
  if (code >= 0xd800 && code <= 0xdbff) {
    end -= 1;
  }
  return text.slice(0, Math.max(0, end));
}

/** 对任意文本做脱敏 + 截断；返回可直接落盘的内容 */
export function redact(input: unknown, maxLength = MAX_DIAGNOSTIC_MESSAGE_LENGTH): string {
  let text = sanitizeSurrogates(typeof input === 'string' ? input : String(input ?? ''));
  for (const { re, to } of SENSITIVE_PATTERNS) {
    text = text.replace(re, to);
  }
  // 折叠换行与多余空格，避免日志里出现整段 HTML/JSON
  text = text.replace(/\s+/g, ' ').trim();
  if (text.length > maxLength) {
    text = `${safeSlice(text, maxLength)}…`;
  }
  return text;
}

function loadStore(): DiagnosticsStore {
  try {
    const raw = localStorage.getItem(DIAGNOSTICS_KEY);
    if (!raw) return { v: DIAGNOSTICS_VERSION, entries: [] };
    const data: unknown = JSON.parse(raw);
    if (typeof data !== 'object' || data === null) {
      return { v: DIAGNOSTICS_VERSION, entries: [] };
    }
    const store = data as Partial<DiagnosticsStore>;
    if (store.v !== DIAGNOSTICS_VERSION || !Array.isArray(store.entries)) {
      return { v: DIAGNOSTICS_VERSION, entries: [] };
    }
    const entries = store.entries.filter(isEntry);
    return { v: DIAGNOSTICS_VERSION, entries };
  } catch {
    return { v: DIAGNOSTICS_VERSION, entries: [] };
  }
}

function isEntry(value: unknown): value is DiagnosticEntry {
  if (typeof value !== 'object' || value === null) return false;
  const e = value as Record<string, unknown>;
  return (
    typeof e.t === 'number' &&
    Number.isFinite(e.t) &&
    (e.level === 'info' || e.level === 'warn' || e.level === 'error') &&
    typeof e.module === 'string' &&
    typeof e.message === 'string' &&
    (e.code === undefined || typeof e.code === 'string') &&
    (e.extra === undefined || typeof e.extra === 'object')
  );
}

function saveStore(entries: DiagnosticEntry[]): void {
  let trimmed = entries.slice(-MAX_DIAGNOSTIC_ENTRIES);
  let payload = JSON.stringify({ v: DIAGNOSTICS_VERSION, entries: trimmed });
  // 超过体积上限时继续丢弃最旧记录，保证不会因为日志把存储写爆
  while (payload.length > MAX_DIAGNOSTICS_BYTES && trimmed.length > 1) {
    trimmed = trimmed.slice(Math.ceil(trimmed.length / 4));
    payload = JSON.stringify({ v: DIAGNOSTICS_VERSION, entries: trimmed });
  }
  try {
    localStorage.setItem(DIAGNOSTICS_KEY, payload);
  } catch {
    // 存储空间不足时丢弃本次写入；诊断日志永远不能影响主流程
  }
}

/** 记录一条诊断日志（同步、无异常抛出） */
export function logDiagnostics(
  module: string,
  level: DiagnosticLevel,
  message: unknown,
  options: { code?: string; extra?: Record<string, string | number | boolean> } = {},
): void {
  try {
    const store = loadStore();
    const entry: DiagnosticEntry = {
      t: Date.now(),
      level,
      module: redact(module, 32) || 'other',
      message: redact(message),
    };
    if (options.code) entry.code = redact(options.code, 64);
    if (options.extra) {
      const extra: Record<string, string | number | boolean> = {};
      for (const [key, value] of Object.entries(options.extra)) {
        if (value === undefined || value === null) continue;
        extra[redact(key, 32)] =
          typeof value === 'number' || typeof value === 'boolean' ? value : redact(value, 80);
      }
      if (Object.keys(extra).length) entry.extra = extra;
    }
    store.entries.push(entry);
    saveStore(store.entries);
  } catch {
    // 忽略：诊断日志不能影响主流程
  }
}

/** 读取全部日志（供「诊断与反馈」面板展示/复制） */
export function loadDiagnostics(): DiagnosticEntry[] {
  return loadStore().entries;
}

/** 清空本机诊断日志 */
export function clearDiagnostics(): void {
  try {
    localStorage.removeItem(DIAGNOSTICS_KEY);
  } catch {
    // 忽略
  }
}

/** 日志条数，用于在设置里显示「本机已有 N 条诊断记录」 */
export function diagnosticsCount(): number {
  return loadStore().entries.length;
}

function pad(n: number): string {
  return String(n).padStart(2, '0');
}

function formatTime(ms: number): string {
  const d = new Date(ms);
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

/** 当前运行环境摘要：只含版本与平台，不含设备唯一标识 */
export function environmentSummary(): string {
  const platform = typeof navigator !== 'undefined' ? navigator.platform : '';
  const ua = typeof navigator !== 'undefined' ? navigator.userAgent : '';
  const android = /Android\s+([\d.]+)/i.exec(ua)?.[1] ?? '';
  const chrome = /Chrome\/([\d.]+)/i.exec(ua)?.[1] ?? '';
  const parts = [
    `ClassUp ${packageInfo.version}`,
    android ? `Android ${android}` : platform || '未知平台',
    chrome ? `WebView ${chrome}` : '',
    typeof navigator !== 'undefined' && navigator.language ? navigator.language : '',
  ];
  return parts.filter(Boolean).join(' · ');
}

export interface FeedbackReportInput {
  /** 用户填写的补充说明 */
  note?: string;
  /** 反馈主题，默认「ClassUp 问题反馈」 */
  subject?: string;
  /**
   * 是否附带本机诊断日志（默认 true）。
   * 为 false 时不读取、不输出日志条数与诊断记录段，仅保留环境、时间、主题与用户填写内容；
   * 用于「意见反馈」轻量面板，避免把本机日志带出。
   */
  includeLogs?: boolean;
  /** 意见反馈的星级评分（0–5；0 表示未评分，不写入报告）。 */
  rating?: number;
}

export interface FeedbackReport {
  /** 报告正文（脱敏后），用于预览/复制/邮件正文/Issue body */
  text: string;
  /** 报告条数（附带日志时的日志条数；includeLogs=false 时为 0） */
  count: number;
}

/**
 * GitHub `/issues/new` 的正文查询参数编码后预算（字符）。
 *
 * 实测：总 URL 约 7400 字符时 GitHub 返回 500（页面显示 "Looks like something went wrong!"），
 * 约 14700 字符时返回 414。中文经 encodeURIComponent 后会膨胀到约 9 字符/汉字，
 * 因此不能按原始字符数截断，必须按**编码后的长度**限制；4200 给标题/仓库地址/其他参数留足余量。
 */
export const MAX_ISSUE_BODY_ENCODED_LENGTH = 4200;
/** mailto 正文编码后预算；超出时邮件客户端可能截断，完整日志会先复制到剪贴板 */
export const MAX_MAILTO_BODY_ENCODED_LENGTH = 4800;

function formatEntryLine(entry: DiagnosticEntry): string {
  // 读取时再次脱敏：防止旧版本/被手动改写的 localStorage 绕过写入时的 redact
  const extra = entry.extra
    ? ' ' +
      Object.entries(entry.extra)
        .map(([k, v]) => `${redact(k, 32)}=${redact(v, 80)}`)
        .join(' ')
    : '';
  const code = entry.code ? ` [${redact(entry.code, 64)}]` : '';
  return `${formatTime(entry.t)} ${entry.level.toUpperCase()} ${redact(entry.module, 32)}${code}: ${redact(entry.message)}${extra}`;
}

/**
 * 把文本截断到 encodeURIComponent 后的长度不超过 maxEncoded。
 * 按原文字符二分，避免中文/emoji 导致 URL 过长；截断时附带说明并保留完整日志提示。
 */
export function truncateToEncodedLength(text: string, maxEncoded: number): string {
  const safeText = sanitizeSurrogates(text);
  if (encodeURIComponent(safeText).length <= maxEncoded) return safeText;
  const suffix = '\n…（内容已截断；完整日志已复制到剪贴板，可粘贴补充）';
  const suffixEncoded = encodeURIComponent(suffix).length;
  if (suffixEncoded >= maxEncoded) {
    let lo = 0;
    let hi = safeText.length;
    while (lo < hi) {
      const mid = Math.ceil((lo + hi) / 2);
      if (encodeURIComponent(safeSlice(safeText, mid)).length <= maxEncoded) lo = mid;
      else hi = mid - 1;
    }
    return safeSlice(safeText, lo);
  }
  const budget = maxEncoded - suffixEncoded;
  let lo = 0;
  let hi = safeText.length;
  while (lo < hi) {
    const mid = Math.ceil((lo + hi) / 2);
    if (encodeURIComponent(safeSlice(safeText, mid)).length <= budget) lo = mid;
    else hi = mid - 1;
  }
  return safeSlice(safeText, lo) + suffix;
}

/**
 * 用于邮件/Issue 的**精简版**报告：环境 + 补充说明 + 最近若干条日志。
 * 完整日志由反馈面板在发送前复制到剪贴板，供用户粘贴补充；避免 URL 超长导致 GitHub 500。
 */
function buildCompactReport(
  input: FeedbackReportInput,
  options: { maxEntries: number; maxEncoded: number },
): string {
  const includeLogs = input.includeLogs !== false;
  const entries = includeLogs ? loadDiagnostics() : [];
  const rating = Math.max(0, Math.min(5, Math.round(Number(input.rating) || 0)));
  const lines: string[] = [
    `环境：${environmentSummary()}`,
    `时间：${formatTime(Date.now())}`,
  ];
  if (rating > 0) lines.push(`评分：${'★'.repeat(rating)}${'☆'.repeat(5 - rating)}（${rating}/5）`);
  if (includeLogs) lines.push(`日志条数：${entries.length}`);
  if (input.note && input.note.trim()) {
    lines.push('', '补充说明：', redact(input.note, 600));
  }
  if (includeLogs) {
    lines.push('', '--- 最近诊断记录 ---');
    if (!entries.length) {
      lines.push('（暂无诊断记录）');
    } else {
      for (const entry of entries.slice(-options.maxEntries)) {
        lines.push(formatEntryLine(entry));
      }
      if (entries.length > options.maxEntries) {
        lines.push(
          `（仅显示最近 ${options.maxEntries} 条；完整日志共 ${entries.length} 条，已复制到剪贴板）`,
        );
      }
    }
  }
  lines.push(
    '',
    '---',
    includeLogs
      ? '说明：以上内容由 ClassUp 在本机生成，仅包含诊断信息，不含账号、密码、Cookie、课表或任务内容。'
      : '说明：以上内容由 ClassUp 在本机生成，仅包含环境与你填写的内容，不含账号、密码、Cookie、课表或任务内容。',
  );
  return truncateToEncodedLength(lines.join('\n'), options.maxEncoded);
}

/** 生成可预览、可复制的诊断报告（不含任何隐私数据） */
export function buildFeedbackReport(input: FeedbackReportInput = {}): FeedbackReport {
  const includeLogs = input.includeLogs !== false;
  const entries = includeLogs ? loadDiagnostics() : [];
  const rating = Math.max(0, Math.min(5, Math.round(Number(input.rating) || 0)));
  const subject = redact(input.subject || 'ClassUp 问题反馈', 80);
  const lines: string[] = [
    subject,
    '',
    `环境：${environmentSummary()}`,
    `时间：${formatTime(Date.now())}`,
  ];
  if (rating > 0) lines.push(`评分：${'★'.repeat(rating)}${'☆'.repeat(5 - rating)}（${rating}/5）`);
  if (includeLogs) lines.push(`日志条数：${entries.length}`);
  if (input.note && input.note.trim()) {
    lines.push('', '补充说明：', redact(input.note, 1200));
  }
  if (includeLogs) {
    lines.push('', '--- 诊断记录 ---');
    if (!entries.length) {
      lines.push('（暂无诊断记录）');
    } else {
      for (const entry of entries) {
        lines.push(formatEntryLine(entry));
      }
    }
  }
  lines.push(
    '',
    '---',
    includeLogs
      ? '说明：以上内容由 ClassUp 在本机生成，仅包含诊断信息，不含账号、密码、Cookie、课表或任务内容。'
      : '说明：以上内容由 ClassUp 在本机生成，仅包含环境与你填写的内容，不含账号、密码、Cookie、课表或任务内容。',
  );
  const joined = sanitizeSurrogates(lines.join('\n'));
  return { text: safeSlice(joined, 20000), count: entries.length };
}

/** 邮件反馈链接：收件人固定为作者邮箱，主题与正文预填报告 */
export function buildFeedbackMailto(report: FeedbackReportInput = {}): string {
  // mailto 对长度敏感：使用精简版并按编码后长度截断；完整日志由面板先复制到剪贴板。
  const body = buildCompactReport(report, {
    maxEntries: 12,
    maxEncoded: MAX_MAILTO_BODY_ENCODED_LENGTH,
  });
  const subject = redact(report.subject || `ClassUp 问题反馈（v${packageInfo.version}）`, 80);
  return `mailto:${FEEDBACK_EMAIL}?subject=${encodeURIComponent(subject)}&body=${encodeURIComponent(body)}`;
}

/** GitHub Issue 链接：仓库固定，预填标题与脱敏正文 */
export function buildFeedbackIssueUrl(report: FeedbackReportInput = {}): string {
  // GitHub 对 URL 长度敏感（实测总长约 7400 会返回 500）：严格按编码后长度限制正文，
  // 只带最近 8 条日志；完整日志由反馈面板在打开前复制到剪贴板供粘贴。
  const body = buildCompactReport(report, {
    maxEntries: 8,
    maxEncoded: MAX_ISSUE_BODY_ENCODED_LENGTH,
  });
  const subject = redact(report.subject || `[反馈] ClassUp v${packageInfo.version}`, 80);
  return `https://github.com/051nt-team/ClassUp/issues/new?title=${encodeURIComponent(subject)}&body=${encodeURIComponent(body)}`;
}

/** 是否有可反馈的日志（无日志时仍允许反馈，只是提示为空） */
export function hasDiagnostics(): boolean {
  return diagnosticsCount() > 0;
}
