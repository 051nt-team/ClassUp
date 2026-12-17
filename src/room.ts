/**
 * 教务课表的教室字段可能带校区前缀，例如“长安东FF303”“长安东校区 教1-201”。
 * 剪贴板里只保留教室号本身，去掉校区前缀、前后空白和“教室”后缀。
 */
const CAMPUS_PREFIX =
  /^(?:(?:长安东校区|长安东|长安西校区|长安西|雁塔校区|雁塔|长安校区|长安|东校区|西校区|东区|西区|校本部|本部)[\s\-_/·]*)+/u;

export function extractRoomNumber(room?: string): string {
  if (!room) return '';
  let value = room.trim().replace(/\s+/g, ' ');
  value = value.replace(CAMPUS_PREFIX, '');
  value = value.replace(/^[\s\-_/·]+/u, '');
  value = value.replace(/\s*(?:多媒体教室|普通教室|教室|室)$/u, '').trim();
  return value;
}
