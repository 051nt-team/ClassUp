import SwiftUI
import WidgetKit

private enum SharedSchedule {
    static let appGroupIdentifier = "group.com.classup.app"
    static let payloadKey = "schedulePayload"
}

private struct ScheduleWidgetCourse: Identifiable {
    let id: Int
    let group: String
    let name: String
    let meta: String
}

private struct ScheduleWidgetEntry: TimelineEntry {
    let date: Date
    let dateTitle: String
    let weekLabel: String
    let remainingText: String
    let progressText: String
    let progress: Double
    let totalCount: Int
    let rows: [ScheduleWidgetCourse]
    let emptyText: String

    static func placeholder(at date: Date) -> ScheduleWidgetEntry {
        ScheduleWidgetEntry(
            date: date,
            dateTitle: "今日课程",
            weekLabel: "ClassUp",
            remainingText: "今日剩余 2 节",
            progressText: "已上 1/3 · 35%",
            progress: 0.35,
            totalCount: 3,
            rows: [
                ScheduleWidgetCourse(id: 0, group: "上午", name: "课程名称", meta: "未开始 · 08:00–09:45 · 教室待定")
            ],
            emptyText: ""
        )
    }
}

private struct ScheduleWidgetProvider: TimelineProvider {
    func placeholder(in context: Context) -> ScheduleWidgetEntry {
        .placeholder(at: Date())
    }

    func getSnapshot(in context: Context, completion: @escaping (ScheduleWidgetEntry) -> Void) {
        completion(makeEntry(at: Date()).entry)
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<ScheduleWidgetEntry>) -> Void) {
        let result = makeEntry(at: Date())
        completion(Timeline(entries: [result.entry], policy: .after(result.nextRefresh)))
    }

    private func makeEntry(at now: Date) -> (entry: ScheduleWidgetEntry, nextRefresh: Date) {
        let defaults = UserDefaults(suiteName: SharedSchedule.appGroupIdentifier)
        let payload = defaults?.string(forKey: SharedSchedule.payloadKey)
        let currentMinutes = Double(Calendar.current.component(.hour, from: now) * 60
            + Calendar.current.component(.minute, from: now))
        let today = Self.isoDate(now)
        let dictionary = Self.dictionary(from: payload)
        let dateMatches = dictionary?["date"] as? String == today
        let weekLabel = dictionary?["weekLabel"] as? String ?? "待设置校历"
        let dateTitle = Self.dateTitle(from: dateMatches ? dictionary : nil, now: now)

        guard dateMatches, let dictionary else {
            return (
                ScheduleWidgetEntry(
                    date: now,
                    dateTitle: dateTitle,
                    weekLabel: "待更新",
                    remainingText: "今日课程待更新",
                    progressText: "待更新",
                    progress: 0,
                    totalCount: 0,
                    rows: [],
                    emptyText: "打开 ClassUp 更新今日课程"
                ),
                nextRefresh(after: now, courses: [])
            )
        }

        let courses = Self.courses(from: dictionary)
        let totalMinutes = courses.reduce(0) { $0 + max(0, $1.endMinutes - $1.startMinutes) }
        let elapsedMinutes = courses.reduce(0.0) { partial, course in
            let duration = Double(max(0, course.endMinutes - course.startMinutes))
            return partial + min(duration, max(0, currentMinutes - Double(course.startMinutes)))
        }
        let progress = totalMinutes > 0
            ? min(1, max(0, elapsedMinutes / Double(totalMinutes)))
            : 0
        let remainingCourses = courses.filter { currentMinutes < Double($0.endMinutes) }
        let rows = remainingCourses.enumerated().map { index, course in
            let status = currentMinutes >= Double(course.startMinutes) ? "进行中" : "未开始"
            let time = course.time.isEmpty
                ? "\(Self.clock(course.startMinutes))–\(Self.clock(course.endMinutes))"
                : course.time
            let meta = "\(status) · \(time) · \(course.room.isEmpty ? "教室待定" : course.room)"
            return ScheduleWidgetCourse(
                id: index,
                group: course.group.isEmpty ? "课程" : course.group,
                name: course.name.isEmpty ? "未命名课程" : course.name,
                meta: meta
            )
        }
        let totalCount = courses.count
        let emptyText: String
        if totalCount == 0 {
            emptyText = (dictionary["emptyText"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "今天没有课"
        } else if remainingCourses.isEmpty {
            emptyText = "今天的课已全部上完"
        } else {
            emptyText = ""
        }
        let entry = ScheduleWidgetEntry(
            date: now,
            dateTitle: dateTitle,
            weekLabel: weekLabel,
            remainingText: "今日剩余 \(remainingCourses.count) 节",
            progressText: "已上 \(totalCount - remainingCourses.count)/\(totalCount) · \(Int((progress * 100).rounded()))%",
            progress: progress,
            totalCount: totalCount,
            rows: rows,
            emptyText: emptyText
        )
        return (entry, nextRefresh(after: now, courses: courses))
    }

    private func nextRefresh(after now: Date, courses: [RawCourse]) -> Date {
        let calendar = Calendar.current
        var candidates = [now.addingTimeInterval(6 * 60 * 60)]
        if let midnight = calendar.nextDate(
            after: now,
            matching: DateComponents(hour: 0, minute: 1),
            matchingPolicy: .nextTime
        ) {
            candidates.append(midnight)
        }
        let startOfDay = calendar.startOfDay(for: now)
        for course in courses {
            for minutes in [course.startMinutes, course.endMinutes] {
                let boundary = startOfDay.addingTimeInterval(Double(minutes * 60 + 30))
                if boundary > now {
                    candidates.append(boundary)
                }
            }
        }
        return candidates.filter { $0 > now }.min() ?? now.addingTimeInterval(60 * 60)
    }

    private static func dictionary(from payload: String?) -> [String: Any]? {
        guard let payload, let data = payload.data(using: .utf8),
              let value = try? JSONSerialization.jsonObject(with: data) else {
            return nil
        }
        return value as? [String: Any]
    }

    private static func courses(from payload: [String: Any]) -> [RawCourse] {
        (payload["todayCourses"] as? [[String: Any]] ?? []).compactMap { item in
            guard let start = (item["startMinutes"] as? NSNumber)?.intValue,
                  let end = (item["endMinutes"] as? NSNumber)?.intValue,
                  start >= 0, end <= 24 * 60, end > start else {
                return nil
            }
            return RawCourse(
                name: item["name"] as? String ?? "",
                room: item["room"] as? String ?? "",
                time: item["time"] as? String ?? "",
                group: item["group"] as? String ?? "",
                startMinutes: start,
                endMinutes: end
            )
        }
    }

    private static func dateTitle(from payload: [String: Any]?, now: Date) -> String {
        let weekday = payload?["weekday"] as? String ?? weekdayName(now)
        let dateLabel = payload?["dateLabel"] as? String ?? monthDay(now)
        return "\(weekday) · \(dateLabel)"
    }

    private static func isoDate(_ date: Date) -> String {
        let components = Calendar.current.dateComponents([.year, .month, .day], from: date)
        return String(
            format: "%04d-%02d-%02d",
            components.year ?? 0,
            components.month ?? 0,
            components.day ?? 0
        )
    }

    private static func monthDay(_ date: Date) -> String {
        let components = Calendar.current.dateComponents([.month, .day], from: date)
        return String(format: "%02d/%02d", components.month ?? 0, components.day ?? 0)
    }

    private static func weekdayName(_ date: Date) -> String {
        let names = ["周日", "周一", "周二", "周三", "周四", "周五", "周六"]
        let weekday = Calendar.current.component(.weekday, from: date)
        return names.indices.contains(weekday - 1) ? names[weekday - 1] : ""
    }

    private static func clock(_ minutes: Int) -> String {
        String(format: "%02d:%02d", minutes / 60, minutes % 60)
    }

    private struct RawCourse {
        let name: String
        let room: String
        let time: String
        let group: String
        let startMinutes: Int
        let endMinutes: Int
    }
}

private struct ScheduleWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: ScheduleWidgetEntry

    var body: some View {
        if #available(iOSApplicationExtension 17.0, *) {
            content.containerBackground(.background, for: .widget)
        } else {
            content.background(Color(.systemBackground))
        }
    }

    private var content: some View {
        VStack(alignment: .leading, spacing: 7) {
            HStack(alignment: .firstTextBaseline) {
                Text(entry.dateTitle)
                    .font(.caption.weight(.semibold))
                    .lineLimit(1)
                Spacer(minLength: 4)
                Text(entry.weekLabel)
                    .font(.caption2)
                    .lineLimit(1)
            }
            Text(entry.remainingText)
                .font(.caption2)
                .foregroundStyle(.secondary)
            if entry.rows.isEmpty {
                Spacer(minLength: 0)
                Text(entry.emptyText)
                    .font(.subheadline.weight(.medium))
                    .multilineTextAlignment(.leading)
                Spacer(minLength: 0)
            } else {
                ForEach(entry.rows.prefix(family == .systemSmall ? 1 : 2)) { course in
                    VStack(alignment: .leading, spacing: 2) {
                        Text("\(course.group) · \(course.name)")
                            .font(.caption.weight(.medium))
                            .lineLimit(1)
                        Text(course.meta)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 0)
            }
            if entry.totalCount > 0 {
                ProgressView(value: entry.progress)
                Text(entry.progressText)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .padding(12)
    }
}

@main
struct ClassUpScheduleWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "ClassUpScheduleWidget", provider: ScheduleWidgetProvider()) { entry in
            ScheduleWidgetView(entry: entry)
        }
        .configurationDisplayName("ClassUp 今日课程")
        .description("查看今天的课程安排与进度")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}
