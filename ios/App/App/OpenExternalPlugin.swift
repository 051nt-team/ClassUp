import Capacitor
import Foundation
import UIKit

private struct OpenExternalFailure: Error {
    let code: String
    let message: String

    init(_ code: String, _ message: String) {
        self.code = code
        self.message = message
    }
}

@objc(OpenExternalPlugin)
public final class OpenExternalPlugin: CAPPlugin, CAPBridgedPlugin {
    public let identifier = "OpenExternalPlugin"
    public let jsName = "OpenExternal"
    public let pluginMethods: [CAPPluginMethod] = [
        CAPPluginMethod(name: "openUrl", returnType: CAPPluginReturnPromise)
    ]

    @objc public func openUrl(_ call: CAPPluginCall) {
        guard let rawURL = call.getString("url") else {
            call.reject("不支持的链接地址", "INVALID_URL")
            return
        }
        do {
            let url = try Self.validatedURL(rawURL)
            Task { @MainActor in
                guard UIApplication.shared.applicationState == .active else {
                    call.reject("当前无法打开链接", "NO_ACTIVITY")
                    return
                }
                UIApplication.shared.open(url, options: [:]) { opened in
                    if opened {
                        call.resolve()
                    } else {
                        let isMail = url.scheme?.lowercased() == "mailto"
                        call.reject(
                            isMail ? "没有找到可用的邮件应用" : "没有找到可打开链接的应用",
                            "NO_HANDLER"
                        )
                    }
                }
            }
        } catch let failure as OpenExternalFailure {
            call.reject(failure.message, failure.code)
        } catch {
            call.reject("无法打开链接", "OPEN_FAILED")
        }
    }

    private static func validatedURL(_ raw: String) throws -> URL {
        let value = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty,
              !value.unicodeScalars.contains(where: CharacterSet.whitespacesAndNewlines.contains),
              !value.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains),
              let components = URLComponents(string: value),
              let scheme = components.scheme?.lowercased(),
              let url = components.url
        else {
            throw OpenExternalFailure("INVALID_URL", "不支持的链接地址")
        }
        switch scheme {
        case "http", "https":
            guard let host = components.host, !host.trimmingCharacters(in: .whitespaces).isEmpty,
                  components.user == nil, components.password == nil
            else {
                throw OpenExternalFailure("INVALID_URL", "不支持的链接地址")
            }
        case "mailto":
            guard !components.path.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                throw OpenExternalFailure("INVALID_URL", "不支持的邮件地址")
            }
        default:
            throw OpenExternalFailure("UNSUPPORTED_SCHEME", "不支持的链接地址")
        }
        return url
    }
}
