import Capacitor
import Foundation
import WidgetKit

@objc(ScheduleWidgetPlugin)
public final class ScheduleWidgetPlugin: CAPPlugin, CAPBridgedPlugin {
    public let identifier = "ScheduleWidgetPlugin"
    public let jsName = "ScheduleWidget"
    public let pluginMethods: [CAPPluginMethod] = [
        CAPPluginMethod(name: "updateSchedule", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "clearSchedule", returnType: CAPPluginReturnPromise)
    ]

    private let appGroupIdentifier = "group.com.classup.app"
    private let payloadKey = "schedulePayload"
    private let fingerprintKey = "scheduleFingerprint"

    @objc public func updateSchedule(_ call: CAPPluginCall) {
        guard let payload = call.getString("payload"),
              payload.utf8.count <= 64 * 1024,
              let data = payload.data(using: .utf8),
              let object = try? JSONSerialization.jsonObject(with: data),
              let dictionary = object as? [String: Any] else {
            call.reject("课表数据无效", "INVALID_PAYLOAD")
            return
        }
        guard let defaults = sharedDefaults() else {
            call.reject("无法访问小组件共享数据，请检查 App Groups 签名权限", "APP_GROUP_UNAVAILABLE")
            return
        }

        let fingerprint = makeFingerprint(from: dictionary)
        let shouldReload = defaults.string(forKey: fingerprintKey) != fingerprint
        defaults.set(payload, forKey: payloadKey)
        defaults.set(fingerprint, forKey: fingerprintKey)
        if shouldReload {
            WidgetCenter.shared.reloadAllTimelines()
        }
        call.resolve()
    }

    @objc public func clearSchedule(_ call: CAPPluginCall) {
        guard let defaults = sharedDefaults() else {
            call.reject("无法访问小组件共享数据，请检查 App Groups 签名权限", "APP_GROUP_UNAVAILABLE")
            return
        }
        defaults.removeObject(forKey: payloadKey)
        defaults.removeObject(forKey: fingerprintKey)
        WidgetCenter.shared.reloadAllTimelines()
        call.resolve()
    }

    private func makeFingerprint(from payload: [String: Any]) -> String {
        let keys = ["name", "room", "time", "group", "startMinutes", "endMinutes"]
        let courses = (payload["todayCourses"] as? [[String: Any]] ?? []).map { course in
            keys.reduce(into: [String: Any]()) { result, key in
                result[key] = course[key]
            }
        }
        let relevant: [String: Any] = [
            "date": payload["date"] ?? "",
            "weekLabel": payload["weekLabel"] ?? "",
            "emptyText": payload["emptyText"] ?? "",
            "todayCourses": courses
        ]
        guard let data = try? JSONSerialization.data(
            withJSONObject: relevant,
            options: [.sortedKeys]
        ) else {
            return UUID().uuidString
        }
        return data.base64EncodedString()
    }

    private func sharedDefaults() -> UserDefaults? {
        guard FileManager.default.containerURL(
            forSecurityApplicationGroupIdentifier: appGroupIdentifier
        ) != nil else {
            return nil
        }
        return UserDefaults(suiteName: appGroupIdentifier)
    }
}
