import AVFoundation
import Capacitor
import Foundation
import UIKit

private struct QrScanFailure: Error {
    let code: String
    let message: String

    init(_ code: String, _ message: String) {
        self.code = code
        self.message = message
    }
}

private final class QrScannerViewController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    private let prompt: String
    private let completion: (Result<String?, QrScanFailure>) -> Void
    private let session = AVCaptureSession()
    private let sessionQueue = DispatchQueue(label: "com.classup.qr-scan.session")
    private let frameView = UIView()
    private let promptLabel = UILabel()
    private var previewLayer: AVCaptureVideoPreviewLayer?
    private var finished = false

    init(prompt: String, completion: @escaping (Result<String?, QrScanFailure>) -> Void) {
        self.prompt = prompt
        self.completion = completion
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .fullScreen
    }

    required init?(coder: NSCoder) {
        nil
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        configureOverlay()
        configureCamera()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
    }

    private func configureOverlay() {
        let closeButton = UIButton(type: .system)
        closeButton.setTitle("关闭", for: .normal)
        closeButton.setTitleColor(.white, for: .normal)
        closeButton.titleLabel?.font = .systemFont(ofSize: 17, weight: .semibold)
        closeButton.addTarget(self, action: #selector(closeScanner), for: .touchUpInside)
        closeButton.translatesAutoresizingMaskIntoConstraints = false

        promptLabel.text = prompt
        promptLabel.textColor = .white
        promptLabel.font = .systemFont(ofSize: 16, weight: .medium)
        promptLabel.textAlignment = .center
        promptLabel.numberOfLines = 0
        promptLabel.translatesAutoresizingMaskIntoConstraints = false

        frameView.layer.borderColor = UIColor.white.withAlphaComponent(0.9).cgColor
        frameView.layer.borderWidth = 2
        frameView.layer.cornerRadius = 18
        frameView.translatesAutoresizingMaskIntoConstraints = false

        view.addSubview(closeButton)
        view.addSubview(promptLabel)
        view.addSubview(frameView)
        NSLayoutConstraint.activate([
            closeButton.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 12),
            closeButton.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor, constant: -20),
            closeButton.heightAnchor.constraint(greaterThanOrEqualToConstant: 44),
            promptLabel.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            promptLabel.bottomAnchor.constraint(equalTo: frameView.topAnchor, constant: -28),
            promptLabel.leadingAnchor.constraint(greaterThanOrEqualTo: view.leadingAnchor, constant: 28),
            promptLabel.trailingAnchor.constraint(lessThanOrEqualTo: view.trailingAnchor, constant: -28),
            frameView.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            frameView.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            frameView.widthAnchor.constraint(equalTo: view.widthAnchor, multiplier: 0.72),
            frameView.heightAnchor.constraint(equalTo: frameView.widthAnchor)
        ])
    }

    private func configureCamera() {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            guard let camera = AVCaptureDevice.default(for: .video) else {
                self.fail(QrScanFailure("CAMERA_UNAVAILABLE", "未找到可用的相机"))
                return
            }
            self.session.beginConfiguration()
            do {
                let input = try AVCaptureDeviceInput(device: camera)
                let output = AVCaptureMetadataOutput()
                guard self.session.canAddInput(input) else {
                    self.session.commitConfiguration()
                    self.fail(QrScanFailure("SCAN_START_FAILED", "无法启动相机，请稍后重试"))
                    return
                }
                self.session.addInput(input)
                guard self.session.canAddOutput(output) else {
                    self.session.commitConfiguration()
                    self.fail(QrScanFailure("SCAN_START_FAILED", "无法启动二维码识别，请稍后重试"))
                    return
                }
                self.session.addOutput(output)
                output.setMetadataObjectsDelegate(self, queue: self.sessionQueue)
                guard output.availableMetadataObjectTypes.contains(.qr) else {
                    self.session.commitConfiguration()
                    self.fail(QrScanFailure("SCAN_START_FAILED", "当前设备不支持二维码识别"))
                    return
                }
                output.metadataObjectTypes = [.qr]
                self.session.commitConfiguration()
                self.session.startRunning()
                DispatchQueue.main.async { [weak self] in
                    guard let self, !self.finished else { return }
                    let layer = AVCaptureVideoPreviewLayer(session: self.session)
                    layer.videoGravity = .resizeAspectFill
                    layer.frame = self.view.bounds
                    self.view.layer.insertSublayer(layer, at: 0)
                    self.previewLayer = layer
                }
            } catch {
                self.session.commitConfiguration()
                self.fail(QrScanFailure("SCAN_START_FAILED", "无法启动相机，请检查设备后重试"))
            }
        }
    }

    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        guard let value = metadataObjects
            .compactMap({ $0 as? AVMetadataMachineReadableCodeObject })
            .first(where: { $0.type == .qr })?
            .stringValue?
            .trimmingCharacters(in: .whitespacesAndNewlines),
              !value.isEmpty
        else { return }
        DispatchQueue.main.async { [weak self] in
            self?.finish(.success(value))
        }
    }

    @objc private func closeScanner() {
        finish(.success(nil))
    }

    private func fail(_ error: QrScanFailure) {
        DispatchQueue.main.async { [weak self] in
            self?.finish(.failure(error))
        }
    }

    private func finish(_ result: Result<String?, QrScanFailure>) {
        guard !finished else { return }
        finished = true
        sessionQueue.async { [session] in
            if session.isRunning { session.stopRunning() }
        }
        dismiss(animated: true) { [completion] in
            completion(result)
        }
    }
}

@objc(QrScanPlugin)
public final class QrScanPlugin: CAPPlugin, CAPBridgedPlugin {
    public let identifier = "QrScanPlugin"
    public let jsName = "QrScan"
    public let pluginMethods: [CAPPluginMethod] = [
        CAPPluginMethod(name: "scan", returnType: CAPPluginReturnPromise)
    ]

    private let stateLock = NSLock()
    private var scanning = false

    @objc public func scan(_ call: CAPPluginCall) {
        guard beginScan() else {
            call.reject("正在扫描中，请先完成当前扫码", "SCAN_IN_PROGRESS")
            return
        }
        let rawPrompt = call.getString("prompt")?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let prompt = rawPrompt.isEmpty
            ? "将课表二维码放入取景框内，即可自动扫描"
            : String(rawPrompt.prefix(100))

        Task { @MainActor in
            let authorization = AVCaptureDevice.authorizationStatus(for: .video)
            let authorized: Bool
            switch authorization {
            case .authorized:
                authorized = true
            case .notDetermined:
                authorized = await AVCaptureDevice.requestAccess(for: .video)
            case .denied, .restricted:
                authorized = false
            @unknown default:
                authorized = false
            }
            guard authorized else {
                self.endScan()
                call.reject(
                    "未授予相机权限，无法扫描二维码，请在系统设置中允许 ClassUp 使用相机",
                    "CAMERA_PERMISSION_DENIED"
                )
                return
            }
            guard let presenter = self.topViewController() else {
                self.endScan()
                call.reject("当前页面已关闭，无法打开扫码", "NO_ACTIVITY")
                return
            }
            let scanner = QrScannerViewController(prompt: prompt) { [weak self] result in
                self?.endScan()
                switch result {
                case .success(let text):
                    if let text {
                        call.resolve(["text": text])
                    } else {
                        call.resolve(["cancelled": true])
                    }
                case .failure(let failure):
                    call.reject(failure.message, failure.code)
                }
            }
            presenter.present(scanner, animated: true)
        }
    }

    private func beginScan() -> Bool {
        stateLock.lock()
        defer { stateLock.unlock() }
        guard !scanning else { return false }
        scanning = true
        return true
    }

    private func endScan() {
        stateLock.lock()
        scanning = false
        stateLock.unlock()
    }

    @MainActor
    private func topViewController() -> UIViewController? {
        var current = bridge?.viewController
        while let presented = current?.presentedViewController {
            current = presented
        }
        return current
    }
}
