#if os(iOS)
@preconcurrency import AVFoundation
import SwiftUI

struct ContactScanner: UIViewControllerRepresentable {
    let finish: (String?) -> Void

    func makeUIViewController(context: Context) -> ScannerController {
        let controller = ScannerController()
        controller.finish = finish
        return controller
    }

    func updateUIViewController(_ controller: ScannerController, context: Context) {}

    static func dismantleUIViewController(_ controller: ScannerController, coordinator: ()) {
        controller.stop()
    }
}

final class ScannerController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    var finish: ((String?) -> Void)?
    private let session = AVCaptureSession()
    private let queue = DispatchQueue(label: "org.trailmesh.contact-camera")
    private lazy var preview = AVCaptureVideoPreviewLayer(session: session)

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        preview.videoGravity = .resizeAspectFill
        view.layer.addSublayer(preview)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        preview.frame = view.bounds
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        guard session.inputs.isEmpty else { return }
        let output = AVCaptureMetadataOutput()
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device),
              session.canAddInput(input) else { return complete(nil) }
        session.addInput(input)
        guard session.canAddOutput(output) else { return complete(nil) }
        session.addOutput(output)
        guard output.availableMetadataObjectTypes.contains(.qr) else { return complete(nil) }
        output.metadataObjectTypes = [.qr]
        output.setMetadataObjectsDelegate(self, queue: .main)
        queue.async { [session] in session.startRunning() }
    }

    nonisolated func metadataOutput(_ output: AVCaptureMetadataOutput,
                                    didOutput metadataObjects: [AVMetadataObject],
                                    from connection: AVCaptureConnection) {
        guard let code = metadataObjects.first as? AVMetadataMachineReadableCodeObject else { return }
        let value = code.stringValue ?? ""
        Task { @MainActor [weak self] in self?.complete(value) }
    }

    private func complete(_ value: String?) {
        guard let finish else { return }
        stop()
        finish(value)
    }

    func stop() {
        finish = nil
        queue.async { [session] in session.stopRunning() }
    }
}
#endif
