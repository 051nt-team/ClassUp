import { PERIODS } from './sample';
import type { Course } from './types';
import { colorForName } from './colors';
import { parseWeeks } from './weeks';

export interface JwxtKbEntry {
  kcmc?: string;
  xm?: string;
  cdmc?: string;
  xqj?: string;
  jcs?: string;
  zcd?: string;
  kch?: string;
  jxb_id?: string;
  [key: string]: unknown;
}

export interface JwxtKbResponse {
  kbList?: JwxtKbEntry[];
  sjkList?: unknown[];
  xsxx?: {
    XNMC?: string;
    XQMMC?: string;
    XNM?: string;
    XQM?: string;
  };
}

export interface ImportSummary {
  courses: Course[];
  total: number;
  skipped: number;
  /** 实践课数量（如军训、课程设计），这类课没有固定时间，暂不导入 */
  practical: number;
  /** 周次文本无法识别、已按每周显示的课程数量 */
  unknownWeeks: number;
}

function parseSlot(jcs: string | undefined): { start: number; end: number } | null {
  const match = /^\s*(\d+)(?:\s*[-~～–—]\s*(\d+))?(?:\s*节)?\s*$/.exec(jcs ?? '');
  if (!match) return null;
  const start = Number(match[1]);
  const end = match[2] ? Number(match[2]) : start;
  if (!Number.isInteger(start) || !Number.isInteger(end)) return null;
  if (start < 1 || end < start || end > PERIODS.length) return null;
  return { start, end };
}

/** 把教务系统返回的 kbList 映射成 ClassUp 的课程数据；异常记录会被跳过 */
export function mapJwxtTimetable(data: JwxtKbResponse): ImportSummary {
  const list = Array.isArray(data.kbList) ? data.kbList : [];
  const courses: Course[] = [];
  let skipped = 0;
  let unknownWeeks = 0;

  list.forEach((entry, index) => {
    const name = entry.kcmc?.trim();
    const day = Number(entry.xqj);
    const slot = parseSlot(entry.jcs);
    if (!name || !Number.isInteger(day) || day < 1 || day > 7 || !slot) {
      skipped += 1;
      return;
    }

    let weeks: number[] | undefined;
    try {
      weeks = parseWeeks(entry.zcd ?? '');
    } catch {
      weeks = undefined;
      unknownWeeks += 1;
    }

    const room = entry.cdmc?.trim();
    const teacher = entry.xm?.trim();
    courses.push({
      id: `jw-${entry.jxb_id ?? entry.kch ?? 'course'}-${index}`,
      name,
      teacher: teacher || undefined,
      room: room && room !== '未排地点' ? room : undefined,
      color: colorForName(name),
      day,
      start: slot.start,
      end: slot.end,
      weeks,
    });
  });

  return {
    courses,
    total: list.length,
    skipped,
    practical: Array.isArray(data.sjkList) ? data.sjkList.length : 0,
    unknownWeeks,
  };
}
