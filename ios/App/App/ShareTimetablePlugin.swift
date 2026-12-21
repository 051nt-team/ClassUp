import Capacitor
import Foundation
import ImageIO
import LinkPresentation
import UniformTypeIdentifiers
import UIKit

private final class ShareTextItem: NSObject, UIActivityItemSource {
    private let text: String
    private let title: String

    init(text: String, title: String) {
        self.text = text
        self.title = title
    }

    func activityViewControllerPlaceholderItem(_ activityViewController: UIActivityViewController) -> Any {
        text
    }

    func activityViewController(
        _ activityViewController: UIActivityViewController,
        itemForActivityType activityType: UIActivity.ActivityType?
    ) -> Any? {
        text
    }

    func activityViewController(
        _ activityViewController: UIActivityViewController,
        subjectForActivityType activityType: UIActivity.ActivityType?
    ) -> String {
        title
    }

    func activityViewControllerLinkMetadata(
        _ activityViewController: UIActivityViewController
    ) -> LPLinkMetadata? {
        let metadata = LPLinkMetadata()
        metadata.title = title
        return metadata
    }
}

private final class ShareFileItem: NSObject, UIActivityItemSource {
    private let fileURL: URL
    private let title: String

    init(fileURL: URL, title: String) {
        self.fileURL = fileURL
        self.title = title
    }

    func activityViewControllerPlaceholderItem(_ activityViewController: UIActivityViewController) -> Any {
        fileURL
    }

    func activityViewController(
        _ activityViewController: UIActivityViewController,
        itemForActivityType activityType: UIActivity.ActivityType?
    ) -> Any? {
        fileURL
    }

    func activityViewController(
        _ activityViewController: UIActivityViewController,
        subjectForActivityType activityType: UIActivity.ActivityType?
    ) -> String {
        title
    }

    func activityViewControllerLinkMetadata(
        _ activityViewController: UIActivityViewController
    ) -> LPLinkMetadata? {
        let metadata = LPLinkMetadata()
        metadata.title = title
        return metadata
    }
}

@objc(ShareTimetablePlugin)
public final class ShareTimetablePlugin: CAPPlugin, CAPBridgedPlugin {
    public let identifier = "ShareTimetablePlugin"
    public let jsName = "ShareTimetable"
    public let pluginMethods: [CAPPluginMethod] = [
        CAPPluginMethod(name: "shareText", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "shareImage", returnType: CAPPluginReturnPromise)
    ]

    private static let maxTextLength = 100_000
    private static let maxImageBytes = 5 * 1024 * 1024
    private static let maxImageDataCharacters = 8 * 1024 * 1024
    private static let maxImageDimension = 8192
    private static let maxTitleLength = 80
    private static let maxFileNameLength = 80
    private static let defaultImageName = "classup-timetable.png"

    @objc public func shareText(_ call: CAPPluginCall) {
        guard let text = call.getString("text"), !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            call.reject("分享内容为空", "INVALID_ARGUMENT")
            return
        }
        guard text.count <= Self.maxTextLength else {
            call.reject("分享内容过长，请减少课程后重试", "INVALID_ARGUMENT")
            return
        }
        let title = Self.normalizedTitle(call.getString("title"), fallback: "分享课表")
        Task { @MainActor in
            guard let presenter = self.topViewController() else {
                call.reject("当前页面已关闭，无法打开系统分享", "NO_ACTIVITY")
                return
            }
            let item = ShareTextItem(text: text, title: title)
            let controller = UIActivityViewController(activityItems: [item], applicationActivities: nil)
            self.configurePopover(controller, presenter: presenter)
            presenter.present(controller, animated: true) {
                call.resolve()
            }
        }
    }

    @objc public func shareImage(_ call: CAPPluginCall) {
        let dataURL = call.getString("imageDataUrl")?.trimmingCharacters(in: .whitespacesAndNewlines)
        let base64 = call.getString("base64")?.trimmingCharacters(in: .whitespacesAndNewlines)
        guard (dataURL?.count ?? 0) <= Self.maxImageDataCharacters + 64,
              (base64?.count ?? 0) <= Self.maxImageDataCharacters + 64
        else {
            call.reject("图片数据过大，无法分享", "INVALID_ARGUMENT")
            return
        }
        do {
            let bytes = try Self.decodePNG(dataURL: dataURL, base64: base64)
            try Self.validatePNG(bytes)
            let fileName = Self.sanitizedFileName(call.getString("fileName"))
            let title = Self.normalizedTitle(call.getString("title"), fallback: "分享课表二维码")
            let directory = FileManager.default.temporaryDirectory
                .appendingPathComponent("classup-share-\(UUID().uuidString)", isDirectory: true)
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            let fileURL = directory.appendingPathComponent(fileName, isDirectory: false)
            try bytes.write(to: fileURL, options: .atomic)

            Task { @MainActor in
                guard let presenter = self.topViewController() else {
                    try? FileManager.default.removeItem(at: directory)
                    call.reject("当前页面已关闭，无法打开系统分享", "NO_ACTIVITY")
                    return
                }
                let item = ShareFileItem(fileURL: fileURL, title: title)
                let controller = UIActivityViewController(activityItems: [item], applicationActivities: nil)
                self.configurePopover(controller, presenter: presenter)
                controller.completionWithItemsHandler = { _, _, _, _ in
                    try? FileManager.default.removeItem(at: directory)
                }
                presenter.present(controller, animated: true) {
                    call.resolve(["fileName": fileName])
                }
            }
        } catch let failure as ShareImageFailure {
            call.reject(failure.message, failure.code)
        } catch {
            call.reject("保存分享图片失败，请重试", "IMAGE_WRITE_FAILED")
        }
    }

    @MainActor
    private func topViewController() -> UIViewController? {
        var current = bridge?.viewController
        while let presented = current?.presentedViewController {
            current = presented
        }
        return current
    }

    @MainActor
    private func configurePopover(_ controller: UIActivityViewController, presenter: UIViewController) {
        guard let popover = controller.popoverPresentationController else { return }
        popover.sourceView = presenter.view
        popover.sourceRect = CGRect(
            x: presenter.view.bounds.midX,
            y: presenter.view.bounds.midY,
            width: 0,
            height: 0
        )
        popover.permittedArrowDirections = []
    }

    private static func normalizedTitle(_ raw: String?, fallback: String) -> String {
        let title = raw?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !title.isEmpty else { return fallback }
        return String(title.prefix(maxTitleLength))
    }

    private static func sanitizedFileName(_ raw: String?) -> String {
        var name = raw?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if let slash = name.lastIndex(where: { $0 == "/" || $0 == "\\" }) {
            name = String(name[name.index(after: slash)...])
        }
        name = String(name.map { character -> String in
            character.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains)
                || "\\/:*?\"<>|".contains(character) ? "_" : String(character)
        }.joined().prefix(maxFileNameLength))
        while name.hasPrefix(".") { name.removeFirst() }
        guard !name.isEmpty else { return defaultImageName }
        if !name.lowercased().hasSuffix(".png") { name += ".png" }
        return name
    }

    private static func decodePNG(dataURL: String?, base64: String?) throws -> Data {
        let encoded: String
        if let dataURL, !dataURL.isEmpty {
            encoded = try payload(from: dataURL)
        } else if let base64, !base64.isEmpty {
            encoded = base64.lowercased().hasPrefix("data:")
                ? try payload(from: base64)
                : base64
        } else {
            throw ShareImageFailure("INVALID_ARGUMENT", "缺少图片数据")
        }
        guard encoded.count <= maxImageDataCharacters,
              let data = Data(base64Encoded: encoded, options: .ignoreUnknownCharacters)
        else {
            throw ShareImageFailure("INVALID_ARGUMENT", "图片数据格式无效")
        }
        return data
    }

    private static func payload(from dataURL: String) throws -> String {
        guard dataURL.lowercased().hasPrefix("data:"),
              let comma = dataURL.firstIndex(of: ","),
              dataURL.distance(from: dataURL.startIndex, to: comma) >= 5
        else {
            throw ShareImageFailure("INVALID_ARGUMENT", "图片数据格式无效")
        }
        let metadata = dataURL[dataURL.index(dataURL.startIndex, offsetBy: 5)..<comma]
            .split(separator: ";")
        guard metadata.first?.lowercased() == "image/png" else {
            throw ShareImageFailure("INVALID_ARGUMENT", "仅支持 PNG 图片")
        }
        guard metadata.dropFirst().contains(where: { $0.lowercased() == "base64" }) else {
            throw ShareImageFailure("INVALID_ARGUMENT", "图片数据格式无效")
        }
        let value = String(dataURL[dataURL.index(after: comma)...])
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty else {
            throw ShareImageFailure("INVALID_ARGUMENT", "图片数据为空")
        }
        return value
    }

    private static func validatePNG(_ data: Data) throws {
        let signature: [UInt8] = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]
        guard !data.isEmpty else {
            throw ShareImageFailure("INVALID_ARGUMENT", "图片数据为空")
        }
        guard data.count <= maxImageBytes else {
            throw ShareImageFailure("INVALID_ARGUMENT", "图片数据过大，无法分享")
        }
        guard data.starts(with: signature),
              let source = CGImageSourceCreateWithData(data as CFData, nil),
              CGImageSourceGetType(source) as String? == UTType.png.identifier,
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = properties[kCGImagePropertyPixelWidth] as? Int,
              let height = properties[kCGImagePropertyPixelHeight] as? Int,
              width > 0, height > 0
        else {
            throw ShareImageFailure("INVALID_ARGUMENT", "图片数据不是有效的 PNG")
        }
        guard width <= maxImageDimension, height <= maxImageDimension else {
            throw ShareImageFailure("INVALID_ARGUMENT", "图片尺寸过大，无法分享")
        }
    }
}

private struct ShareImageFailure: Error {
    let code: String
    let message: String

    init(_ code: String, _ message: String) {
        self.code = code
        self.message = message
    }
}
