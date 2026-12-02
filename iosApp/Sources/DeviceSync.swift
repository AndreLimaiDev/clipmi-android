import AVFoundation
import ComposeApp
import Network
import UIKit

// MARK: Sinkron perangkat: iPhone/iPad sebagai perangkat utama
//
// Server HTTP kecil (Network.framework) untuk pengikut (laptop, HP lain) di jaringan lokal. Setiap POST /clipmi-sync
// diteruskan ke Kotlin (DeviceSyncService.handle). iOS menghentikan aplikasi di latar, jadi server hanya melayani
// selama ClipMI terbuka; bila listener gagal (mis. setelah kembali dari latar), dibuat ulang.

final class SyncServer {
    static let shared = SyncServer()

    private var listener: NWListener?
    private var handler: SyncServerHandler?
    private var port: UInt16 = 47800
    private let queue = DispatchQueue(label: "id.clipmi.sync")

    func start(port: UInt16, handler: SyncServerHandler) -> Bool {
        self.handler = handler
        self.port = port
        if listener != nil { return true }
        guard let nwPort = NWEndpoint.Port(rawValue: port), let created = try? NWListener(using: .tcp, on: nwPort) else { return false }
        created.newConnectionHandler = { [weak self] connection in self?.serve(connection) }
        created.stateUpdateHandler = { [weak self] state in
            guard let self = self else { return }
            if case .failed = state { self.restart() }
        }
        created.start(queue: queue)
        listener = created
        return true
    }

    func stop() {
        handler = nil
        listener?.cancel()
        listener = nil
    }

    private func restart() {
        listener?.cancel()
        listener = nil
        guard let handler = handler else { return }
        queue.asyncAfter(deadline: .now() + 2) { [weak self] in
            guard let self = self, self.listener == nil else { return }
            _ = self.start(port: self.port, handler: handler)
        }
    }

    private func serve(_ connection: NWConnection) {
        connection.start(queue: queue)
        receive(connection, buffer: Data())
    }

    private func receive(_ connection: NWConnection, buffer: Data) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 1 << 20) { [weak self] data, _, isComplete, error in
            guard let self = self else { connection.cancel(); return }
            var buffer = buffer
            if let data = data { buffer.append(data) }
            if let headerEnd = buffer.range(of: Data("\r\n\r\n".utf8)) {
                let head = String(decoding: buffer[buffer.startIndex..<headerEnd.lowerBound], as: UTF8.self)
                let length = head.components(separatedBy: "\r\n")
                    .first { $0.lowercased().hasPrefix("content-length:") }
                    .flatMap { Int($0.dropFirst("content-length:".count).trimmingCharacters(in: .whitespaces)) } ?? 0
                let bodyStart = headerEnd.upperBound
                if buffer.distance(from: bodyStart, to: buffer.endIndex) >= length {
                    guard head.hasPrefix("POST /clipmi-sync") else {
                        self.respond(connection, status: 404, body: "{\"error\":\"Bukan alamat sinkron ClipMI.\"}")
                        return
                    }
                    let end = buffer.index(bodyStart, offsetBy: length)
                    let body = String(decoding: buffer[bodyStart..<end], as: UTF8.self)
                    guard let handler = self.handler else {
                        self.respond(connection, status: 503, body: "{\"error\":\"Perangkat ini bukan perangkat utama sinkron.\"}")
                        return
                    }
                    handler.handle(body: body, reply: SyncReplyBox { [weak self] text in
                        self?.respond(connection, status: 200, body: text)
                    })
                    return
                }
            }
            if error != nil || isComplete || buffer.count > 200_000_000 {
                connection.cancel()
                return
            }
            self.receive(connection, buffer: buffer)
        }
    }

    private func respond(_ connection: NWConnection, status: Int, body: String) {
        let payload = Data(body.utf8)
        let head = "HTTP/1.1 \(status) \(status == 200 ? "OK" : "Error")\r\nContent-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: \(payload.count)\r\nConnection: close\r\n\r\n"
        connection.send(content: Data(head.utf8) + payload, completion: .contentProcessed { _ in connection.cancel() })
    }
}

final class SyncReplyBox: NSObject, SyncReply {
    private let action: (String) -> Void
    private var sent = false

    init(_ action: @escaping (String) -> Void) {
        self.action = action
    }

    func send(body: String) {
        guard !sent else { return }
        sent = true
        action(body)
    }
}

extension IOSMediaEngine {
    func startSyncServer(port: Int32, handler: SyncServerHandler) -> Bool {
        SyncServer.shared.start(port: UInt16(port), handler: handler)
    }

    func stopSyncServer() {
        SyncServer.shared.stop()
    }

    /// Pemindai QR kamera layar penuh (AVFoundation, bawaan iOS).
    func scanQr(listener: ResultListener) {
        let scanner = QrScannerController { text in listener.finished(resultJson: text ?? "") }
        scanner.modalPresentationStyle = .fullScreen
        guard let top = IOSMediaEngine.topController() else {
            listener.finished(resultJson: "")
            return
        }
        top.present(scanner, animated: true)
    }
}

// MARK: Pemindai QR

final class QrScannerController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    private let session = AVCaptureSession()
    private let done: (String?) -> Void
    private var finished = false
    private var preview: AVCaptureVideoPreviewLayer?
    private let message = UILabel()

    init(done: @escaping (String?) -> Void) {
        self.done = done
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) { nil }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black

        message.text = "Arahkan kamera ke QR di layar laptop/HP lain"
        message.textColor = .white
        message.font = .preferredFont(forTextStyle: .headline)
        message.numberOfLines = 0
        message.textAlignment = .center
        message.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(message)

        let frame = UIView()
        frame.layer.borderColor = UIColor.white.cgColor
        frame.layer.borderWidth = 3
        frame.layer.cornerRadius = 24
        frame.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(frame)

        var config = UIButton.Configuration.filled()
        config.title = "Tutup"
        config.baseBackgroundColor = UIColor(white: 1, alpha: 0.18)
        config.baseForegroundColor = .white
        config.cornerStyle = .large
        let close = UIButton(configuration: config, primaryAction: UIAction { [weak self] _ in self?.finish(nil) })
        close.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(close)

        NSLayoutConstraint.activate([
            message.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 24),
            message.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 24),
            message.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -24),
            frame.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            frame.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            frame.widthAnchor.constraint(equalToConstant: 260),
            frame.heightAnchor.constraint(equalToConstant: 260),
            close.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor, constant: -24),
            close.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 24),
            close.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -24),
            close.heightAnchor.constraint(equalToConstant: 50),
        ])

        AVCaptureDevice.requestAccess(for: .video) { granted in
            DispatchQueue.main.async {
                if granted { self.startCamera() } else { self.showDenied() }
            }
        }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        preview?.frame = view.bounds
    }

    private func startCamera() {
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device),
              session.canAddInput(input) else {
            showDenied()
            return
        }
        session.addInput(input)
        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else {
            showDenied()
            return
        }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr]
        let layer = AVCaptureVideoPreviewLayer(session: session)
        layer.videoGravity = .resizeAspectFill
        layer.frame = view.bounds
        view.layer.insertSublayer(layer, at: 0)
        preview = layer
        DispatchQueue.global(qos: .userInitiated).async { self.session.startRunning() }
    }

    private func showDenied() {
        message.text = "Kamera tidak bisa dipakai. Izinkan Kamera untuk ClipMI di Pengaturan iPhone, atau pakai alamat dan kode."
    }

    func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject], from connection: AVCaptureConnection) {
        guard let text = (metadataObjects.first as? AVMetadataMachineReadableCodeObject)?.stringValue else { return }
        UINotificationFeedbackGenerator().notificationOccurred(.success)
        finish(text)
    }

    private func finish(_ text: String?) {
        guard !finished else { return }
        finished = true
        DispatchQueue.global(qos: .userInitiated).async { self.session.stopRunning() }
        dismiss(animated: true) { self.done(text) }
    }
}
