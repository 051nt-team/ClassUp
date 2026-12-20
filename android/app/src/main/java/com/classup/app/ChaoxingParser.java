package com.classup.app;

import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 学习通（超星）网页端 HTML 解析器：课程列表、课程页隐藏参数、作业列表、考试列表。
 *
 * <p><b>为什么是“纯 Java + 正则”而不是 Jsoup / 外部源码：</b>
 * 本类不依赖 Android SDK、Capacitor 或 org.json，方便在普通 JDK 上用 mock HTML
 * 直接跑单测（见 {@code .research/learning/java-test}）；同时避免引入额外依赖体积。
 * 解析方式都是“按公开页面结构模式提取 + 多套兜底”，没有复制任何第三方项目的源码；
 * 端点参数与页面字段结构参考了公开资料（记录在 {@code .research/learning/NOTES.md}）。</p>
 *
 * <p><b>已知脆弱点（未用真实账号验证，改版可能失效）：</b>
 * <ul>
 *   <li>课程列表：兼容 {@code stucoursemiddle?...} 链接 + 其后 {@code course-name}
 *       的 span title（当前网页版结构），以及旧版 {@code li.course} 的
 *       courseid/clazzid/personid 属性写法。</li>
 *   <li>作业列表：主路径解析 {@code goTask(this)} 条目（data 属性即详情页直链，
 *       标题在 {@code overHidden2}、状态在 {@code status}），剩余时间从条目文本中提取；
 *       找不到 goTask 时退化为匹配作业链接。</li>
 *   <li>考试列表：全校考试表（{@code tr.dataTr} 的 编号/名称/时间/时长/考试状态/
 *       作答状态/分数/方式）是确认过的结构；课程内考试列表的 HTML 结构无法确认，
 *       只做“卡片/链接/表格”多套最佳努力解析，解析不到时由调用方写入 warnings。</li>
 * </ul>
 * 所有时间按学习通服务器惯例视为北京时间（Asia/Shanghai），输出 ISO-8601 带
 * +08:00 偏移，前端可直接 {@code new Date(...)}；解析失败保留原始文案。</p>
 *
 * <p>本类只做解析，不发任何网络请求、不提交任何数据。</p>
 */
public final class ChaoxingParser {

    /** 学习通时间均为北京时间（与设备时区无关）。 */
    public static final ZoneId CN_ZONE = ZoneId.of("Asia/Shanghai");

    /** 兜底课程/作业域名：课程页 typically 在 mooc1.chaoxing.com。 */
    public static final String DEFAULT_MOOC_BASE = "https://mooc1.chaoxing.com";

    /** 学习通网页登录页（供会话/登录 Activity 复用）。 */
    public static final String LOGIN_URL = "https://passport2.chaoxing.com/login?refer=https%3A%2F%2Fi.chaoxing.com";

    private static final DateTimeFormatter ISO_OFFSET = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private ChaoxingParser() {}

    // ------------------------------------------------------------------ 数据模型

    /** 课程卡片。{@code pageUrl} 为课程中间页（stucoursemiddle）地址。 */
    public static final class CourseItem {
        public String id;
        public String name;
        public String teacher;
        public String courseId;
        public String clazzId;
        public String personId;
        public String cpi;
        public String pageUrl;
    }

    /** 作业条目。{@code dueAt} 可能为 null；{@code dueEstimated} 表示由“剩余时间”推算。 */
    public static final class HomeworkItem {
        public String id;
        public String title;
        public String courseName;
        public String courseId;
        public String clazzId;
        public String dueAt;
        public String dueText;
        public boolean dueEstimated;
        public boolean expired;
        public String status;
        public String url;
    }

    /** 考试条目。{@code startAt}/{@code endAt} 可能为 null；{@code timeText} 保留原始时间文案。 */
    public static final class ExamItem {
        public String id;
        public String title;
        public String courseName;
        public String startAt;
        public String endAt;
        public String timeText;
        public String status;
        public String examStatus;
        public String answerStatus;
        public String duration;
        public String mode;
        public String url;
    }

    // ------------------------------------------------------------------ 正则与常量

    private static final Pattern TAG_PATTERN = Pattern.compile("(?is)<([a-zA-Z][a-zA-Z0-9]*)\\b([^>]*)>");
    private static final Pattern INPUT_TAG_PATTERN = Pattern.compile("(?is)<input\\b[^>]*>");
    private static final Pattern TR_PATTERN = Pattern.compile("(?is)<tr\\b([^>]*)>([\\s\\S]*?)</tr>");
    private static final Pattern CELL_PATTERN = Pattern.compile("(?is)<t[dh]\\b[^>]*>([\\s\\S]*?)</t[dh]>");
    private static final Pattern GOTASK_PATTERN = Pattern.compile("(?i)go\\s*Task\\s*\\(\\s*this\\s*\\)");
    private static final Pattern GOEXAM_PATTERN = Pattern.compile("(?i)go\\s*Exam\\s*\\(\\s*this\\s*\\)");
    private static final Pattern DATA_ATTR_PATTERN = Pattern.compile("(?i)\\bdata\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern HREF_ATTR_PATTERN = Pattern.compile("(?i)\\bhref\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern FULL_DT_PATTERN = Pattern.compile(
            "(\\d{4})\\s*[-/年.]\\s*(\\d{1,2})\\s*[-/月.]\\s*(\\d{1,2})\\s*日?"
                    + "(?:\\s*(\\d{1,2})\\s*[:：]\\s*(\\d{2}))?");
    private static final Pattern SHORT_DT_PATTERN = Pattern.compile(
            "(?<!\\d)(\\d{1,2})\\s*[-/月.]\\s*(\\d{1,2})\\s*日?\\s*(\\d{1,2})\\s*[:：]\\s*(\\d{2})");
    private static final Pattern REMAINING_PATTERN = Pattern.compile(
            "(?:剩余(?:时间)?|还剩)[^\\d<>]{0,8}(?:\\d+\\s*(?:天|小时|时|分钟|分)\\s*){1,4}");
    private static final Pattern EXAM_LINK_PATTERN = Pattern.compile(
            "(?is)<a\\b[^>]*href\\s*=\\s*[\"']([^\"']*(?:exam-ans|/exam/|exam-list|examId=|examid=)[^\"']*)[\"'][^>]*>");
    private static final Pattern ANY_EXAM_URL_PATTERN = Pattern.compile(
            "(?i)https?://[^\"'\\s<>]*(?:exam-ans|/exam/)[^\"'\\s<>]*");
    private static final Pattern WORK_ANCHOR_PATTERN = Pattern.compile(
            "(?is)<a\\b[^>]*href\\s*=\\s*[\"']([^\"']*(?:work/task|work/view|workId=|workid=|/work/do|work-ans)[^\"']*)[\"'][^>]*>");
    private static final Pattern EXAM_ID_PATTERN = Pattern.compile("(?i)exam(?:id|Id|_id)\\s*[=:]\\s*[\"']?(\\d{2,})");
    private static final Pattern WORK_ID_PATTERN = Pattern.compile("(?i)(?:work|workId|workid)\\s*[=:]\\s*[\"']?(\\d{2,})");

    private static final String[] HOMEWORK_STATUS_WORDS = {
            "已完成", "已提交", "待批阅", "已批阅", "已批改", "未提交", "待提交",
            "进行中", "已过期", "已截止", "已结束", "未开始", "待完成", "已失效", "已关闭"
    };
    private static final String[] EXAM_STATUS_WORDS = {
            "未开始", "进行中", "已结束", "待考试", "已截止", "已过期", "已开放"
    };
    private static final String[] EXAM_ANSWER_WORDS = {
            "未作答", "已交卷", "已完成", "待批阅", "已批阅", "已批改", "缺考", "未参加", "已提交"
    };

    private static final String[] TITLE_CLASS_HINTS = {
            "overhidden2", "work-title", "exam-title", "exam-name", "work-name", "item-title", "course-name"
    };
    private static final String[] STATUS_CLASS_HINTS = {
            "status", "work-status", "exam-status", "answer-status", "state"
    };
    private static final String[] TITLE_BLOCKLIST = {
            "查看", "查看详情", "进入考试", "开始考试", "去完成", "作业详情", "考试详情", "查看更多", "立即查看", "进入作业"
    };

    // ------------------------------------------------------------------ 通用 HTML/时间工具

    /** 单次扫描解码 HTML 实体（&amp; &#123; &#x1F; 等），未知实体保留原样。 */
    public static String htmlUnescape(String input) {
        if (input == null || input.indexOf('&') < 0) return input == null ? "" : input;
        Matcher m = Pattern.compile("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);").matcher(input);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String token = m.group(1);
            String replacement;
            if (token.startsWith("#x") || token.startsWith("#X")) {
                replacement = codePointToString(parseIntSafe(token.substring(2), 16));
            } else if (token.startsWith("#")) {
                replacement = codePointToString(parseIntSafe(token.substring(1), 10));
            } else {
                String lower = token.toLowerCase(Locale.ROOT);
                switch (lower) {
                    case "amp": replacement = "&"; break;
                    case "lt": replacement = "<"; break;
                    case "gt": replacement = ">"; break;
                    case "quot": replacement = "\""; break;
                    case "apos": replacement = "'"; break;
                    case "nbsp": replacement = " "; break;
                    case "ensp": replacement = " "; break;
                    case "emsp": replacement = " "; break;
                    case "middot": replacement = "·"; break;
                    case "hellip": replacement = "…"; break;
                    case "mdash": replacement = "—"; break;
                    case "ndash": replacement = "–"; break;
                    default: replacement = null; break;
                }
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement == null ? m.group(0) : replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static int parseIntSafe(String s, int radix) {
        try {
            return Integer.parseInt(s, radix);
        } catch (Exception e) {
            return -1;
        }
    }

    private static String codePointToString(int codePoint) {
        if (codePoint <= 0 || codePoint > 0x10FFFF || (codePoint >= 0xD800 && codePoint <= 0xDFFF)) {
            return "";
        }
        return new String(Character.toChars(codePoint));
    }

    /** 去 script/style、去标签、解实体并压缩空白；用于把 HTML 片段变为可读文本。 */
    public static String stripTags(String html) {
        if (html == null || html.isEmpty()) return "";
        String s = html.replaceAll("(?is)<(script|style)\\b[^>]*>[\\s\\S]*?</\\1\\s*>", " ");
        s = s.replaceAll("(?i)<(?:br|/p|/div|/li|/tr|/td|/th|/h[1-6]|/a)\\b[^>]*>", " ");
        s = s.replaceAll("(?s)<[^>]+>", " ");
        s = htmlUnescape(s);
        return collapseSpaces(s);
    }

    private static String collapseSpaces(String s) {
        if (s == null) return "";
        return s.replace('\u00A0', ' ').replace('\u3000', ' ')
                .replaceAll("[\\s\\u00A0\\u3000]+", " ").trim();
    }

    /** 去掉 HTML 注释：注释里的示例代码/说明文字常含 data="..."、goTask(this) 字样，不能当数据解析。 */
    static String stripComments(String html) {
        if (html == null) return "";
        return html.replaceAll("(?s)<!--.*?-->", " ");
    }

    /** 取标签属性值（属性顺序任意，支持双引号/单引号/无引号）。找不到返回 null。 */
    public static String attr(String tag, String name) {
        if (tag == null || name == null || name.isEmpty()) return null;
        Pattern p = Pattern.compile("(?is)(?:^|\\s)" + Pattern.quote(name)
                + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))");
        Matcher m = p.matcher(tag);
        if (!m.find()) return null;
        String v = m.group(1) != null ? m.group(1) : (m.group(2) != null ? m.group(2) : m.group(3));
        return v == null ? null : htmlUnescape(v).trim();
    }

    private static int indexOfIgnoreCase(String haystack, String needle, int from) {
        if (haystack == null || needle == null) return -1;
        int nLen = needle.length();
        int hLen = haystack.length();
        if (nLen == 0) return Math.max(0, Math.min(from, hLen));
        int start = Math.max(0, from);
        int limit = hLen - nLen;
        for (int i = start; i <= limit; i++) {
            if (haystack.regionMatches(true, i, needle, 0, nLen)) {
                return i;
            }
        }
        return -1;
    }

    private static int lastIndexOfIgnoreCase(String haystack, String needle, int from) {
        if (haystack == null || needle == null) return -1;
        int nLen = needle.length();
        int hLen = haystack.length();
        if (nLen == 0) return Math.max(0, Math.min(from, hLen));
        int start = Math.min(from, hLen - nLen);
        for (int i = start; i >= 0; i--) {
            if (haystack.regionMatches(true, i, needle, 0, nLen)) {
                return i;
            }
        }
        return -1;
    }

    private static String decodeUrlAttr(String raw) {
        if (raw == null) return null;
        String s = htmlUnescape(raw).trim();
        // 仅当整条 URL 本身被百分号编码（如 https%3A%2F%2F... 或 %2F...）时才整体解码，
        // 避免破坏已合法 URL 的查询参数里的 %23 / %26 / %20 / %3D。
        if (s.matches("(?i)^(?:https?%3A%2F%2F|%2F).*")) {
            try {
                s = URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8.name());
            } catch (Exception ignored) {
                // 非法百分号编码：保留原文，由上层判断是否可用
            }
        }
        return s;
    }

    /** 归一化链接：解实体/百分号、补全相对地址、把学习通 http 升级为 https。 */
    public static String normalizeUrl(String raw, String defaultBase) {
        if (raw == null) return null;
        String s = decodeUrlAttr(raw).trim();
        if (s.isEmpty() || s.startsWith("#")) return null;
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.startsWith("javascript:") || lower.startsWith("void(") || lower.startsWith("mailto:") || lower.startsWith("tel:")) {
            return null;
        }
        String base = (defaultBase == null || defaultBase.isEmpty()) ? DEFAULT_MOOC_BASE : defaultBase;
        if (s.startsWith("//")) {
            s = "https:" + s;
        } else if (s.startsWith("/")) {
            s = originOf(base) + s;
        } else if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            // 拒绝明显不是链接的相对“文字”（如注释里的示例 data="作业详情直链"）。
            if (!s.contains("/") && !s.contains("?") && !s.contains(".")) return null;
            if (s.matches("(?i)^[a-z0-9.-]+\\.[a-z]{2,}(?::\\d+)?(?:/.*)?$")) {
                s = "https://" + s;
            } else {
                s = base.replaceAll("/+$", "") + "/" + (s.startsWith("./") ? s.substring(2) : s);
            }
        }
        try {
            URL parsed = new URL(s);
            String scheme = parsed.getProtocol();
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) return null;
            String host = parsed.getHost();
            if (host == null || host.isEmpty()) return null;
            if ("http".equalsIgnoreCase(scheme) && isChaoxingHost(host)) {
                s = "https://" + s.substring("http://".length());
            }
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    private static String originOf(String url) {
        try {
            URL u = new URL(url);
            return u.getProtocol() + "://" + u.getAuthority();
        } catch (Exception e) {
            return DEFAULT_MOOC_BASE;
        }
    }

    private static final Pattern STRICT_HOST_PATTERN = Pattern.compile(
            "^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$");

    /** 是否学习通（超星）域名；先做严格 DNS 主机名校验，防止反斜杠/用户信息解析差异绕过。 */
    public static boolean isChaoxingHost(String host) {
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT);
        if (!STRICT_HOST_PATTERN.matcher(h).matches()) return false;
        return h.equals("chaoxing.com") || h.endsWith(".chaoxing.com")
                || h.equals("xuexitong.com") || h.endsWith(".xuexitong.com");
    }

    /** 把 {@code moocDomainName} 之类的值归一为纯主机名；非法则返回空串。 */
    public static String normalizeMoocHost(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty() || s.contains(" ") || s.contains("<")) return "";
        s = s.replaceFirst("(?i)^https?://", "");
        int slash = s.indexOf('/');
        if (slash >= 0) s = s.substring(0, slash);
        int colon = s.indexOf(':');
        if (colon >= 0) s = s.substring(0, colon);
        s = s.toLowerCase(Locale.ROOT);
        return isChaoxingHost(s) ? s : "";
    }

    // ------------------------------------------------------------------ 时间解析

    private static final class DateMatch {
        int start;
        int end;
        OffsetDateTime time;
    }

    private static OffsetDateTime toCn(LocalDateTime ldt) {
        return ldt.atZone(CN_ZONE).toOffsetDateTime();
    }

    private static String formatIso(OffsetDateTime odt) {
        return odt.format(ISO_OFFSET);
    }

    private static boolean looksLikeDateText(String s) {
        return s != null && Pattern.compile("\\d{1,4}\\s*[-/年.]\\s*\\d{1,2}\\s*[-/月.]\\s*\\d{1,2}").matcher(s).find();
    }

    private static LocalDateTime parseDateTimeValue(String raw, long nowMs, boolean endOfDayDefault) {
        if (raw == null) return null;
        String s = raw.trim().replace('：', ':').replace('／', '/');
        Matcher full = FULL_DT_PATTERN.matcher(s);
        if (full.find()) {
            try {
                int y = Integer.parseInt(full.group(1));
                int mo = Integer.parseInt(full.group(2));
                int d = Integer.parseInt(full.group(3));
                int hh;
                int mm;
                if (full.group(4) != null) {
                    hh = Integer.parseInt(full.group(4));
                    mm = Integer.parseInt(full.group(5));
                } else {
                    hh = endOfDayDefault ? 23 : 0;
                    mm = endOfDayDefault ? 59 : 0;
                }
                return LocalDateTime.of(y, mo, d, hh, mm);
            } catch (Exception e) {
                return null;
            }
        }
        Matcher shortM = SHORT_DT_PATTERN.matcher(s);
        if (shortM.find()) {
            int mo = parseIntSafe(shortM.group(1), 10);
            int d = parseIntSafe(shortM.group(2), 10);
            int hh = parseIntSafe(shortM.group(3), 10);
            int mm = parseIntSafe(shortM.group(4), 10);
            if (mo < 1 || mo > 12 || d < 1 || d > 31 || hh < 0 || hh > 23 || mm < 0 || mm > 59) return null;
            int nowYear = Instant.ofEpochMilli(nowMs).atZone(CN_ZONE).getYear();
            LocalDateTime best = null;
            long bestDiff = Long.MAX_VALUE;
            for (int y = nowYear - 1; y <= nowYear + 1; y += 1) {
                try {
                    LocalDateTime cand = LocalDateTime.of(y, mo, d, hh, mm);
                    long diff = Math.abs(cand.atZone(CN_ZONE).toInstant().toEpochMilli() - nowMs);
                    if (diff < bestDiff) {
                        bestDiff = diff;
                        best = cand;
                    }
                } catch (Exception ignored) {
                    // 2 月 30 日之类不存在的日期，换下一个年份
                }
            }
            return best;
        }
        return null;
    }

    /** 找出文本中所有完整日期时间；没有 4 位年份时退化为“MM-DD HH:mm”就近补年。 */
    private static List<DateMatch> findDateMatches(String text, long nowMs, boolean endOfDayDefault) {
        List<DateMatch> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        Matcher full = FULL_DT_PATTERN.matcher(text);
        while (full.find()) {
            String raw = full.group();
            LocalDateTime ldt = parseDateTimeValue(raw, nowMs, endOfDayDefault);
            if (ldt != null) {
                DateMatch dm = new DateMatch();
                dm.start = full.start();
                dm.end = full.end();
                dm.time = toCn(ldt);
                out.add(dm);
            }
        }
        if (!out.isEmpty()) return out;
        Matcher shortM = SHORT_DT_PATTERN.matcher(text);
        while (shortM.find()) {
            String raw = shortM.group();
            LocalDateTime ldt = parseDateTimeValue(raw, nowMs, endOfDayDefault);
            if (ldt != null) {
                DateMatch dm = new DateMatch();
                dm.start = shortM.start();
                dm.end = shortM.end();
                dm.time = toCn(ldt);
                out.add(dm);
            }
        }
        return out;
    }

    private static boolean nearDeadlineWord(String text, int start, int end) {
        int from = Math.max(0, start - 14);
        int to = Math.min(text.length(), end + 14);
        String around = text.substring(from, to);
        return around.contains("截止") || around.contains("结束") || around.contains("到期")
                || around.toLowerCase(Locale.ROOT).contains("deadline");
    }

    private static long parseRemainingMs(String frag) {
        if (frag == null) return 0;
        long ms = 0;
        Matcher d = Pattern.compile("(\\d{1,4})\\s*天").matcher(frag);
        if (d.find()) {
            int days = Math.min(3650, parseIntSafe(d.group(1), 10));
            ms += days * 24L * 3600L * 1000L;
        }
        Matcher h = Pattern.compile("(\\d{1,4})\\s*(?:小时|时)").matcher(frag);
        if (h.find()) {
            int hours = Math.min(24 * 365, parseIntSafe(h.group(1), 10));
            ms += hours * 3600L * 1000L;
        }
        Matcher mi = Pattern.compile("(\\d{1,4})\\s*(?:分钟|分)").matcher(frag);
        if (mi.find()) {
            int mins = Math.min(60 * 24 * 365, parseIntSafe(mi.group(1), 10));
            ms += mins * 60L * 1000L;
        }
        return ms;
    }

    private static final class DueInfo {
        String dueAt;
        String dueText = "";
        boolean estimated;
        boolean expired;
    }

    private static DueInfo extractDue(String blockText, long nowMs) {
        DueInfo info = new DueInfo();
        if (blockText == null) return info;
        // 1) “剩余 2 天 3 小时”这类相对时间：列表页最常见，按当前时间推算截止点。
        Matcher rm = REMAINING_PATTERN.matcher(blockText);
        if (rm.find()) {
            String frag = collapseSpaces(rm.group());
            info.dueText = frag;
            String context = blockText.substring(Math.max(0, rm.start() - 6), Math.min(blockText.length(), rm.end() + 8));
            if (context.contains("已过期") || context.contains("已截止") || context.contains("已结束")
                    || blockText.contains("已过期")) {
                info.expired = true;
                return info;
            }
            long ms = parseRemainingMs(frag);
            if (ms > 0) {
                info.dueAt = formatIso(Instant.ofEpochMilli(nowMs + ms).atZone(CN_ZONE).toOffsetDateTime());
                info.estimated = true;
                return info;
            }
        }
        if (blockText.contains("已过期") || blockText.contains("已截止")) {
            info.expired = true;
        }
        // 2) 明确的“截止时间：yyyy-MM-dd HH:mm”（纯日期默认按当天 23:59 截止，避免早过期 24h）。
        List<DateMatch> matches = findDateMatches(blockText, nowMs, true);
        if (matches.isEmpty()) return info;
        DateMatch chosen = null;
        for (DateMatch dm : matches) {
            if (nearDeadlineWord(blockText, dm.start, dm.end)) {
                chosen = dm;
                break;
            }
        }
        if (chosen == null && matches.size() == 1) chosen = matches.get(0);
        if (chosen != null) {
            info.dueAt = formatIso(chosen.time);
            info.dueText = collapseSpaces(blockText.substring(chosen.start, chosen.end));
        }
        return info;
    }

    /** 从任意文本里提取“开始 至 结束”时间段；只找到 1 个时间时 endAt 为 null。 */
    private static void applyTimeRange(ExamItem item, String text, long nowMs) {
        List<DateMatch> startMatches = findDateMatches(text, nowMs, false);
        if (startMatches.isEmpty()) return;
        List<DateMatch> endMatches = findDateMatches(text, nowMs, true);
        DateMatch start = startMatches.get(0);
        DateMatch end = endMatches.size() >= 2 ? endMatches.get(1) : null;
        item.startAt = formatIso(start.time);
        item.endAt = end == null ? null : formatIso(end.time);
        int endPos = end == null ? start.end : end.end;
        item.timeText = collapseSpaces(text.substring(start.start, endPos));
    }

    // ------------------------------------------------------------------ 文本/元素提取

    private static boolean isMeaningfulTitle(String title) {
        if (title == null) return false;
        String t = title.trim();
        if (t.isEmpty() || t.length() > 160) return false;
        for (String blocked : TITLE_BLOCKLIST) {
            if (t.equals(blocked)) return false;
        }
        for (String word : HOMEWORK_STATUS_WORDS) {
            if (t.equals(word)) return false;
        }
        for (String word : EXAM_STATUS_WORDS) {
            if (t.equals(word)) return false;
        }
        if (t.matches("^[\\d\\s.、，,()（）\\-+/]+$")) return false;
        if (t.matches("^(剩余|截止|发布|考试时间|作答时间|时长|满分|得分)[:：].*$")) return false;
        return true;
    }

    private static String cleanTitle(String raw) {
        String t = collapseSpaces(raw);
        for (String suffix : new String[]{"进入考试", "开始考试", "查看详情", "查看", "去完成", "立即查看", "进入作业"}) {
            if (t.length() > suffix.length() + 1 && t.endsWith(suffix)) {
                t = t.substring(0, t.length() - suffix.length()).trim();
            }
        }
        return t;
    }

    /** 取 class 含指定关键字的元素的 title 属性或内部文本（只取第一个有意义的）。 */
    private static String titleByClass(String html, String keyword) {
        if (html == null || keyword == null) return null;
        Matcher m = TAG_PATTERN.matcher(html);
        while (m.find()) {
            String tag = m.group(0);
            String cls = attr(tag, "class");
            if (cls == null || !cls.toLowerCase(Locale.ROOT).contains(keyword)) continue;
            String t = attr(tag, "title");
            if (isMeaningfulTitle(t)) return cleanTitle(t);
            int close = indexOfIgnoreCase(html, "</" + m.group(1), m.end());
            int end = close < 0 ? Math.min(html.length(), m.end() + 800) : close;
            String text = cleanTitle(stripTags(html.substring(m.end(), end)));
            if (isMeaningfulTitle(text)) return text;
        }
        return null;
    }

    /** 取 class 含指定关键字的所有元素内部文本（去重、保序、限制数量）。 */
    private static List<String> textsByClass(String html, String keyword, int limit) {
        List<String> out = new ArrayList<>();
        if (html == null || keyword == null) return out;
        Matcher m = TAG_PATTERN.matcher(html);
        while (m.find() && out.size() < limit) {
            String tag = m.group(0);
            String cls = attr(tag, "class");
            if (cls == null || !cls.toLowerCase(Locale.ROOT).contains(keyword)) continue;
            int close = indexOfIgnoreCase(html, "</" + m.group(1), m.end());
            int end = close < 0 ? Math.min(html.length(), m.end() + 400) : close;
            String text = stripTags(html.substring(m.end(), end));
            if (!text.isEmpty() && !out.contains(text)) out.add(text);
        }
        return out;
    }

    private static String firstAttrByTag(String html, String tagName, String attrName) {
        if (html == null) return null;
        Matcher m = Pattern.compile("(?is)<" + tagName + "\\b[^>]*>").matcher(html);
        while (m.find()) {
            String v = attr(m.group(0), attrName);
            if (v != null && !v.isEmpty()) return v;
        }
        return null;
    }

    /**
     * 从课程卡片片段里提取教师名：优先 {@code p.line2.color3[title]}，其次
     * {@code p.overHidden2}；显式排除 {@code course-name}（当前页面常把
     * {@code overHidden2} 同时挂在课程名 span 上，不能把课名当老师）。
     */
    private static String teacherFromSegment(String html) {
        if (html == null || html.isEmpty()) return "";
        Matcher m = TAG_PATTERN.matcher(html);
        while (m.find()) {
            String tag = m.group(0);
            String cls = attr(tag, "class");
            if (cls == null) continue;
            String lc = cls.toLowerCase(Locale.ROOT);
            if (lc.contains("course-name") || lc.contains("course-title")) continue;
            if (!(lc.contains("overhidden2") || lc.contains("line2") || lc.contains("teacher"))) continue;
            String t = attr(tag, "title");
            if (t != null && !t.isEmpty() && isMeaningfulTitle(t)) return cleanTitle(t);
            int close = indexOfIgnoreCase(html, "</" + m.group(1), m.end());
            int end = close < 0 ? Math.min(html.length(), m.end() + 200) : close;
            String text = cleanTitle(stripTags(html.substring(m.end(), end)));
            if (isMeaningfulTitle(text)) return text;
        }
        return "";
    }

    private static String scanKeyword(String text, String[] words) {
        if (text == null) return "";
        int best = Integer.MAX_VALUE;
        String found = "";
        for (String w : words) {
            int i = text.indexOf(w);
            if (i >= 0 && i < best) {
                best = i;
                found = w;
            }
        }
        return found;
    }

    private static String joinStatuses(List<String> statuses) {
        StringBuilder sb = new StringBuilder();
        for (String s : statuses) {
            String v = collapseSpaces(s);
            if (v.isEmpty()) continue;
            if (sb.indexOf(v) >= 0) continue;
            if (sb.length() > 0) sb.append(" / ");
            sb.append(v);
        }
        return sb.toString();
    }

    private static String firstFocusStatus(String[] list, String text) {
        if (list == null || text == null) return "";
        for (String w : list) {
            if (text.contains(w)) return w;
        }
        return "";
    }

    private static String stableId(String prefix, String... parts) {
        long hash = 0xcbf29ce484222325L;
        for (String part : parts) {
            if (part == null) continue;
            byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
            for (byte b : bytes) {
                hash ^= (b & 0xffL);
                hash *= 0x100000001b3L;
            }
            hash ^= 0x1fL;
            hash *= 0x100000001b3L;
        }
        return prefix + "-" + Long.toHexString(hash);
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    // ------------------------------------------------------------------ 课程列表

    public static Map<String, String> parseQuery(String url) {
        Map<String, String> out = new LinkedHashMap<>();
        if (url == null) return out;
        String s = htmlUnescape(url.trim());
        int q = s.indexOf('?');
        if (q < 0) return out;
        String query = s.substring(q + 1);
        int hash = query.indexOf('#');
        if (hash >= 0) query = query.substring(0, hash);
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String k = (eq < 0 ? pair : pair.substring(0, eq)).trim().toLowerCase(Locale.ROOT);
            String v = eq < 0 ? "" : pair.substring(eq + 1);
            try {
                v = URLDecoder.decode(v, StandardCharsets.UTF_8.name());
            } catch (Exception ignored) {
                // 保留原始值
            }
            if (!k.isEmpty()) out.put(k, v.trim());
        }
        return out;
    }

    private static String courseKey(String courseId, String clazzId) {
        return courseId + "|" + clazzId;
    }

    private static void fillCourseFromQuery(CourseItem item, Map<String, String> q) {
        String cid = firstNonEmpty(q.get("courseid"), q.get("course_id"));
        String clz = firstNonEmpty(q.get("clazzid"), q.get("clazz_id"), q.get("classid"));
        String cpi = firstNonEmpty(q.get("cpi"), q.get("personid"), q.get("person_id"));
        if (!cid.isEmpty()) item.courseId = cid;
        if (!clz.isEmpty()) item.clazzId = clz;
        if (!cpi.isEmpty()) {
            if (item.cpi == null || item.cpi.isEmpty()) item.cpi = cpi;
        }
        String pid = firstNonEmpty(q.get("personid"), q.get("person_id"), q.get("pid"));
        if (!pid.isEmpty()) item.personId = pid;
    }

    private static String buildCoursePageUrl(CourseItem item, String foundHref, String defaultBase) {
        if (foundHref != null && !foundHref.trim().isEmpty()) {
            // 相对 stucoursemiddle 链接在学习通页面里是相对 mooc1 的，不能按 i.chaoxing.com 拼。
            String u = normalizeUrl(foundHref, DEFAULT_MOOC_BASE);
            if (u != null && u.contains("stucoursemiddle") && isChaoxingUrlHost(u)) return u;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(DEFAULT_MOOC_BASE).append("/visit/stucoursemiddle?courseid=").append(item.courseId)
                .append("&clazzid=").append(item.clazzId);
        if (item.cpi != null && !item.cpi.isEmpty()) sb.append("&cpi=").append(item.cpi);
        if (item.personId != null && !item.personId.isEmpty()) sb.append("&personid=").append(item.personId);
        sb.append("&ismooc2=1&v=2");
        return sb.toString();
    }

    /**
     * 解析课程列表 HTML（courselistdata 响应）。
     *
     * <p>兼容两类写法：① 链接 {@code /visit/stucoursemiddle?courseid=&clazzid=&cpi=}，
     * 名称在其后的 {@code span.course-name[title]}；② {@code li.course} 卡片把
     * courseId/clazzId/personId 写在标签属性上。重复课程按 courseid+clazzid 去重。</p>
     */
    public static List<CourseItem> parseCourses(String html, String defaultBase) {
        List<CourseItem> out = new ArrayList<>();
        if (html == null || html.isEmpty()) return out;
        String base = (defaultBase == null || defaultBase.isEmpty()) ? DEFAULT_MOOC_BASE : defaultBase;
        html = stripComments(html);
        Map<String, CourseItem> byKey = new LinkedHashMap<>();

        // 1) 以 stucoursemiddle 链接为主（当前网页版结构；含 js 字符串里的相对链接）。
        Pattern linkPattern = Pattern.compile("(?is)(?:href\\s*=\\s*[\"']|[\"'])([^\"'<>\\s]*stucoursemiddle\\?[^\"'<>\\s]+)[\"']");
        Matcher lm = linkPattern.matcher(html);
        while (lm.find()) {
            String rawHref = lm.group(1);
            Map<String, String> q = parseQuery(rawHref);
            CourseItem item = new CourseItem();
            fillCourseFromQuery(item, q);
            if (item.courseId == null || item.courseId.isEmpty() || item.clazzId == null || item.clazzId.isEmpty()) continue;
            String key = courseKey(item.courseId, item.clazzId);
            CourseItem existing = byKey.get(key);

            // 标准学习通双 <a> 课程卡里第一个 <a> 仅包封面图，课名和教师在同 <li> 后续节点中。
            String after = html.substring(lm.end(), Math.min(html.length(), lm.end() + 2400));
            int closeLi = indexOfIgnoreCase(after, "</li>", 0);
            String seg = closeLi >= 0 ? after.substring(0, closeLi) : after;
            String name = titleByClass(seg, "course-name");
            if (name == null) name = titleByClass(seg, "course-title");
            if (name == null) name = titleByClass(seg, "title");
            if (name == null) {
                String anchorTitle = firstAttrByTag(seg, "a", "title");
                if (isMeaningfulTitle(anchorTitle)) name = cleanTitle(anchorTitle);
            }
            if (name == null || name.isEmpty()) {
                int closeA = indexOfIgnoreCase(seg, "</a>", 0);
                String text = stripTags(closeA >= 0 ? seg.substring(0, closeA) : seg);
                String firstLine = text.length() > 60 ? text.substring(0, 60) : text;
                name = isMeaningfulTitle(firstLine) ? cleanTitle(firstLine) : "未命名课程";
            }
            String teacher = firstNonEmpty(
                    teacherFromSegment(seg),
                    titleByClass(seg, "line2"),
                    titleByClass(seg, "teacher"));
            if (existing != null) {
                if (("未命名课程".equals(existing.name) || existing.name == null || existing.name.isEmpty())
                        && !"未命名课程".equals(name)) {
                    existing.name = name;
                }
                if ((existing.teacher == null || existing.teacher.isEmpty()) && !teacher.isEmpty()) {
                    existing.teacher = teacher;
                }
                continue;
            }
            item.name = name;
            item.teacher = teacher;
            item.id = stableId("course", item.courseId, item.clazzId);
            item.pageUrl = buildCoursePageUrl(item, rawHref, base);
            byKey.put(key, item);
        }

        // 2) 旧版/卡片式：li.course 标签上的 courseId / clazzId / personId 属性。
        Matcher li = Pattern.compile("(?is)<li\\b[^>]*>").matcher(html);
        while (li.find()) {
            String tag = li.group();
            String cls = attr(tag, "class");
            String cid = firstNonEmpty(attr(tag, "courseid"), attr(tag, "courseId"), attr(tag, "data-courseid"));
            String clz = firstNonEmpty(attr(tag, "clazzid"), attr(tag, "clazzId"), attr(tag, "classid"), attr(tag, "data-clazzid"));
            String pid = firstNonEmpty(attr(tag, "personid"), attr(tag, "personId"), attr(tag, "data-personid"));
            boolean courseLike = !cid.isEmpty();
            if (!courseLike && cls != null) {
                for (String token : cls.toLowerCase(Locale.ROOT).split("\\s+")) {
                    if (token.equals("course")) {
                        courseLike = true;
                        break;
                    }
                }
            }
            if (!courseLike) continue;
            int closeLi = indexOfIgnoreCase(html, "</li>", li.end());
            int end = closeLi < 0 ? Math.min(html.length(), li.end() + 3000) : closeLi;
            String block = html.substring(li.start(), end);
            String href = null;
            Matcher hm = Pattern.compile("(?is)href\\s*=\\s*[\"']([^\"']*stucoursemiddle[^\"']*)[\"']").matcher(block);
            if (hm.find()) href = hm.group(1);
            if (cid.isEmpty() && href != null) {
                CourseItem tmp = new CourseItem();
                fillCourseFromQuery(tmp, parseQuery(href));
                cid = tmp.courseId == null ? "" : tmp.courseId;
                clz = tmp.clazzId == null ? "" : tmp.clazzId;
                if (pid.isEmpty() && tmp.personId != null) pid = tmp.personId;
            }
            if (cid.isEmpty() || clz.isEmpty()) continue;
            String key = courseKey(cid, clz);
            if (byKey.containsKey(key)) continue;
            CourseItem item = new CourseItem();
            item.courseId = cid;
            item.clazzId = clz;
            item.personId = pid;
            item.cpi = firstNonEmpty(attr(tag, "cpi"), attr(tag, "data-cpi"));
            String name = firstNonEmpty(
                    titleByClass(block, "course-name"),
                    titleByClass(block, "course-title"),
                    titleByClass(block, "title"));
            if (name.isEmpty()) {
                String text = stripTags(block);
                name = isMeaningfulTitle(text.length() > 60 ? text.substring(0, 60) : text)
                        ? cleanTitle(text.length() > 60 ? text.substring(0, 60) : text) : "未命名课程";
            }
            item.name = name;
            item.teacher = firstNonEmpty(teacherFromSegment(block), titleByClass(block, "teacher"));
            item.id = stableId("course", cid, clz);
            item.pageUrl = buildCoursePageUrl(item, href, base);
            byKey.put(key, item);
        }

        out.addAll(byKey.values());
        return out;
    }

    // ------------------------------------------------------------------ 课程页隐藏参数

    /** 取 {@code <input id="X" value="Y">}（id 或 name 匹配，属性顺序任意）。 */
    public static String hiddenValue(String html, String id) {
        if (html == null || id == null || id.isEmpty()) return "";
        Matcher m = INPUT_TAG_PATTERN.matcher(html);
        while (m.find()) {
            String tag = m.group();
            String tagId = attr(tag, "id");
            String tagName = attr(tag, "name");
            if (id.equalsIgnoreCase(tagId == null ? "" : tagId) || id.equalsIgnoreCase(tagName == null ? "" : tagName)) {
                String v = attr(tag, "value");
                if (v != null) return v;
            }
        }
        return "";
    }

    /** 取页面 JS 里形如 {@code var workEnc = "..."} / {@code "workEnc":"..."} 的值。 */
    public static String jsValue(String html, String name) {
        if (html == null || name == null || name.isEmpty()) return "";
        Pattern p = Pattern.compile("(?i)(?<![A-Za-z0-9_$])[\"']?" + Pattern.quote(name)
                + "[\"']?\\s*[:=]\\s*[\"']([^\"']{1,512})[\"']");
        Matcher m = p.matcher(html);
        return m.find() ? htmlUnescape(m.group(1)).trim() : "";
    }

    /**
     * 提取课程中间页（stucoursemiddle）中的隐藏参数。
     * 键：courseid/clazzid/cpi/personid/enc/openc/oldenc/workEnc/examEnc/ut/t/
     * moocDomainName/moocDomain。取不到的键不会出现在返回 Map 里。
     */
    public static Map<String, String> parseCourseContext(String html) {
        Map<String, String> out = new LinkedHashMap<>();
        if (html == null || html.isEmpty()) return out;
        String[] hiddenIds = {
                "courseid", "courseId", "clazzid", "clazzId", "cpi", "personid", "personId",
                "enc", "openc", "oldenc", "workEnc", "examEnc", "ut", "t",
                "moocDomainName", "moocDomain"
        };
        for (String id : hiddenIds) {
            String v = hiddenValue(html, id);
            if (v.isEmpty()) v = jsValue(html, id);
            if (!v.isEmpty()) out.put(id, v);
        }
        // 别名归一：统一用小写/约定键名，方便插件读取。
        Map<String, String> norm = new LinkedHashMap<>();
        putIfPresent(norm, "courseid", firstNonEmpty(out.get("courseid"), out.get("courseId")));
        putIfPresent(norm, "clazzid", firstNonEmpty(out.get("clazzid"), out.get("clazzId")));
        putIfPresent(norm, "cpi", out.get("cpi"));
        putIfPresent(norm, "personid", firstNonEmpty(out.get("personid"), out.get("personId")));
        putIfPresent(norm, "enc", out.get("enc"));
        putIfPresent(norm, "openc", out.get("openc"));
        putIfPresent(norm, "oldenc", out.get("oldenc"));
        putIfPresent(norm, "workEnc", out.get("workEnc"));
        putIfPresent(norm, "examEnc", out.get("examEnc"));
        putIfPresent(norm, "ut", out.get("ut"));
        putIfPresent(norm, "t", out.get("t"));
        putIfPresent(norm, "moocDomainName", firstNonEmpty(out.get("moocDomainName"), out.get("moocDomain")));
        return norm;
    }

    private static void putIfPresent(Map<String, String> map, String key, String value) {
        if (value != null && !value.trim().isEmpty()) map.put(key, value.trim());
    }

    /**
     * 从课程页里发现“课程考试列表”的显式入口 URL（若有）。
     * 只接受明显指向考试列表或带 examId 的链接；全校考试列表（examcode/examlist）
     * 不在此返回（它由插件单独请求一次作为兜底）。
     */
    private static boolean isChaoxingUrlHost(String url) {
        try {
            URL parsed = new URL(url);
            return isChaoxingHost(parsed.getHost());
        } catch (Exception e) {
            return false;
        }
    }

    public static String extractExamEntryUrl(String html, String defaultBase) {
        if (html == null || html.isEmpty()) return null;
        List<String> candidates = new ArrayList<>();
        Matcher am = EXAM_LINK_PATTERN.matcher(html);
        while (am.find()) candidates.add(am.group(1));
        Matcher um = ANY_EXAM_URL_PATTERN.matcher(html);
        while (um.find()) candidates.add(um.group());
        for (String raw : candidates) {
            String u = normalizeUrl(raw, defaultBase);
            if (u == null || !isChaoxingUrlHost(u)) continue;
            String lower = u.toLowerCase(Locale.ROOT);
            if (lower.contains("examcode/examlist")) continue;
            if (lower.contains("exam-list") || lower.contains("examlist") || lower.contains("examid=")
                    || lower.contains("/exam/test") || lower.contains("exam-ans")) {
                return u;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ 作业列表

    private static int findEnclosingLiStart(String html, int pos) {
        int liStart = lastIndexOfIgnoreCase(html, "<li", pos);
        if (liStart >= 0 && pos - liStart < 4000) return liStart;
        return Math.max(0, pos - 300);
    }

    private static int findBlockEnd(String html, int pos, int nextPos) {
        int liEnd = indexOfIgnoreCase(html, "</li>", pos);
        int hard = Math.min(html.length(), pos + 4000);
        int end = liEnd >= 0 ? Math.min(liEnd + 5, hard) : hard;
        if (nextPos > pos && nextPos < end) {
            int nextLi = lastIndexOfIgnoreCase(html, "<li", nextPos);
            if (nextLi > pos) end = nextLi;
        }
        return Math.min(html.length(), end);
    }

    private static String pickUrlFromBlock(String block, String defaultBase, boolean preferWork) {
        if (block == null) return null;
        Matcher dm = DATA_ATTR_PATTERN.matcher(block);
        while (dm.find()) {
            String u = normalizeUrl(dm.group(1), defaultBase);
            if (u != null) return u;
        }
        Matcher hm = HREF_ATTR_PATTERN.matcher(block);
        while (hm.find()) {
            String raw = hm.group(1);
            String lower = raw.toLowerCase(Locale.ROOT);
            if (lower.startsWith("javascript:") || raw.trim().startsWith("#")) continue;
            String u = normalizeUrl(raw, defaultBase);
            if (u == null) continue;
            if (!preferWork || lower.contains("work") || u.toLowerCase(Locale.ROOT).contains("work")) return u;
        }
        return null;
    }

    private static String workIdFromUrl(String url) {
        if (url == null) return "";
        Map<String, String> q = parseQuery(url);
        String id = firstNonEmpty(q.get("workid"), q.get("work_id"), q.get("answerid"), q.get("id"));
        if (id.isEmpty()) {
            Matcher m = WORK_ID_PATTERN.matcher(url);
            if (m.find()) id = m.group(1);
        }
        return id;
    }

    private static HomeworkItem buildHomeworkItem(
            String block, String courseName, String courseId, String clazzId,
            String defaultBase, long nowMs, String forcedUrl) {
        String url = forcedUrl != null ? forcedUrl : pickUrlFromBlock(block, defaultBase, true);
        if (url == null) return null;
        String blockText = stripTags(block);

        String title = null;
        for (String hint : TITLE_CLASS_HINTS) {
            title = titleByClass(block, hint);
            if (title != null) break;
        }
        if (title == null) {
            String anchorTitle = firstAttrByTag(block, "a", "title");
            if (isMeaningfulTitle(anchorTitle)) title = cleanTitle(anchorTitle);
        }
        if (title == null) {
            String dataTitle = firstAttrByTag(block, "li", "data-title");
            if (isMeaningfulTitle(dataTitle)) title = cleanTitle(dataTitle);
        }
        if (title == null) title = "未命名作业";

        String status = "";
        List<String> statusTexts = textsByClass(block, "status", 2);
        for (String s : statusTexts) {
            String kw = scanKeyword(s, HOMEWORK_STATUS_WORDS);
            if (!kw.isEmpty()) {
                status = kw;
                break;
            }
        }
        // 避免把作业标题里的“已完成/已过期”误判成作业状态，先从扫描文本中剔除已提取的标题。
        String nonTitleText = (!"未命名作业".equals(title) && !title.isEmpty())
                ? blockText.replace(title, " ")
                : blockText;
        if (status.isEmpty()) status = scanKeyword(nonTitleText, HOMEWORK_STATUS_WORDS);
        if (status.isEmpty()) {
            for (String s : statusTexts) {
                if (!s.isEmpty() && s.length() <= 24 && !s.contains("剩余")) {
                    status = s;
                    break;
                }
            }
        }

        DueInfo due = extractDue(nonTitleText, nowMs);
        HomeworkItem item = new HomeworkItem();
        item.title = title;
        item.courseName = courseName == null ? "" : courseName;
        item.courseId = courseId == null ? "" : courseId;
        item.clazzId = clazzId == null ? "" : clazzId;
        item.status = status;
        item.dueAt = due.dueAt;
        item.dueText = due.dueText;
        item.dueEstimated = due.estimated;
        item.expired = due.expired || status.contains("已过期") || status.contains("已截止") || status.contains("已结束");
        item.url = url;
        String wid = workIdFromUrl(url);
        if (wid.isEmpty()) {
            item.id = stableId("hw", courseId, clazzId, url, title);
        } else {
            item.id = "hw-" + (courseId == null || courseId.isEmpty() ? "x" : courseId) + "-" + wid;
        }
        return item;
    }

    /**
     * 解析作业列表 HTML。
     *
     * <p>主路径：{@code <li onclick="goTask(this);" data="URL">} + {@code overHidden2}
     * 标题 + {@code status} 状态 + 文本里的“剩余 X 天 Y 小时”。找不到 goTask 时退化为
     * 匹配 {@code work/task|work/view|workId=} 链接的 {@code <a>} 块。结果按 URL 去重。</p>
     *
     * @param html        作业列表页（或课程页）HTML
     * @param courseName  课程名（写入条目）
     * @param courseId    课程 id
     * @param clazzId     班级 id
     * @param moocHost    课程页的 moocDomainName（可为空，默认 mooc1.chaoxing.com）
     * @param nowMs       当前毫秒时间戳（用于推算“剩余时间”）
     */
    public static List<HomeworkItem> parseWorkList(
            String html, String courseName, String courseId, String clazzId,
            String moocHost, long nowMs) {
        List<HomeworkItem> out = new ArrayList<>();
        if (html == null || html.isEmpty()) return out;
        html = stripComments(html);
        String base = "https://" + (normalizeMoocHost(moocHost).isEmpty() ? "mooc1.chaoxing.com" : normalizeMoocHost(moocHost));
        Map<String, HomeworkItem> byUrl = new LinkedHashMap<>();

        // 1) goTask(this) 条目
        Matcher gm = GOTASK_PATTERN.matcher(html);
        List<Integer> positions = new ArrayList<>();
        while (gm.find()) positions.add(gm.start());
        for (int i = 0; i < positions.size(); i += 1) {
            int pos = positions.get(i);
            int nextPos = i + 1 < positions.size() ? positions.get(i + 1) : -1;
            int start = findEnclosingLiStart(html, pos);
            int end = findBlockEnd(html, pos, nextPos);
            if (end <= start) continue;
            String block = html.substring(start, end);
            HomeworkItem item = buildHomeworkItem(block, courseName, courseId, clazzId, base, nowMs, null);
            if (item != null && !byUrl.containsKey(item.url)) byUrl.put(item.url, item);
        }

        // 2) 兜底：没有 goTask 时匹配作业链接
        if (byUrl.isEmpty()) {
            Matcher am = WORK_ANCHOR_PATTERN.matcher(html);
            while (am.find()) {
                String href = am.group(1);
                String url = normalizeUrl(href, base);
                if (url == null || byUrl.containsKey(url)) continue;
                int start = findEnclosingLiStart(html, am.start());
                int closeLi = indexOfIgnoreCase(html, "</li>", am.end());
                int end = closeLi >= 0 ? Math.min(html.length(), closeLi + 5) : Math.min(html.length(), am.end() + 1500);
                if (end <= start) start = Math.max(0, am.start() - 200);
                String block = html.substring(start, Math.max(end, am.end()));
                HomeworkItem item = buildHomeworkItem(block, courseName, courseId, clazzId, base, nowMs, url);
                if (item != null && !byUrl.containsKey(item.url)) byUrl.put(item.url, item);
            }
        }

        out.addAll(byUrl.values());
        return out;
    }

    // ------------------------------------------------------------------ 考试列表

    private static String examIdFrom(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        Matcher m = EXAM_ID_PATTERN.matcher(raw);
        if (m.find()) return m.group(1);
        Map<String, String> q = parseQuery(raw);
        return firstNonEmpty(q.get("examid"), q.get("exam_id"), q.get("id"));
    }

    private static String pickExamUrl(String block, String defaultUrl) {
        if (block != null) {
            Matcher dm = DATA_ATTR_PATTERN.matcher(block);
            while (dm.find()) {
                String u = normalizeUrl(dm.group(1), defaultUrl);
                if (u != null && !u.equals(defaultUrl)) return u;
            }
            Matcher hm = HREF_ATTR_PATTERN.matcher(block);
            while (hm.find()) {
                String raw = hm.group(1);
                String lower = raw.toLowerCase(Locale.ROOT);
                if (lower.startsWith("javascript:") || raw.trim().startsWith("#")) continue;
                if (!lower.contains("exam")) continue;
                String u = normalizeUrl(raw, defaultUrl);
                if (u != null && !u.equals(defaultUrl)) return u;
            }
        }
        return defaultUrl;
    }

    private static void fillExamStatus(ExamItem item, List<String> texts) {
        List<String> statuses = new ArrayList<>();
        for (String t : texts) {
            if (t == null) continue;
            String v = collapseSpaces(t);
            if (v.isEmpty() || v.length() > 40) continue;
            if (!statuses.contains(v)) statuses.add(v);
        }
        item.status = joinStatuses(statuses);
        item.examStatus = firstFocusStatus(EXAM_STATUS_WORDS, item.status);
        item.answerStatus = firstFocusStatus(EXAM_ANSWER_WORDS, item.status);
        if (item.examStatus.isEmpty() && !statuses.isEmpty()) {
            // 第一个不像“作答状态”的文本当作考试状态
            for (String s : statuses) {
                if (firstFocusStatus(EXAM_ANSWER_WORDS, s).isEmpty()) {
                    item.examStatus = s;
                    break;
                }
            }
        }
    }

    private static String pickExamTitle(String block, String fallbackText) {
        String title = null;
        for (String hint : TITLE_CLASS_HINTS) {
            title = titleByClass(block, hint);
            if (title != null) break;
        }
        if (title == null) {
            String anchorTitle = firstAttrByTag(block, "a", "title");
            if (isMeaningfulTitle(anchorTitle)) title = cleanTitle(anchorTitle);
        }
        if (title == null) {
            String dataTitle = firstAttrByTag(block, "li", "data-title");
            if (isMeaningfulTitle(dataTitle)) title = cleanTitle(dataTitle);
        }
        if (title == null && fallbackText != null) {
            String t = cleanTitle(fallbackText);
            if (isMeaningfulTitle(t)) title = t;
        }
        return title;
    }

    /** 解析课程内考试列表的“卡片/链接”结构（结构未确认，多套模式尽力匹配）。 */
    public static List<ExamItem> parseExamCards(String html, String courseName, String fallbackUrl, long nowMs) {
        List<ExamItem> out = new ArrayList<>();
        if (html == null || html.isEmpty()) return out;
        html = stripComments(html);
        Map<String, ExamItem> seen = new LinkedHashMap<>();
        String fallback = fallbackUrl == null ? DEFAULT_MOOC_BASE : fallbackUrl;
        List<int[]> blocks = new ArrayList<>();

        // 模式 A：goExam(this) / 带 data 的 goTask(this)（仅当块内出现 exam 或“考试”）
        Matcher ge = GOEXAM_PATTERN.matcher(html);
        while (ge.find()) blocks.add(new int[]{ge.start(), ge.end()});
        Matcher gt = GOTASK_PATTERN.matcher(html);
        while (gt.find()) {
            int start = findEnclosingLiStart(html, gt.start());
            int end = findBlockEnd(html, gt.start(), -1);
            String block = html.substring(start, Math.min(html.length(), end));
            String lower = block.toLowerCase(Locale.ROOT);
            if (lower.contains("exam") || block.contains("考试")) blocks.add(new int[]{gt.start(), gt.end()});
        }

        // 模式 B：考试链接（href 含 exam-ans / examId 等），排除考试列表自身
        Matcher ae = EXAM_LINK_PATTERN.matcher(html);
        while (ae.find()) blocks.add(new int[]{ae.start(), ae.end()});

        // 模式 C：带 exam 属性的 li/div 卡片（没有链接时用 fallbackUrl 作为只读入口）
        Matcher card = Pattern.compile("(?is)<(?:li|div)\\b[^>]*(?:examid|exam-id|data-exam|class\\s*=\\s*[\"'][^\"']*exam[^\"']*[\"'])[^>]*>").matcher(html);
        while (card.find()) blocks.add(new int[]{card.start(), card.end()});

        for (int[] pair : blocks) {
            int pos = pair[0];
            int start = findEnclosingLiStart(html, pos);
            int end = findBlockEnd(html, pos, -1);
            if (end <= start) continue;
            String block = html.substring(start, end);
            String lower = block.toLowerCase(Locale.ROOT);
            String url = pickExamUrl(block, fallback);
            // 没有链接也没有 exam 线索的块跳过，避免把作业块/课程块误当考试
            boolean examHint = lower.contains("exam") || block.contains("考试");
            if (!examHint && (url == null || url.equals(fallback))) continue;
            if (url != null && url.equals(fallback) && block.contains("goTask(this)") && !examHint) continue;

            String blockText = stripTags(block);
            if (!blockText.contains("考试") && !lower.contains("exam") && !blockText.contains("时长")
                    && !blockText.contains("满分")) {
                continue;
            }
            // 至少要有时间或明确考试字样之一；纯导航/按钮块过滤掉
            List<DateMatch> dms = findDateMatches(blockText, nowMs, false);
            if (dms.isEmpty() && !blockText.contains("考试") && !blockText.contains("时长")) continue;

            ExamItem item = new ExamItem();
            String title = pickExamTitle(block, null);
            if (title == null || title.isEmpty()) {
                // 退化为锚文本
                String anchorText = "";
                Matcher at = Pattern.compile("(?is)<a\\b[^>]*>([\\s\\S]*?)</a>").matcher(block);
                if (at.find()) anchorText = cleanTitle(stripTags(at.group(1)));
                if (isMeaningfulTitle(anchorText)) title = anchorText;
            }
            if (title == null || title.isEmpty()) continue;
            item.title = title;
            item.courseName = courseName == null ? "" : courseName;
            applyTimeRange(item, blockText, nowMs);
            if (item.startAt == null) {
                // 时间放在属性/脚本里时兜底：直接扫整个块
                applyTimeRange(item, block, nowMs);
            }
            List<String> statusTexts = new ArrayList<>();
            for (String hint : STATUS_CLASS_HINTS) {
                for (String t : textsByClass(block, hint, 2)) {
                    if (!statusTexts.contains(t)) statusTexts.add(t);
                }
            }
            if (statusTexts.isEmpty()) {
                String kw = scanKeyword(blockText, EXAM_STATUS_WORDS);
                if (!kw.isEmpty()) statusTexts.add(kw);
                String ans = scanKeyword(blockText, EXAM_ANSWER_WORDS);
                if (!ans.isEmpty() && !statusTexts.contains(ans)) statusTexts.add(ans);
            }
            fillExamStatus(item, statusTexts);

            Matcher dur = Pattern.compile("(?:时长|考试时长)\\s*[:：]?\\s*(\\d+\\s*(?:分钟|min|小时)?)").matcher(blockText);
            if (dur.find()) item.duration = collapseSpaces(dur.group(1));
            else {
                Matcher dm2 = Pattern.compile("(\\d+)\\s*分钟").matcher(blockText);
                if (dm2.find()) item.duration = dm2.group(1) + " 分钟";
            }
            item.url = url == null ? fallback : url;
            String eid = examIdFrom(block);
            if (eid.isEmpty()) {
                Map<String, String> q = parseQuery(item.url);
                eid = firstNonEmpty(q.get("examid"), q.get("exam_id"));
            }
            item.id = eid.isEmpty()
                    ? stableId("exam", item.courseName, item.title, item.startAt == null ? item.timeText : item.startAt)
                    : "exam-" + eid;
            String key = item.title + "|" + (item.startAt == null ? item.timeText : item.startAt);
            if (!seen.containsKey(key)) seen.put(key, item);
        }
        out.addAll(seen.values());
        return out;
    }

    /** 解析全校考试列表（{@code <tr class="dataTr">} 表格）。 */
    public static List<ExamItem> parseExamTable(String html, String courseName, String fallbackUrl, long nowMs) {
        List<ExamItem> out = new ArrayList<>();
        if (html == null || html.isEmpty()) return out;
        html = stripComments(html);
        String fallback = fallbackUrl == null ? DEFAULT_MOOC_BASE : fallbackUrl;
        Map<String, ExamItem> seen = new LinkedHashMap<>();
        Matcher trm = TR_PATTERN.matcher(html);
        while (trm.find()) {
            String rowAttrs = trm.group(1);
            String rowInner = trm.group(2);
            String rowRaw = trm.group(0);
            if (!rowInner.toLowerCase(Locale.ROOT).contains("<td")) continue;
            List<String> cells = new ArrayList<>();
            Matcher cm = CELL_PATTERN.matcher(rowInner);
            while (cm.find()) cells.add(collapseSpaces(stripTags(cm.group(1))));
            if (cells.isEmpty()) continue;
            int timeIdx = -1;
            for (int i = 0; i < cells.size(); i += 1) {
                if (looksLikeDateText(cells.get(i))) {
                    timeIdx = i;
                    break;
                }
            }
            if (timeIdx < 0) continue;

            // 标题：时间列之前最近的“非编号、非空”单元格；找不到再向时间之后找。
            String title = "";
            for (int i = timeIdx - 1; i >= 0; i -= 1) {
                String c = cells.get(i);
                if (c.isEmpty()) continue;
                if (c.matches("^\\d{1,4}[.、]?$")) continue; // 编号列
                if (isMeaningfulTitle(c)) {
                    title = cleanTitle(c);
                    break;
                }
            }
            if (title.isEmpty()) {
                for (int i = timeIdx + 1; i < cells.size(); i += 1) {
                    String c = cells.get(i);
                    if (c.isEmpty() || c.matches("^\\d{1,4}[.、]?$")) continue;
                    if (scanKeyword(c, EXAM_STATUS_WORDS).isEmpty() && scanKeyword(c, EXAM_ANSWER_WORDS).isEmpty()
                            && isMeaningfulTitle(c)) {
                        title = cleanTitle(c);
                        break;
                    }
                }
            }
            if (title.isEmpty()) continue;

            ExamItem item = new ExamItem();
            item.title = title;
            item.courseName = courseName == null ? "" : courseName;
            applyTimeRange(item, cells.get(timeIdx), nowMs);
            if (item.startAt == null) {
                // 时间单元格格式异常时，整行再试一次
                applyTimeRange(item, stripTags(rowInner), nowMs);
            }

            List<String> statuses = new ArrayList<>();
            String duration = "";
            String mode = "";
            String score = "";
            for (int i = timeIdx + 1; i < cells.size(); i += 1) {
                String c = cells.get(i);
                if (c.isEmpty()) continue;
                if (c.matches("^[-—–/\\s]+$")) continue; // 占位符“-”不算状态/方式
                if (duration.isEmpty() && c.matches("^\\d+\\s*(?:分钟|min|小时)$")) {
                    duration = c;
                    continue;
                }
                if (!scanKeyword(c, EXAM_STATUS_WORDS).isEmpty() || !scanKeyword(c, EXAM_ANSWER_WORDS).isEmpty()) {
                    if (!statuses.contains(c)) statuses.add(c);
                    continue;
                }
                if (score.isEmpty() && c.matches("^\\d+(?:\\.\\d+)?\\s*分?$")) {
                    score = c;
                    continue;
                }
                if (mode.isEmpty()) mode = c;
            }
            if (statuses.isEmpty()) {
                // 没有可识别关键词时，把时间后紧邻的非空文本当状态（最多 2 个）
                int added = 0;
                for (int i = timeIdx + 1; i < cells.size() && added < 2; i += 1) {
                    String c = cells.get(i);
                    if (c.isEmpty() || c.equals(duration) || c.matches("^\\d+(?:\\.\\d+)?\\s*分?$")) continue;
                    if (!statuses.contains(c)) {
                        statuses.add(c);
                        added += 1;
                    }
                }
            }
            fillExamStatus(item, statuses);
            item.duration = duration;
            item.mode = mode;

            String url = pickExamUrl(rowRaw, fallback);
            item.url = url == null ? fallback : url;
            String eid = examIdFrom(rowRaw);
            if (eid.isEmpty() && item.url != null && !item.url.equals(fallback)) eid = examIdFrom(item.url);
            if (eid.isEmpty()) {
                Map<String, String> q = parseQuery(item.url);
                eid = firstNonEmpty(q.get("examid"), q.get("exam_id"));
            }
            item.id = eid.isEmpty()
                    ? stableId("exam", item.courseName, item.title, item.startAt == null ? item.timeText : item.startAt)
                    : "exam-" + eid;
            String key = item.title + "|" + (item.startAt == null ? item.timeText : item.startAt);
            if (!seen.containsKey(key)) seen.put(key, item);
        }
        out.addAll(seen.values());
        return out;
    }

    /**
     * 解析考试列表：先尝试卡片/链接（课程内考试页），再尝试全校考试表。
     * 两种结构都解析不到时返回空列表，由调用方写 warnings。
     */
    public static List<ExamItem> parseExams(String html, String courseName, String fallbackUrl, long nowMs) {
        List<ExamItem> out = new ArrayList<>();
        if (html == null || html.isEmpty()) return out;
        Map<String, ExamItem> seen = new LinkedHashMap<>();
        for (ExamItem item : parseExamCards(html, courseName, fallbackUrl, nowMs)) {
            String key = item.title + "|" + (item.startAt == null ? item.timeText : item.startAt);
            if (!seen.containsKey(key)) seen.put(key, item);
        }
        for (ExamItem item : parseExamTable(html, courseName, fallbackUrl, nowMs)) {
            String key = item.title + "|" + (item.startAt == null ? item.timeText : item.startAt);
            if (!seen.containsKey(key)) seen.put(key, item);
        }
        out.addAll(seen.values());
        return out;
    }

    // ------------------------------------------------------------------ 页面异常检测

    /** 响应是否像登录页（用于登录态失效判断，不依赖具体 URL）。 */
    public static boolean looksLikeLoginPage(String html) {
        if (html == null || html.isEmpty()) return false;
        String lower = html.toLowerCase(Locale.ROOT);
        if (lower.contains("passport2.chaoxing.com/login") || lower.contains("passport2.chaoxing.com/fanyalogin")) {
            return true;
        }
        if (lower.contains("name=\"fanyalogin\"") || lower.contains("id=\"loginbtn\"") || lower.contains("id=\"loginbtn\"")) {
            return true;
        }
        if (lower.contains("<title>") && html.contains("用户登录") && lower.contains("passport2")) {
            return true;
        }
        // 登录表单特征：同时出现账号/密码输入与登录提交按钮文案
        return lower.contains("id=\"phone\"") && lower.contains("id=\"pwd\"");
    }

    /** 响应是否是“没有此页面访问权限/无权限”等签名校验失败页。 */
    public static boolean looksLikePermissionDenied(String html) {
        if (html == null || html.isEmpty()) return false;
        return html.contains("没有此页面访问权限") || html.contains("无访问权限") || html.contains("无权访问")
                || html.contains("没有权限") || html.contains("签名校验失败");
    }

    /** 响应是否像“暂无数据/暂无考试/暂无作业”的空列表页（用于区分空结果与改版失败）。 */
	public static boolean looksLikeEmptyList(String html) {
		if (html == null || html.isEmpty()) return false;
		return html.contains("暂无考试") || html.contains("暂无作业") || html.contains("暂无数据")
			|| html.contains("没有考试") || html.contains("没有作业") || html.contains("暂无记录")
			|| html.contains("暂无内容") || html.contains("暂无考试安排") || html.contains("没有考试安排")
			|| html.contains("未查询到") || html.contains("查询不到") || html.contains("没有查询到")
			|| html.contains("暂无相关") || html.contains("暂无符合条件") || html.contains("无符合条件")
			|| html.contains("没有数据") || html.contains("暂无信息")
			|| html.contains("共0条") || html.contains("共 0 条") || html.contains("0条数据")
			|| html.contains("0 条数据");
	}

	/**
	 * 响应是否像有效的考试列表页（考试表/考试卡片结构，而不是登录页/改版错误页/空白响应）。
	 * 1.5.0 起，若全局考试页明显是有效列表但没有任何条目，按「暂无考试」处理，不再误报
	 * “未从考试接口解析到考试条目”；只有页面不像考试列表、又解析不到条目时才保留 warning。
	 */
	public static boolean looksLikeExamListPage(String html) {
		if (html == null || html.isEmpty()) return false;
		String lower = html.toLowerCase(Locale.ROOT);
		return html.contains("考试名称") || html.contains("考试科目") || html.contains("考试时间")
			|| html.contains("考试状态") || html.contains("考试列表") || html.contains("考试安排")
			|| lower.contains("datatr") || lower.contains("examlist") || lower.contains("exam-list");
	}
}
