import { unzlibSync, zlibSync } from 'fflate';
import type { Course } from './types';
import { colorForName, normalizeHexColor } from './colors';
import { PERIODS } from './sample';
import { normalizeToMonday } from './semester';
import { MAX_WEEK } from './weeks';

export const SHARE_CODE_MARKER = 'CLASSUP-SHARE-V1.';
/** 二维码专用压缩载荷前缀：fflate zlib(level 9) + Base64URL */
export const QR_SHARE_CODE_MARKER = 'CLASSUP-SHARE-QR1.';
/**
 * 二维码分享码的产品安全上限（字符数；分享码只含 ASCII，1 字符 = 1 字节）。
 * 默认 M 级纠错（15%）的 version 40 字节容量为 2331，2200 留出约 130 字符余量；
 * 实测 100 门普通课程约 1780 字符、100 门高熵课程约 2050 字符，都能容纳；
 * 超过该长度时由 share-qr.ts 返回中文错误，建议改用文本分享。
 */
export const MAX_QR_SHARE_CODE_LENGTH = 2200;

const SHARE_PAYLOAD_VERSION = 1;
const QR_PAYLOAD_VERSION = 1;
const MAX_SHARED_COURSES = 200;
const MAX_SHARE_INPUT_LENGTH = 400_000;
const MAX_COURSE_NAME_LENGTH = 80;
/** 防御异常输入：二维码 Base64URL 正文与解压后 JSON 的长度上限 */
const MAX_QR_PAYLOAD_LENGTH = 8000;
const MAX_QR_DECOMPRESSED_BYTES = 512 * 1024;
const QR_COMPRESSION_LEVEL = 9;

export interface SharedTimetable {
  courses: Course[];
  semesterStart: string | null;
}

export interface BuildShareInput {
  courses: Course[];
  semesterStart?: string | null;
}

export type ShareCodeFormat = 'v1' | 'qr';

/** 从一段文本中提取出的分享码信息 */
export interface ShareCodeEntry {
  format: ShareCodeFormat;
  /** 前缀，例如 CLASSUP-SHARE-QR1. */
  marker: string;
  /** 前缀后的 Base64URL 正文（与旧 extractShareCode 返回值一致） */
  payload: string;
  /** 完整分享码（前缀 + 正文），可直接交给 parseShareInput 或扫码 */
  code: string;
}

/** 二维码分享内容：code 用于生成二维码图片，text 用于展示/文本兜底 */
export interface QrShareContent {
  /** 完整二维码分享码，二维码图片里只编码这个字符串 */
  code: string;
  /** 配套文案（说明文字 + 完整 code），可直接复制或系统分享 */
  text: string;
  /** 有效课程数 */
  courseCount: number;
  /** 归一后的开学第一周周一；未设置为 null */
  semesterStart: string | null;
  /** code 的字符数 */
  codeLength: number;
}

interface SharedCourse {
  name: string;
  teacher?: string;
  room?: string;
  color: string;
  day: number;
  start: number;
  end: number;
  weeks?: number[];
}

interface SharePayload {
  app: 'ClassUp';
  v: number;
  exportedAt: string;
  semesterStart: string | null;
  courses: SharedCourse[];
}

interface CollectedSharedCourse {
  shared: SharedCourse;
  /** 在原始 courses 数组中的下标，用于中文错误定位 */
  index: number;
}

/**
 * QR1 的紧凑载荷（先 JSON，再 zlib，再 Base64URL）。
 * 为了在二维码容量内放下更多课程，字段名和课程结构都做了压缩：
 * - a: 固定为 "ClassUp"
 * - v: 载荷版本，目前为 1
 * - t: 导出时间（ISO 字符串，仅用于留痕，导入时不校验）
 * - s: 开学第一周周一（已归一到周一），未设置为 null
 * - c: 课程元组数组，字段依次为
 *      [名称, 老师(可空串), 教室(可空串), 颜色, 星期(1-7), 起始节次, 结束节次, 周次掩码(可选)]
 *   其中周次掩码是 30 位位图的 base36 字符串（第 1 周 = 最低位），未设置周次时省略。
 */
type QrCourseTuple = [string, string, string, string, number, number, number, string?];

interface QrPayload {
  a: 'ClassUp';
  v: number;
  t: string;
  s: string | null;
  c: QrCourseTuple[];
}

function createSharedCourseId(): string {
  if (typeof crypto !== 'undefined' && 'randomUUID' in crypto) {
    return crypto.randomUUID();
  }
  return `s-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
}

function bytesToBase64Url(bytes: Uint8Array): string {
  let binary = '';
  const chunkSize = 0x8000;
  for (let offset = 0; offset < bytes.length; offset += chunkSize) {
    binary += String.fromCharCode(...bytes.subarray(offset, offset + chunkSize));
  }
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}

function base64UrlToBytes(value: string): Uint8Array {
  if (!/^[A-Za-z0-9_-]+$/.test(value)) {
    throw new Error('invalid base64url');
  }
  const base64 = value.replace(/-/g, '+').replace(/_/g, '/');
  const padded = base64 + '='.repeat((4 - (base64.length % 4)) % 4);
  const binary = atob(padded);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i += 1) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

function encodeUtf8(text: string): Uint8Array {
  return new TextEncoder().encode(text);
}

function decodeUtf8(bytes: Uint8Array): string {
  return new TextDecoder().decode(bytes);
}

function normalizeWeeksInput(value: unknown, index: number): number[] | undefined {
  if (value === undefined || value === null) return undefined;
  if (!Array.isArray(value)) {
    throw new Error(`第 ${index + 1} 门课程的周次格式不正确`);
  }
  const weeks = new Set<number>();
  for (const raw of value) {
    if (
      typeof raw !== 'number' ||
      !Number.isInteger(raw) ||
      raw < 1 ||
      raw > MAX_WEEK
    ) {
      throw new Error(`第 ${index + 1} 门课程的周次超出范围`);
    }
    weeks.add(raw);
  }
  if (!weeks.size) return undefined;
  return [...weeks].sort((a, b) => a - b);
}

function sharedCourseFromCourse(course: Course): SharedCourse | null {
  const name = typeof course.name === 'string' ? course.name.trim() : '';
  if (!name) return null;
  return {
    name: name.slice(0, MAX_COURSE_NAME_LENGTH),
    teacher: course.teacher?.trim() ? course.teacher.trim().slice(0, 60) : undefined,
    room: course.room?.trim() ? course.room.trim().slice(0, 60) : undefined,
    color: normalizeHexColor(course.color) ?? colorForName(name),
    day: course.day,
    start: course.start,
    end: course.end,
    weeks: course.weeks?.length
      ? [...new Set(course.weeks)].sort((a, b) => a - b)
      : undefined,
  };
}

/** 校验并归一待分享课程；V1 与 QR 共用，保持两条链路的字段规则一致 */
function collectSharedCourses(courses: Course[]): CollectedSharedCourse[] {
  const collected: CollectedSharedCourse[] = [];
  courses.forEach((course, index) => {
    const shared = sharedCourseFromCourse(course);
    if (shared) collected.push({ shared, index });
  });
  if (!collected.length) {
    throw new Error('当前没有可分享的课程');
  }
  if (collected.length > MAX_SHARED_COURSES) {
    throw new Error(`课程数量过多（最多分享 ${MAX_SHARED_COURSES} 门）`);
  }
  return collected;
}

function normalizeShareSemesterStart(
  value: string | null | undefined,
): string | null {
  if (!value) return null;
  const start = normalizeToMonday(value);
  if (!start) throw new Error('开学第一周周一日期无效');
  return start;
}

/** 生成旧版 V1 分享码；`now` 仅用于测试时固定 exportedAt */
export function buildShareCode(input: BuildShareInput, now = new Date()): string {
  const collected = collectSharedCourses(input.courses);
  const semesterStart = normalizeShareSemesterStart(input.semesterStart);
  const payload: SharePayload = {
    app: 'ClassUp',
    v: SHARE_PAYLOAD_VERSION,
    exportedAt: now.toISOString(),
    semesterStart,
    courses: collected.map((item) => item.shared),
  };
  return SHARE_CODE_MARKER + bytesToBase64Url(encodeUtf8(JSON.stringify(payload)));
}

/** 生成可直接发到微信/QQ/备忘录的整段分享内容（旧版 V1 文本，行为保持不变） */
export function buildShareText(input: BuildShareInput, now = new Date()): string {
  const code = buildShareCode(input, now);
  const count = input.courses.filter(
    (course) => typeof course.name === 'string' && course.name.trim(),
  ).length;
  const start = input.semesterStart
    ? normalizeToMonday(input.semesterStart) ?? '未设置'
    : '未设置';
  return [
    `ClassUp 课表分享（${count} 门课程，开学第一周周一：${start}）`,
    '请复制整段内容，在 ClassUp「分享课表」→「用分享码导入」中粘贴，无需登录教务系统。',
    code,
  ].join('\n');
}

/** 把周次数组编码为 30 位位图的 base36 字符串（第 1 周为最低位） */
function encodeWeekMask(weeks: number[] | undefined, index: number): string | undefined {
  if (!weeks || !weeks.length) return undefined;
  let mask = 0;
  for (const week of weeks) {
    if (!Number.isInteger(week) || week < 1 || week > MAX_WEEK) {
      throw new Error(`第 ${index + 1} 门课程的周次超出范围`);
    }
    mask |= 1 << (week - 1);
  }
  return mask > 0 ? mask.toString(36) : undefined;
}

/** 解码 QR1 周次掩码；非法值抛出中文错误 */
function decodeWeekMask(value: unknown, index: number): number[] | undefined {
  if (value === undefined || value === null || value === '') return undefined;
  if (typeof value !== 'string' || !/^[0-9a-z]{1,6}$/.test(value)) {
    throw new Error(`第 ${index + 1} 门课程的周次格式不正确`);
  }
  const mask = Number.parseInt(value, 36);
  if (!Number.isSafeInteger(mask) || mask <= 0 || mask >= 1 << MAX_WEEK) {
    throw new Error(`第 ${index + 1} 门课程的周次超出范围`);
  }
  const weeks: number[] = [];
  for (let bit = 0; bit < MAX_WEEK; bit += 1) {
    if ((mask & (1 << bit)) !== 0) weeks.push(bit + 1);
  }
  return weeks.length ? weeks : undefined;
}

/**
 * 生成二维码分享内容（压缩载荷 + 配套文案）；`now` 仅用于固定导出时间。
 * 课程/日期不合法时抛出可展示的中文错误；长度是否超二维码容量由 share-qr 判断。
 */
export function buildQrShareContent(
  input: BuildShareInput,
  now = new Date(),
): QrShareContent {
  const collected = collectSharedCourses(input.courses);
  const semesterStart = normalizeShareSemesterStart(input.semesterStart);
  const payload: QrPayload = {
    a: 'ClassUp',
    v: QR_PAYLOAD_VERSION,
    t: now.toISOString(),
    s: semesterStart,
    c: collected.map(({ shared, index }) => {
      const tuple: QrCourseTuple = [
        shared.name,
        shared.teacher ?? '',
        shared.room ?? '',
        shared.color,
        shared.day,
        shared.start,
        shared.end,
      ];
      const weeksMask = encodeWeekMask(shared.weeks, index);
      if (weeksMask !== undefined) tuple.push(weeksMask);
      return tuple;
    }),
  };
  const compressed = zlibSync(encodeUtf8(JSON.stringify(payload)), {
    level: QR_COMPRESSION_LEVEL,
  });
  const code = QR_SHARE_CODE_MARKER + bytesToBase64Url(compressed);
  const courseCount = collected.length;
  const startLabel = semesterStart ?? '未设置';
  const text = [
    `ClassUp 课表分享（${courseCount} 门课程，开学第一周周一：${startLabel}）`,
    '请用 ClassUp 扫描二维码，或复制整段内容到「分享课表」→「用分享码导入」中粘贴，无需登录教务系统。',
    code,
  ].join('\n');
  return {
    code,
    text,
    courseCount,
    semesterStart,
    codeLength: code.length,
  };
}

/** 生成二维码专用的压缩分享码（CLASSUP-SHARE-QR1. + zlib + Base64URL）；同步返回 */
export function buildQrShareCode(input: BuildShareInput, now = new Date()): string {
  return buildQrShareContent(input, now).code;
}

/** 生成二维码配套分享文案（说明文字 + 完整 code）；二维码图片本身只编码 code */
export function buildQrShareText(input: BuildShareInput, now = new Date()): string {
  return buildQrShareContent(input, now).text;
}

/**
 * 从一段文字中提取所有分享码，按在原文中出现的先后排序。
 * 同时识别 V1 文本码与 QR1 压缩码；容忍分享码前后有说明文字或换行。
 */
function findShareCodeEntries(input: string): ShareCodeEntry[] {
  const markers: { marker: string; format: ShareCodeFormat }[] = [
    { marker: SHARE_CODE_MARKER, format: 'v1' },
    { marker: QR_SHARE_CODE_MARKER, format: 'qr' },
  ];
  const found: { index: number; entry: ShareCodeEntry }[] = [];
  for (const { marker, format } of markers) {
    let from = 0;
    for (;;) {
      const markerIndex = input.indexOf(marker, from);
      if (markerIndex < 0) break;
      from = markerIndex + marker.length;
      const rawTail = input.slice(markerIndex + marker.length);
      const candidates: string[] = [];
      // 1) 优先取紧跟在前缀后的连续 Base64URL token，避免把后续换行里的英文/年份拼进 payload。
      const directMatch = /^[A-Za-z0-9_-]+/.exec(rawTail);
      if (directMatch) {
        candidates.push(directMatch[0]);
      }
      // 2) 兼容被聊天软件折成多行的纯 Base64URL 分享码：遇到空行、中文、标点或新标记即停止。
      const lines = rawTail.split(/\r?\n/);
      const joinedLines: string[] = [];
      for (const rawLine of lines) {
        const trimmed = rawLine.trim();
        if (!trimmed) break;
        if (trimmed.includes(SHARE_CODE_MARKER) || trimmed.includes(QR_SHARE_CODE_MARKER)) break;
        if (!/^[A-Za-z0-9_-]+$/.test(trimmed)) break;
        joinedLines.push(trimmed);
      }
      const wrapped = joinedLines.join('');
      if (wrapped && !candidates.includes(wrapped)) {
        candidates.push(wrapped);
      }
      for (const payload of candidates) {
        found.push({
          index: markerIndex,
          entry: {
            format,
            marker,
            payload,
            code: marker + payload,
          },
        });
      }
    }
  }
  found.sort((a, b) => a.index - b.index);
  return found.map((item) => item.entry);
}

/**
 * 提取完整分享码信息；同时支持 V1 与 QR1。
 * 返回的 code 含前缀，可直接用于 parseShareInput、renderShareQr 或扫码内容比对。
 */
export function extractShareCodeEntry(input: string): ShareCodeEntry | null {
  if (typeof input !== 'string') return null;
  return findShareCodeEntries(input)[0] ?? null;
}

/**
 * 从分享消息中提取分享码正文；容忍消息里附带说明文字或换行。
 * 保持旧语义：返回前缀后的 Base64URL 正文（不含 CLASSUP-SHARE-V1./QR1. 前缀）。
 * 需要完整分享码（含前缀）或格式时请使用 extractShareCodeEntry。
 */
export function extractShareCode(input: string): string | null {
  return extractShareCodeEntry(input)?.payload ?? null;
}

function normalizeSharedCourse(raw: unknown, index: number): Course {
  if (typeof raw !== 'object' || raw === null) {
    throw new Error(`第 ${index + 1} 门课程数据无效`);
  }
  const item = raw as Record<string, unknown>;
  const name = typeof item.name === 'string' ? item.name.trim() : '';
  if (!name) throw new Error(`第 ${index + 1} 门课程缺少课程名`);
  if (name.length > MAX_COURSE_NAME_LENGTH) {
    throw new Error(`第 ${index + 1} 门课程名过长（最多 ${MAX_COURSE_NAME_LENGTH} 字）`);
  }

  const day = item.day;
  if (typeof day !== 'number' || !Number.isInteger(day) || day < 1 || day > 7) {
    throw new Error(`第 ${index + 1} 门课程的星期无效`);
  }
  const start = item.start;
  const end = item.end;
  if (
    typeof start !== 'number' ||
    typeof end !== 'number' ||
    !Number.isInteger(start) ||
    !Number.isInteger(end) ||
    start < 1 ||
    end > PERIODS.length ||
    start > end
  ) {
    throw new Error(`第 ${index + 1} 门课程的节次无效`);
  }

  const teacher =
    typeof item.teacher === 'string' && item.teacher.trim()
      ? item.teacher.trim().slice(0, 60)
      : undefined;
  const room =
    typeof item.room === 'string' && item.room.trim()
      ? item.room.trim().slice(0, 60)
      : undefined;
  const color = normalizeHexColor(item.color) ?? colorForName(name);
  const weeks = normalizeWeeksInput(item.weeks, index);

  return {
    id: createSharedCourseId(),
    name,
    teacher,
    room,
    color,
    day,
    start,
    end,
    weeks,
  };
}

/** 校验 V1 载荷（JSON object）并生成课表；错误信息与旧版完全一致 */
function parseV1Payload(payloadText: string): SharedTimetable {
  let raw: unknown;
  try {
    raw = JSON.parse(decodeUtf8(base64UrlToBytes(payloadText)));
  } catch {
    throw new Error('分享码已损坏或格式不正确');
  }
  if (typeof raw !== 'object' || raw === null) {
    throw new Error('分享码内容无效');
  }
  const payload = raw as Record<string, unknown>;
  if (payload.app !== 'ClassUp' || payload.v !== SHARE_PAYLOAD_VERSION) {
    throw new Error('分享码不是 ClassUp 课表，或版本不兼容');
  }
  if (!Array.isArray(payload.courses) || !payload.courses.length) {
    throw new Error('分享码中没有可导入的课程');
  }
  if (payload.courses.length > MAX_SHARED_COURSES) {
    throw new Error(`分享的课程过多（最多 ${MAX_SHARED_COURSES} 门）`);
  }

  let semesterStart: string | null = null;
  if (payload.semesterStart !== undefined && payload.semesterStart !== null) {
    if (typeof payload.semesterStart !== 'string') {
      throw new Error('分享码中的开学第一周周一无效');
    }
    const normalized = normalizeToMonday(payload.semesterStart);
    if (!normalized) throw new Error('分享码中的开学第一周周一无效');
    semesterStart = normalized;
  }

  const courses = payload.courses.map((item, index) =>
    normalizeSharedCourse(item, index),
  );
  return { courses, semesterStart };
}

/** 解压并校验 QR1 紧凑载荷，生成与 V1 相同结构的课表 */
function parseQrPayload(payloadText: string): SharedTimetable {
  if (payloadText.length > MAX_QR_PAYLOAD_LENGTH) {
    throw new Error('分享码已损坏或格式不正确');
  }
  let raw: unknown;
  try {
    const compressed = base64UrlToBytes(payloadText);
    // 传入定长输出缓冲：异常压缩包最多解压到 512KB，超出部分会被截断并导致 JSON 解析失败
    const decompressed = unzlibSync(compressed, {
      out: new Uint8Array(MAX_QR_DECOMPRESSED_BYTES),
    });
    raw = JSON.parse(decodeUtf8(decompressed));
  } catch {
    throw new Error('分享码已损坏或格式不正确');
  }
  if (typeof raw !== 'object' || raw === null) {
    throw new Error('分享码内容无效');
  }
  const payload = raw as Record<string, unknown>;
  if (payload.a !== 'ClassUp' || payload.v !== QR_PAYLOAD_VERSION) {
    throw new Error('分享码不是 ClassUp 课表，或版本不兼容');
  }
  if (!Array.isArray(payload.c) || !payload.c.length) {
    throw new Error('分享码中没有可导入的课程');
  }
  if (payload.c.length > MAX_SHARED_COURSES) {
    throw new Error(`分享的课程过多（最多 ${MAX_SHARED_COURSES} 门）`);
  }

  let semesterStart: string | null = null;
  if (payload.s !== undefined && payload.s !== null) {
    if (typeof payload.s !== 'string') {
      throw new Error('分享码中的开学第一周周一无效');
    }
    const normalized = normalizeToMonday(payload.s);
    if (!normalized) throw new Error('分享码中的开学第一周周一无效');
    semesterStart = normalized;
  }

  const courses = payload.c.map((item, index) => {
    if (!Array.isArray(item) || item.length < 7 || item.length > 8) {
      throw new Error(`第 ${index + 1} 门课程数据无效`);
    }
    const [name, teacher, room, color, day, start, end, weeksMask] = item;
    const weeks = decodeWeekMask(weeksMask, index);
    return normalizeSharedCourse(
      {
        name,
        teacher: typeof teacher === 'string' ? teacher : undefined,
        room: typeof room === 'string' ? room : undefined,
        color,
        day,
        start,
        end,
        weeks,
      },
      index,
    );
  });
  return { courses, semesterStart };
}

/**
 * 解析用户粘贴的分享内容或扫码结果。
 * 同步兼容旧版 V1 文本码与新版 QR1 压缩码；会校验版本、日期、课程字段和数量；
 * 任何异常都抛出可展示的中文错误。
 */
export function parseShareInput(input: string): SharedTimetable {
  if (typeof input !== 'string' || !input.trim()) {
    throw new Error('请先粘贴分享内容');
  }
  if (input.length > MAX_SHARE_INPUT_LENGTH) {
    throw new Error('分享内容过长或已损坏');
  }
  const entries = findShareCodeEntries(input);
  if (!entries.length) {
    throw new Error('未找到 ClassUp 分享码，请粘贴完整的分享内容');
  }

  // 正常情况只有一个分享码；若文本里同时出现多个（例如说明里提到旧码），
  // 依次尝试，返回第一个能成功解析的结果。
  let firstError: unknown = null;
  for (const entry of entries) {
    try {
      return entry.format === 'qr'
        ? parseQrPayload(entry.payload)
        : parseV1Payload(entry.payload);
    } catch (error) {
      if (firstError === null) firstError = error;
    }
  }
  throw firstError instanceof Error
    ? firstError
    : new Error('分享码已损坏或格式不正确');
}
