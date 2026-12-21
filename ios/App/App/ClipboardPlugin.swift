import Capacitor
import UIKit

@objc(ClipboardPlugin)
public final class ClipboardPlugin: CAPPlugin, CAPBridgedPlugin {
    public let identifier = "ClipboardPlugin"
    public let jsName = "Clipboard"
    public let pluginMethods: [CAPPluginMethod] = [
        CAPPluginMethod(name: "copy", returnType: CAPPluginReturnPromise)
    ]

    @objc public func copy(_ call: CAPPluginCall) {
        guard let text = call.getString("text") else {
            call.reject("缺少 text 参数", "INVALID_ARGUMENT")
            return
        }
        DispatchQueue.main.async {
            UIPasteboard.general.string = text
            call.resolve(["copied": true])
        }
    }
}
