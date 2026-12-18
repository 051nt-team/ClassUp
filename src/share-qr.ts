import * as QRCode from 'qrcode';
import { normalizeHexColor } from './colors';
import {
  buildQrShareContent,
  extractShareCodeEntry,
  MAX_QR_SHARE_CODE_LENGTH,
  parseShareInput,
  QR_SHARE_CODE_MARKER,
  SHARE_CODE_MARKER,
  type BuildShareInput,
  type QrShareContent,
  type ShareCodeEntry,
  type ShareCodeFormat,
  type SharedTimetable,
} from './share-code';

export type ShareQrErrorCorrectionLevel = 'L' | 'M' | 'Q' | 'H';
export type ShareQrFormat = 'png' | 'svg';

/** 默认纠错等级：M（约 15% 容错），在容量和扫码成功率之间取平衡 */
export const DEFAULT_SHARE_QR_ERROR_CORRECTION_LEVEL: ShareQrErrorCorrectionLevel = 'M';
/** 默认输出尺寸（PNG 像素 / SVG 显示边长）；实际尺寸会保证每个模块至少 4px */
export const DEFAULT_SHARE_QR_SIZE = 720;
/** 默认静区宽度（模块数）；QR 规范建议 4 个模块，不要在成图后裁掉白边 */
export const DEFAULT_SHARE_QR_MARGIN = 4;
export const MIN_SHARE_QR_SIZE = 256;
export const MAX_SHARE_QR_SIZE = 2048;

const MIN_MODULE_PIXELS = 4;
/** 给版本/编码细节预留的容量余量（字符） */
const QR_CAPACITY_RESERVE = 100;

/**
 * QR version 40 各纠错等级的字节容量（字节模式）。
 * 分享码只含 ASCII 字符，因此字符数 = 字节数；当前上限 2200 只在 M/L 下生效，
 * Q/H 容量更小，会自动收紧到 1563 / 1173。
 */
const QR_BYTE_CAPACITY: Record<ShareQrErrorCorrectionLevel, number> = {
  L: 2953,
  M: 2331,
  Q: 1663,
  H: 1273,
};

export interface ShareQrRenderOptions {
  /** 输出格式，默认 'png'。'svg' 同时返回 SVG 源码（svg 字段） */
  format?: ShareQrFormat;
  /** 纠错等级，默认 'M'。课程多时建议保持 M；Q/H 只适合课程较少的课表 */
  errorCorrectionLevel?: ShareQrErrorCorrectionLevel;
  /** 图片边长（像素），默认 720；范围 256-2048，过小时会自动提高到 4px/模块 */
  size?: number;
  /** 静区宽度（模块数），默认 4；范围 0-16 */
  margin?: number;
  /** 深色模块颜色（hex），默认 #000000 */
  dark?: string;
  /** 浅色背景颜色（hex），默认 #ffffff */
  light?: string;
}

export type ShareQrFailureReason =
  | 'empty'
  | 'no-code'
  | 'invalid'
  | 'too-long'
  | 'render-failed';

export interface ShareQrRenderSuccess {
  ok: true;
  /**
   * 实际编码进二维码的完整分享码（始终是 QR1 压缩码，含 CLASSUP-SHARE-QR1. 前缀）。
   * 扫码得到的就是这个字符串，直接交给 parseShareInput 即可。
   */
  code: string;
  /** 原始输入格式：'qr' 表示输入本来就是 QR1；'v1' 表示由 V1 分享码/正文自动转换而来 */
  sourceFormat: ShareCodeFormat;
  format: ShareQrFormat;
  /** 可直接绑定到 <img :src>：PNG 为 data:image/png;base64,...；SVG 为 data:image/svg+xml;base64,... */
  dataUrl: string;
  /** 仅 format='svg' 时返回：原始 SVG 字符串，便于内联或另存 */
  svg?: string;
  /** 实际输出边长（PNG 像素 / SVG 显示尺寸） */
  size: number;
  /** 二维码模块数（不含静区） */
  modules: number;
  /** 二维码版本 1-40 */
  version: number;
  errorCorrectionLevel: ShareQrErrorCorrectionLevel;
  /** 实际编码的分享码字符数 */
  codeLength: number;
  /** 当前纠错等级下允许的最大字符数 */
  maxLength: number;
  /** 课表课程数（能解析出课表时返回） */
  courseCount?: number;
  /** 配套分享文案（仅 renderShareQrForTimetable 返回） */
  text?: string;
}

export interface ShareQrRenderFailure {
  ok: false;
  reason: ShareQrFailureReason;
  /** 可直接展示给用户的中文错误 */
  error: string;
  /** 补充建议（如改用文本分享） */
  suggestion?: string;
  /** true 表示应回退/提示使用文本分享（超容量、渲染失败时） */
  fallbackToText: boolean;
  codeLength?: number;
  maxLength?: number;
  courseCount?: number;
}

export type ShareQrRenderResult = ShareQrRenderSuccess | ShareQrRenderFailure;

export interface ShareQrTimetableSuccess extends ShareQrRenderSuccess {
  /** 配套文案（说明 + 完整分享码）；二维码图片里只编码 code，不要把整段 text 编码进二维码 */
  text: string;
  courseCount: number;
  semesterStart: string | null;
}

export type ShareQrTimetableResult = ShareQrTimetableSuccess | ShareQrRenderFailure;

/** renderShareQr 抛出的错误：message 为中文可展示文案，fallbackToText 表示应改用文本分享 */
export class ShareQrError extends Error {
  readonly reason: ShareQrFailureReason;
  readonly fallbackToText: boolean;
  readonly suggestion?: string;
  readonly codeLength?: number;
  readonly maxLength?: number;

  constructor(failure: ShareQrRenderFailure) {
    // 简单 API（renderShareQr）只抛出 Error，因此把建议拼进 message；
    // 结构化结果（renderShareQrResult / renderShareQrForTimetable）仍分开展示 error 与 suggestion。
    super(failure.suggestion ? `${failure.error}${failure.suggestion}` : failure.error);
    this.name = 'ShareQrError';
    this.reason = failure.reason;
    this.fallbackToText = failure.fallbackToText;
    this.suggestion = failure.suggestion;
    this.codeLength = failure.codeLength;
    this.maxLength = failure.maxLength;
  }
}

interface ResolvedShareQrSource {
  entry: ShareCodeEntry;
  sourceFormat: ShareCodeFormat;
  courseCount?: number;
  semesterStart?: string | null;
  text?: string;
}

type ResolveShareQrResult =
  | { ok: true; source: ResolvedShareQrSource }
  | { ok: false; failure: ShareQrRenderFailure };

function resolveLevel(value: unknown): ShareQrErrorCorrectionLevel {
  const level = typeof value === 'string' ? value.toUpperCase() : '';
  return level === 'L' || level === 'M' || level === 'Q' || level === 'H'
    ? level
    : DEFAULT_SHARE_QR_ERROR_CORRECTION_LEVEL;
}

/**
 * 当前纠错等级下允许的最大分享码长度。
 * 默认 M 级为 min(MAX_QR_SHARE_CODE_LENGTH=2200, 2331-100) = 2200；
 * Q 级为 1563；H 级为 1173；L 级仍受产品阈值 2200 限制。
 */
export function getMaxShareQrLength(
  level: ShareQrErrorCorrectionLevel = DEFAULT_SHARE_QR_ERROR_CORRECTION_LEVEL,
): number {
  const normalized = resolveLevel(level);
  return Math.min(
    MAX_QR_SHARE_CODE_LENGTH,
    QR_BYTE_CAPACITY[normalized] - QR_CAPACITY_RESERVE,
  );
}

function clampInteger(
  value: unknown,
  min: number,
  max: number,
  fallback: number,
): number {
  if (typeof value !== 'number' || !Number.isFinite(value)) return fallback;
  return Math.min(max, Math.max(min, Math.round(value)));
}

function failure(
  reason: ShareQrFailureReason,
  error: string,
  fallbackToText: boolean,
  extra: Partial<ShareQrRenderFailure> = {},
): ShareQrRenderFailure {
  return { ok: false, reason, error, fallbackToText, ...extra };
}

function messageOf(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback;
}

function bytesToBase64(bytes: Uint8Array): string {
  let binary = '';
  const chunkSize = 0x8000;
  for (let offset = 0; offset < bytes.length; offset += chunkSize) {
    binary += String.fromCharCode(...bytes.subarray(offset, offset + chunkSize));
  }
  return btoa(binary);
}

function isQrCapacityError(error: unknown): boolean {
  const message = error instanceof Error ? error.message : String(error);
  return /too big|too large|too long|capacity|amount of data/i.test(message);
}

function entryFromContent(content: QrShareContent): ShareCodeEntry {
  return {
    format: 'qr',
    marker: QR_SHARE_CODE_MARKER,
    payload: content.code.slice(QR_SHARE_CODE_MARKER.length),
    code: content.code,
  };
}

function contentFromTimetable(timetable: SharedTimetable): QrShareContent {
  return buildQrShareContent({
    courses: timetable.courses,
    semesterStart: timetable.semesterStart,
  });
}

/** 把 V1 分享码（整段或正文）转换成 QR1 压缩码；失败返回中文错误 */
function resolveV1Source(
  entry: ShareCodeEntry,
): ResolveShareQrResult {
  let timetable: SharedTimetable;
  try {
    timetable = parseShareInput(entry.code);
  } catch (error) {
    return {
      ok: false,
      failure: failure(
        'invalid',
        messageOf(error, '分享码已损坏或格式不正确'),
        false,
      ),
    };
  }
  try {
    const content = contentFromTimetable(timetable);
    return {
      ok: true,
      source: {
        entry: entryFromContent(content),
        sourceFormat: 'v1',
        courseCount: content.courseCount,
        semesterStart: content.semesterStart,
        text: content.text,
      },
    };
  } catch (error) {
    return {
      ok: false,
      failure: failure(
        'invalid',
        messageOf(error, '生成二维码分享内容失败'),
        false,
      ),
    };
  }
}

/**
 * 解析 renderShareQr 的输入：
 * - 完整 QR1 分享码 / 含 QR1 的整段文字；
 * - 完整 V1 分享码 / 含 V1 的整段文字（自动转成 QR1 压缩码）；
 * - extractShareCode() 返回的纯正文（自动识别 QR1 或 V1 并补上前缀）。
 * 输出统一为 QR1 压缩码，保证二维码尽量紧凑。
 */
function resolveShareQrSource(input: string): ResolveShareQrResult {
  const text = typeof input === 'string' ? input.trim() : '';
  if (!text) {
    return {
      ok: false,
      failure: failure('empty', '请先粘贴或生成分享内容', false),
    };
  }

  const direct = extractShareCodeEntry(text);
  if (direct) {
    if (direct.format === 'v1') return resolveV1Source(direct);
    let timetable: SharedTimetable;
    try {
      timetable = parseShareInput(direct.code);
    } catch (error) {
      return {
        ok: false,
        failure: failure(
          'invalid',
          messageOf(error, '分享码已损坏或格式不正确'),
          false,
        ),
      };
    }
    return {
      ok: true,
      source: {
        entry: direct,
        sourceFormat: 'qr',
        courseCount: timetable.courses.length,
        semesterStart: timetable.semesterStart,
      },
    };
  }

  // 兼容 extractShareCode(text) 的返回值：只有 Base64URL 正文，没有前缀
  if (/^[A-Za-z0-9_-]+$/.test(text)) {
    const qrCode = QR_SHARE_CODE_MARKER + text;
    try {
      const timetable = parseShareInput(qrCode);
      return {
        ok: true,
        source: {
          entry: {
            format: 'qr',
            marker: QR_SHARE_CODE_MARKER,
            payload: text,
            code: qrCode,
          },
          sourceFormat: 'qr',
          courseCount: timetable.courses.length,
          semesterStart: timetable.semesterStart,
        },
      };
    } catch {
      // 不是 QR 压缩载荷，继续尝试 V1 正文
    }
    const v1Code = SHARE_CODE_MARKER + text;
    let timetable: SharedTimetable;
    try {
      timetable = parseShareInput(v1Code);
    } catch {
      return {
        ok: false,
        failure: failure(
          'no-code',
          '未找到 ClassUp 分享码，请粘贴完整的分享内容',
          false,
        ),
      };
    }
    try {
      const content = contentFromTimetable(timetable);
      return {
        ok: true,
        source: {
          entry: entryFromContent(content),
          sourceFormat: 'v1',
          courseCount: content.courseCount,
          semesterStart: content.semesterStart,
          text: content.text,
        },
      };
    } catch (error) {
      return {
        ok: false,
        failure: failure(
          'invalid',
          messageOf(error, '生成二维码分享内容失败'),
          false,
        ),
      };
    }
  }

  return {
    ok: false,
    failure: failure(
      'no-code',
      '未找到 ClassUp 分享码，请粘贴完整的分享内容',
      false,
    ),
  };
}

async function renderResolved(
  source: ResolvedShareQrSource,
  options: ShareQrRenderOptions,
): Promise<ShareQrRenderResult> {
  const level = resolveLevel(options.errorCorrectionLevel);
  const maxLength = getMaxShareQrLength(level);
  const codeLength = source.entry.code.length;
  const baseExtra = {
    codeLength,
    maxLength,
    courseCount: source.courseCount,
  };

  if (codeLength > maxLength) {
    return failure(
      'too-long',
      `分享码过长（${codeLength} 字符），超过二维码容量上限（${level} 级纠错最多 ${maxLength} 字符），无法生成二维码。`,
      true,
      {
        ...baseExtra,
        suggestion: '请改用文本分享，或减少分享的课程数量后再生成二维码。',
      },
    );
  }

  const format: ShareQrFormat = options.format === 'svg' ? 'svg' : 'png';
  const margin = clampInteger(options.margin, 0, 16, DEFAULT_SHARE_QR_MARGIN);
  let dark = normalizeHexColor(options.dark) ?? '#000000';
  let light = normalizeHexColor(options.light) ?? '#ffffff';
  if (dark === light) {
    dark = '#000000';
    light = '#ffffff';
  }
  const requestedSize = clampInteger(
    options.size,
    MIN_SHARE_QR_SIZE,
    MAX_SHARE_QR_SIZE,
    DEFAULT_SHARE_QR_SIZE,
  );

  let qr: ReturnType<typeof QRCode.create>;
  try {
    qr = QRCode.create(source.entry.code, { errorCorrectionLevel: level });
  } catch (error) {
    if (isQrCapacityError(error)) {
      return failure(
        'too-long',
        `分享码过长（${codeLength} 字符），超过二维码容量上限（${level} 级纠错最多 ${maxLength} 字符），无法生成二维码。`,
        true,
        {
          ...baseExtra,
          suggestion: '请改用文本分享，或减少分享的课程数量后再生成二维码。',
        },
      );
    }
    return failure(
      'render-failed',
      '生成二维码失败，请重试。',
      true,
      { ...baseExtra, suggestion: '请重试；仍失败时请改用文本分享。' },
    );
  }

  const modules = qr.modules.size;
  const totalModules = modules + margin * 2;
  // 尺寸过小时自动提高到每个模块 4px，避免扫码识别率下降
  const size = Math.max(requestedSize, totalModules * MIN_MODULE_PIXELS);
  const commonOptions = {
    errorCorrectionLevel: level,
    margin,
    width: size,
    color: { dark, light },
  };

  try {
    if (format === 'svg') {
      const svg = await QRCode.toString(source.entry.code, {
        ...commonOptions,
        type: 'svg',
      });
      const dataUrl = `data:image/svg+xml;base64,${bytesToBase64(
        new TextEncoder().encode(svg),
      )}`;
      return {
        ok: true,
        code: source.entry.code,
        sourceFormat: source.sourceFormat,
        format,
        dataUrl,
        svg,
        size,
        modules,
        version: qr.version,
        errorCorrectionLevel: level,
        codeLength,
        maxLength,
        courseCount: source.courseCount,
        text: source.text,
      };
    }
    const dataUrl = await QRCode.toDataURL(source.entry.code, {
      ...commonOptions,
      type: 'image/png',
    });
    return {
      ok: true,
      code: source.entry.code,
      sourceFormat: source.sourceFormat,
      format: 'png',
      dataUrl,
      size,
      modules,
      version: qr.version,
      errorCorrectionLevel: level,
      codeLength,
      maxLength,
      courseCount: source.courseCount,
      text: source.text,
    };
  } catch (error) {
    return failure(
      'render-failed',
      '生成二维码图片失败，请重试。',
      true,
      {
        ...baseExtra,
        suggestion: '请重试；仍失败时请改用文本分享。',
      },
    );
  }
}

/**
 * 生成二维码图片的完整结果（不抛异常，适合需要区分错误类型的调用方）。
 * 输入支持：QR1 分享码/整段文字、V1 分享码/整段文字、extractShareCode() 正文。
 * 输出格式默认 PNG data URL；传 `{ format: 'svg' }` 返回 SVG data URL，并在 svg 字段给出源码。
 */
export async function renderShareQrResult(
  input: string,
  options: ShareQrRenderOptions = {},
): Promise<ShareQrRenderResult> {
  try {
    const resolved = resolveShareQrSource(input);
    if (!resolved.ok) return resolved.failure;
    return await renderResolved(resolved.source, options);
  } catch (error) {
    return failure(
      'render-failed',
      '生成二维码失败，请重试。',
      true,
      { suggestion: '请重试；仍失败时请改用文本分享。' },
    );
  }
}

/**
 * 生成二维码图片，返回 data URL（默认 PNG）。
 * 超容量、输入非法或渲染失败时抛出中文 Error（ShareQrError，带 reason/fallbackToText）；
 * 默认参数下 100 门普通课程以内可直接使用，超过容量会提示改用文本分享。
 *
 * 推荐 App.vue 用法：
 *   const code = buildQrShareCode({ courses: courses.value, semesterStart: semesterStart.value });
 *   const dataUrl = await renderShareQr(code);
 */
export async function renderShareQr(
  input: string,
  options: ShareQrRenderOptions = {},
): Promise<string> {
  const result = await renderShareQrResult(input, options);
  if (!result.ok) throw new ShareQrError(result);
  return result.dataUrl;
}

/**
 * 一步生成「当前课表」的二维码 + 配套文案（不抛异常）。
 * 返回成功时含 dataUrl、code、text、courseCount、semesterStart；
 * 超容量时返回 ok=false、reason='too-long'、fallbackToText=true 和中文 error。
 */
export async function renderShareQrForTimetable(
  input: BuildShareInput,
  options: ShareQrRenderOptions = {},
): Promise<ShareQrTimetableResult> {
  let content: QrShareContent;
  try {
    content = buildQrShareContent(input);
  } catch (error) {
    return failure(
      'invalid',
      messageOf(error, '生成二维码分享内容失败'),
      false,
    );
  }
  const source: ResolvedShareQrSource = {
    entry: entryFromContent(content),
    sourceFormat: 'qr',
    courseCount: content.courseCount,
    semesterStart: content.semesterStart,
    text: content.text,
  };
  const rendered = await renderResolved(source, options);
  if (!rendered.ok) return rendered;
  return {
    ...rendered,
    text: content.text,
    courseCount: content.courseCount,
    semesterStart: content.semesterStart,
  };
}
