import SwiftUI
import Capacitor

private final class ClassUpBridgeViewController: CAPBridgeViewController {
    override func capacitorDidLoad() {
        super.capacitorDidLoad()
        bridge?.registerPluginInstance(JwxtImportPlugin())
        bridge?.registerPluginInstance(ChaoxingPlugin())
        bridge?.registerPluginInstance(ShareTimetablePlugin())
        bridge?.registerPluginInstance(QrScanPlugin())
        bridge?.registerPluginInstance(ClipboardPlugin())
        bridge?.registerPluginInstance(OpenExternalPlugin())
        bridge?.registerPluginInstance(ScheduleWidgetPlugin())
    }
}

public struct CapacitorView: UIViewControllerRepresentable {
    public func makeUIViewController(context: Context) -> CAPBridgeViewController {
        ClassUpBridgeViewController()
    }

    public func updateUIViewController(_ vc: CAPBridgeViewController, context: Context) {}
}
