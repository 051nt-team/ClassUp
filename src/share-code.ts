import type { Course } from './types';
import { colorForName, normalizeHexColor } from './colors';
import { PERIODS } from './sample';
import { normalizeToMonday } from './semester';
import { MAX_WEEK } from './weeks';

export const SHARE_CODE_MARKER = 'CLASSUP-SHARE-V1.';
const SHARE_PAYLOAD_VERSION = 1;
const MAX_SHARED_COURSES = 200;
const MAX_SHARE_INPUT_LENGTH = 400_000;
const MAX_COURSE_NAME_LENGTH = 80;

export interface SharedTimetable {
  courses: Course[];
  semesterStart: string | null;
}

export interface BuildShareInput {
  courses: Course[];
  semesterStart?: string | null;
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

/** 生成分享码；`now` 仅用于测试时固定 generatedAt */
export function buildShareCode(input: BuildShareInput, now = new Date()): string {
  const sharedCourses = input.courses
    .map(sharedCourseFromCourse)
    .filter((course): course is SharedCourse => course !== null);
  if (!sharedCourses.length) {
    throw new Error('当前没有可分享的课程');
  }
  if (sharedCourses.length > MAX_SHARED_COURSES) {
    throw new Error(`课程数量过多（最多分享 ${MAX_SHARED_COURSES} 门）`);
  }
  const start = input.semesterStart
    ? normalizeToMonday(input.semesterStart)
    : undefined;
  if (input.semesterStart && !start) {
    throw new Error('开学第一周周一日期无效');
  }
  const payload: SharePayload = {
    app: 'ClassUp',
    v: SHARE_PAYLOAD_VERSION,
    exportedAt: now.toISOString(),
    semesterStart: start ?? null,
    courses: sharedCourses,
  };
  return SHARE_CODE_MARKER + bytesToBase64Url(encodeUtf8(JSON.stringify(payload)));
}

/** 生成可直接发到微信/QQ/备忘录的整段分享内容 */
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

/** 从分享消息中提取分享码；容忍消息里附带说明文字或换行 */
export function extractShareCode(input: string): string | null {
  if (typeof input !== 'string') return null;
  const markerIndex = input.indexOf(SHARE_CODE_MARKER);
  if (markerIndex < 0) return null;
  const tail = input
    .slice(markerIndex + SHARE_CODE_MARKER.length)
    .replace(/\s+/g, '');
  const match = /^[A-Za-z0-9_-]+/.exec(tail);
  return match ? match[0] : null;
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

/**
 * 解析用户粘贴的分享内容。
 * 会校验版本、日期、课程字段和数量；任何异常都抛出可展示的中文错误。
 */
export function parseShareInput(input: string): SharedTimetable {
  if (typeof input !== 'string' || !input.trim()) {
    throw new Error('请先粘贴分享内容');
  }
  if (input.length > MAX_SHARE_INPUT_LENGTH) {
    throw new Error('分享内容过长或已损坏');
  }
  const code = extractShareCode(input);
  if (!code) {
    throw new Error('未找到 ClassUp 分享码，请粘贴完整的分享内容');
  }

  let raw: unknown;
  try {
    raw = JSON.parse(decodeUtf8(base64UrlToBytes(code)));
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
