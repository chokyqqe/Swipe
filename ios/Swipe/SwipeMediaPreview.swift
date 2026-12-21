import AVFoundation
import Photos
import SwiftUI
import UIKit

func swipeClock(_ time: TimeInterval) -> String {
    guard time.isFinite, time >= 0 else { return "—:—" }
    let sec = Int(min(time, 359_999))
    let tail = String(format: "%02d", sec % 60)
    if sec >= 3600 { return "\(sec / 3600):\(String(format: "%02d", (sec / 60) % 60)):\(tail)" }
    return "\(sec / 60):\(tail)"
}

@MainActor
struct SwipeMediaPreview: View {
    let selection: SwipePreviewSelection
    let photos: SwipePhotoService
    let dismiss: () -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @Environment(\.scenePhase) private var scenePhase
    @StateObject private var playback = SwipePreviewPlayback()
    @State private var image: UIImage?
    @State private var failed = false
    @State private var opened = false
    @State private var closing = false
    @State private var drag: CGFloat = 0
    @State private var zoomed = false
    @State private var resetSerial = 0
    @State private var seekDraft: Double?
    @State private var seeking = false
    private var asset: SwipeAsset { selection.asset }

    var body: some View {
        GeometryReader { geometry in
            let target = safeTarget(for: geometry.size)
            let source = safeOrigin(target, frameSize: geometry.size)
            let reference = opened || reduceMotion || voiceOver ? target : source
            let offset = min(drag * 0.40, 64)
            ZStack(alignment: .topLeading) {
                Color.black.opacity(opened ? (0.81 - Double(min(drag / 420, 0.29))) : 0)
                    .ignoresSafeArea()
                    .contentShape(Rectangle())
                    .onTapGesture(perform: close)
                    .accessibilityHidden(true)
                panel
                    .frame(width: target.width, height: target.height)
                    .scaleEffect(x: reference.width / target.width, y: reference.height / target.height)
                    .position(x: reference.midX, y: reference.midY + (opened ? offset : 0))
                    .accessibilityAction(.escape, close)
            }
            .onAppear {
                withAnimation(reduceMotion || voiceOver ? nil : .easeOut(duration: 0.24)) { opened = true }
            }
            .task(id: "\(asset.id):\(scenePhase)") {
                guard scenePhase == .active && !closing else { return }
                if asset.isVideo {
                    guard playback.player.currentItem == nil else { return }
                    do {
                        let item = try await photos.playerItem(for: asset)
                        guard !Task.isCancelled && !closing && scenePhase == .active else { return }
                        playback.start(item, provisionalDuration: asset.duration)
                    } catch {
                        if !Task.isCancelled { failed = true }
                    }
                } else if image == nil {
                    do {
                        let targetSize = fullPhotoTarget
                        let result = try await photos.image(for: asset, targetSize: targetSize, contentMode: .aspectFit)
                        if !Task.isCancelled && !closing { image = result }
                    } catch {
                        if !Task.isCancelled { failed = true }
                    }
                }
            }
            .onChange(of: scenePhase) {
                if $0 != .active { playback.pause() }
            }
            .onDisappear { playback.stop() }
        }
    }

    private var panel: some View {
        ZStack {
            Color(white: 0.055)
            SwipePreviewSurface(
                image: image,
                player: asset.isVideo ? playback.player : nil,
                isVideo: asset.isVideo,
                nativeSize: image?.size ?? CGSize(width: CGFloat(max(1, asset.width)), height: CGFloat(max(1, asset.height))),
                resetSerial: resetSerial,
                canDragDismiss: opened && !closing,
                toggle: { if !closing && asset.isVideo && !failed { playback.toggle() } },
                drag: { value in
                    if !closing && !reduceMotion && !voiceOver { drag = value }
                },
                finishDrag: { shouldClose in
                    if shouldClose { close() } else {
                        withAnimation(reduceMotion || voiceOver ? nil : .easeOut(duration: 0.13)) { drag = 0 }
                    }
                },
                zoomChanged: { zoomed = $0 }
            )
            .accessibilityHidden(true)
            if failed || playback.failed {
                Text(asset.isVideo ? "Не удалось открыть видео" : "Не удалось открыть фото")
                    .foregroundColor(.white)
                    .font(SwipeColors.heavy(14, relativeTo: .subheadline))
                    .padding()
                    .background(Color.black.opacity(0.72), in: RoundedRectangle(cornerRadius: 9))
                    .allowsHitTesting(false)
            } else if (asset.isVideo && !playback.ready) || (!asset.isVideo && image == nil) {
                ProgressView().tint(.white).accessibilityLabel("Загрузка")
                    .allowsHitTesting(false)
            } else if asset.isVideo && !playback.playing && opened {
                circleButton(nil, systemImage: "play.fill", accessibility: "Воспроизвести видео") { playback.play() }
            }
            VStack(spacing: 6) {
                HStack(spacing: 6) {
                    if zoomed {
                        circleButton("1×", systemImage: nil, accessibility: "Сбросить масштаб") { resetSerial += 1 }
                    }
                    Spacer(minLength: 4)
                    circleButton(nil, systemImage: "xmark", accessibility: "Закрыть предпросмотр", action: close)
                }
                Spacer(minLength: 5)
                if asset.isVideo && playback.ready && !failed && !playback.failed {
                    timeline
                }
            }
            .padding(10)
            .opacity(opened ? 1 : 0)
        }
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(Color.white.opacity(0.10), lineWidth: 1)
            .allowsHitTesting(false))
        .shadow(color: .black.opacity(0.34), radius: 14, y: 6)
    }

    private var timeline: some View {
        let duration = playback.duration
        let shown = (seekDraft ?? playback.position).clamped(to: 0...max(duration, 0))
        return VStack(alignment: .leading, spacing: 2) {
            HStack {
                Button { playback.toggle() } label: {
                    Image(systemName: playback.playing ? "pause.fill" : "play.fill")
                        .font(.system(size: 14, weight: .bold))
                        .frame(width: 44, height: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(playback.playing ? "Пауза" : "Воспроизвести")
                Text(swipeClock(shown)).monospacedDigit()
                Spacer(minLength: 3)
                Text(duration > 0 ? "−\(swipeClock(max(0, ceil(duration - shown))))" : "—:—")
                    .monospacedDigit()
            }
            .foregroundColor(Color(red: 0.92, green: 0.87, blue: 1))
            .font(SwipeColors.heavy(11, relativeTo: .caption))
            Slider(value: Binding(
                get: { (seekDraft ?? playback.position).clamped(to: 0...max(playback.duration, 0.01)) },
                set: { seconds in
                    if seeking { seekDraft = seconds }
                    else { playback.seek(seconds) }
                }
            ), in: 0...max(duration, 0.01), onEditingChanged: { changing in
                seeking = changing
                if changing {
                    if seekDraft == nil { seekDraft = playback.position }
                } else if let seconds = seekDraft {
                    seekDraft = nil
                    playback.seek(seconds)
                }
            })
            .tint(Color(red: 0.74, green: 0.62, blue: 0.98))
            .disabled(duration <= 0)
            .accessibilityLabel("Позиция видео")
            .accessibilityValue(swipeClock(shown))
            .accessibilityAdjustableAction { direction in
                guard duration > 0 else { return }
                seekDraft = nil
                switch direction {
                case .increment: playback.seek(playback.position + 5)
                case .decrement: playback.seek(playback.position - 5)
                @unknown default: break
                }
            }
        }
        .padding(.horizontal, 9)
        .padding(.bottom, 4)
        .background(Color(red: 0.14, green: 0.10, blue: 0.20).opacity(0.94),
                    in: RoundedRectangle(cornerRadius: 12, style: .continuous))
    }

    private func circleButton(_ title: String?, systemImage: String?, accessibility: String,
                              action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Group {
                if let systemImage { Image(systemName: systemImage).font(.system(size: 15, weight: .bold)) }
                else { Text(title ?? "").font(SwipeColors.heavy(12)) }
            }
            .foregroundColor(Color(red: 0.92, green: 0.86, blue: 1))
            .frame(width: 44, height: 44)
            .background(Color(red: 0.14, green: 0.10, blue: 0.20).opacity(0.94),
                        in: RoundedRectangle(cornerRadius: 10))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(accessibility)
    }

    private var fullPhotoTarget: CGSize {
        let largest = max(1, max(asset.width, asset.height))
        let scale = min(1, 2048.0 / Double(largest))
        return CGSize(width: CGFloat(max(1, Double(asset.width) * scale)), height: CGFloat(max(1, Double(asset.height) * scale)))
    }

    private func safeTarget(for size: CGSize) -> CGRect {
        let w = max(1, size.width)
        let h = max(1, size.height)
        let width = max(1, min(820, w - min(25, w * 0.10)))
        let height = max(1, min(920, h - min(36, h * 0.13)))
        return CGRect(x: (w - width) / 2, y: (h - height) / 2, width: width, height: height)
    }

    private func safeOrigin(_ target: CGRect, frameSize: CGSize) -> CGRect {
        guard let original = selection.origin, original.width > 4, original.height > 4,
              original.intersects(CGRect(origin: .zero, size: frameSize)) else { return target }
        let box = original.intersection(CGRect(origin: .zero, size: frameSize))
        return box.width > 2 && box.height > 2 ? box : target
    }

    private func close() {
        guard !closing else { return }
        closing = true
        playback.pause()
        withAnimation(reduceMotion || voiceOver ? nil : .easeOut(duration: 0.19)) {
            drag = 0
            opened = false
        }
        if reduceMotion || voiceOver { dismiss() }
        else { DispatchQueue.main.asyncAfter(deadline: .now() + 0.20, execute: dismiss) }
    }
}

private extension Double {
    func clamped(to range: ClosedRange<Double>) -> Double {
        guard isFinite else { return range.lowerBound }
        return min(range.upperBound, max(range.lowerBound, self))
    }
}

// MARK: - Video lifecycle

@MainActor
private final class SwipePreviewPlayback: ObservableObject {
    let player = AVPlayer()
    @Published private(set) var position: TimeInterval = 0
    @Published private(set) var duration: TimeInterval = 0
    @Published private(set) var ready = false
    @Published private(set) var playing = false
    @Published private(set) var failed = false
    private var timeToken: Any?
    private var statusToken: NSKeyValueObservation?
    private var endToken: NSObjectProtocol?
    private var interruptionToken: NSObjectProtocol?
    private var audioActive = false
    private var instance: UUID?
    private var seekID: UUID?
    private var wantsPlay = false

    func start(_ item: AVPlayerItem, provisionalDuration: TimeInterval) {
        stop()
        failed = false
        duration = provisionalDuration.isFinite ? max(provisionalDuration, 0) : 0
        let current = UUID()
        instance = current
        player.replaceCurrentItem(with: item)
        statusToken = item.observe(\.status, options: [.initial, .new]) { [weak self] observed, _ in
            let status = observed.status
            Task { @MainActor [weak self] in
                guard let self, self.instance == current else { return }
                if status == .readyToPlay {
                    self.ready = true
                    self.updateClock()
                } else if status == .failed {
                    self.pause()
                    self.failed = true
                    self.ready = false
                }
            }
        }
        timeToken = player.addPeriodicTimeObserver(forInterval: CMTime(value: 1, timescale: 4), queue: .main) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self, self.instance == current else { return }
                self.updateClock()
            }
        }
        endToken = NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime,
            object: item, queue: .main) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self, self.instance == current else { return }
                self.player.seek(to: .zero, toleranceBefore: .zero, toleranceAfter: .zero)
                self.position = 0
                if self.wantsPlay { self.player.play() }
            }
        }
        interruptionToken = NotificationCenter.default.addObserver(forName: AVAudioSession.interruptionNotification,
            object: nil, queue: .main) { [weak self] note in
            let isBeginning = (note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt) == AVAudioSession.InterruptionType.began.rawValue
            guard isBeginning else { return }
            Task { @MainActor [weak self] in self?.pause() }
        }
        // Opening the preview is not permission to start sound. An explicit tap
        // starts playback, after which the clip loops while this modal is open.
    }

    func toggle() {
        if wantsPlay { pause() } else { play() }
    }

    func play() {
        guard player.currentItem != nil && !failed else { return }
        if !audioActive {
            let session = AVAudioSession.sharedInstance()
            do {
                try session.setCategory(.playback, mode: .moviePlayback)
                try session.setActive(true)
                audioActive = true
            } catch {
                // Playback may still be possible through the current app audio policy.
            }
        }
        wantsPlay = true
        playing = true
        player.play()
    }

    func pause() {
        wantsPlay = false
        playing = false
        player.pause()
        if audioActive {
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
            audioActive = false
        }
    }

    func seek(_ seconds: Double) {
        guard ready && duration > 0 && seconds.isFinite else { return }
        let adjusted = seconds.clamped(to: 0...max(duration - 0.01, 0))
        let request = UUID()
        seekID = request
        position = adjusted
        player.seek(to: CMTime(seconds: adjusted, preferredTimescale: 600),
                    toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self, self.seekID == request else { return }
                self.seekID = nil
                self.updateClock()
            }
        }
    }

    func stop() {
        instance = nil
        seekID = nil
        pause()
        statusToken?.invalidate()
        statusToken = nil
        if let timeToken { player.removeTimeObserver(timeToken) }
        timeToken = nil
        if let endToken { NotificationCenter.default.removeObserver(endToken) }
        endToken = nil
        if let interruptionToken { NotificationCenter.default.removeObserver(interruptionToken) }
        interruptionToken = nil
        player.replaceCurrentItem(with: nil)
        position = 0
        duration = 0
        ready = false
    }

    private func updateClock() {
        let end = player.currentItem?.duration.seconds ?? 0
        if end.isFinite && end > 0 { duration = end }
        let now = player.currentTime().seconds
        if seekID == nil, now.isFinite && now >= 0 { position = now }
    }
}

// MARK: - Independent native gesture surface

@MainActor
private struct SwipePreviewSurface: UIViewRepresentable {
    let image: UIImage?
    let player: AVPlayer?
    let isVideo: Bool
    let nativeSize: CGSize
    let resetSerial: Int
    let canDragDismiss: Bool
    let toggle: () -> Void
    let drag: (CGFloat) -> Void
    let finishDrag: (Bool) -> Void
    let zoomChanged: (Bool) -> Void

    func makeUIView(context: Context) -> SwipePreviewNativeSurface { SwipePreviewNativeSurface(frame: .zero) }

    func updateUIView(_ view: SwipePreviewNativeSurface, context: Context) {
        view.isVideo = isVideo
        view.setSource(image: image, player: player, size: nativeSize)
        view.canDragDismiss = canDragDismiss
        view.toggle = toggle
        view.drag = drag
        view.finishDrag = finishDrag
        view.zoomChanged = zoomChanged
        if view.resetSerial != resetSerial {
            view.resetSerial = resetSerial
            view.resetZoom()
        }
    }

    static func dismantleUIView(_ uiView: SwipePreviewNativeSurface, coordinator: ()) {
        uiView.clear()
    }
}

@MainActor
private final class SwipePreviewNativeSurface: UIView, UIGestureRecognizerDelegate {
    private let content = UIView()
    private let photo = UIImageView()
    private let video = AVPlayerLayer()
    private var sourceSize: CGSize = .zero
    private var zoom: CGFloat = 1
    private var move = CGPoint.zero
    private var neutralPan = false
    private var neutralBlocked = false
    private var lastPinch: CGPoint?
    private var didAnnounceZoom = false
    var resetSerial = 0
    var isVideo = false
    var canDragDismiss = false
    var toggle: (() -> Void)?
    var drag: ((CGFloat) -> Void)?
    var finishDrag: ((Bool) -> Void)?
    var zoomChanged: ((Bool) -> Void)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        clipsToBounds = true
        backgroundColor = .black
        isAccessibilityElement = false
        content.isUserInteractionEnabled = false
        video.videoGravity = .resizeAspect
        content.layer.addSublayer(video)
        photo.contentMode = .scaleAspectFit
        photo.isUserInteractionEnabled = false
        content.addSubview(photo)
        addSubview(content)

        let pinch = UIPinchGestureRecognizer(target: self, action: #selector(didPinch(_:)))
        let pan = UIPanGestureRecognizer(target: self, action: #selector(didPan(_:)))
        let tap = UITapGestureRecognizer(target: self, action: #selector(didTap))
        pan.minimumNumberOfTouches = 1
        pan.maximumNumberOfTouches = 1
        pinch.delegate = self
        pan.delegate = self
        tap.require(toFail: pan)
        tap.require(toFail: pinch)
        addGestureRecognizer(pinch)
        addGestureRecognizer(pan)
        addGestureRecognizer(tap)
    }

    required init?(coder: NSCoder) { return nil }

    override func layoutSubviews() {
        super.layoutSubviews()
        content.bounds = CGRect(origin: .zero, size: bounds.size)
        content.center = CGPoint(x: bounds.midX, y: bounds.midY)
        photo.frame = content.bounds
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        video.frame = content.bounds
        CATransaction.commit()
        applyTransform()
    }

    func setSource(image: UIImage?, player: AVPlayer?, size: CGSize) {
        if photo.image !== image { photo.image = image }
        photo.isHidden = isVideo
        video.isHidden = !isVideo
        if video.player !== player { video.player = player }
        if sourceSize != size {
            sourceSize = size
            applyTransform()
        }
    }

    func clear() { video.player = nil; photo.image = nil }

    func resetZoom() {
        zoom = 1
        move = .zero
        applyTransform()
    }

    private func applyTransform() {
        let w = bounds.width, h = bounds.height
        guard w > 0, h > 0 else { return }
        let fw = max(1, sourceSize.width), fh = max(1, sourceSize.height)
        let fit = min(w / fw, h / fh)
        let xLimit = max(0, (fw * fit * zoom - w) / 2)
        let yLimit = max(0, (fh * fit * zoom - h) / 2)
        move.x = min(xLimit, max(-xLimit, move.x))
        move.y = min(yLimit, max(-yLimit, move.y))
        content.transform = CGAffineTransform(a: zoom, b: 0, c: 0, d: zoom, tx: move.x, ty: move.y)
        let current = zoom > 1.008
        if didAnnounceZoom != current {
            didAnnounceZoom = current
            // updateUIView can trigger this when geometry changes; avoid modifying SwiftUI in that pass.
            DispatchQueue.main.async { [weak self] in self?.zoomChanged?(current) }
        }
    }

    @objc private func didTap() { if isVideo { toggle?() } }

    @objc private func didPinch(_ g: UIPinchGestureRecognizer) {
        switch g.state {
        case .began:
            neutralBlocked = true
            drag?(0)
            lastPinch = g.location(in: self)
        case .changed:
            let at = g.location(in: self)
            let next = max(1, min(4, zoom * g.scale))
            let rate = next / zoom
            let center = CGPoint(x: at.x - bounds.midX, y: at.y - bounds.midY)
            if let lastPinch { move.x += at.x - lastPinch.x; move.y += at.y - lastPinch.y }
            move.x = center.x - (center.x - move.x) * rate
            move.y = center.y - (center.y - move.y) * rate
            zoom = next
            lastPinch = at
            g.scale = 1
            applyTransform()
        case .ended, .cancelled, .failed:
            lastPinch = nil
        default: break
        }
    }

    @objc private func didPan(_ g: UIPanGestureRecognizer) {
        // Use stable screen/window coordinates because the SwiftUI card itself follows a down drag.
        let distance = g.translation(in: window)
        switch g.state {
        case .began:
            neutralPan = zoom <= 1.008 && canDragDismiss && lastPinch == nil
            neutralBlocked = false
        case .changed:
            if lastPinch != nil { neutralBlocked = true; return }
            if neutralPan {
                if distance.y < -10 || (abs(distance.x) > 12 && abs(distance.x) > max(0, distance.y)) {
                    neutralBlocked = true
                }
                drag?(neutralBlocked || distance.y < abs(distance.x) * 1.28 ? 0 : max(0, distance.y))
            } else if zoom > 1.008 {
                let delta = g.translation(in: self)
                move.x += delta.x
                move.y += delta.y
                g.setTranslation(.zero, in: self)
                applyTransform()
            }
        case .ended:
            if neutralPan {
                finishDrag?(!neutralBlocked && distance.y >= 50 && distance.y > abs(distance.x) * 1.28 && zoom <= 1.008)
            }
            neutralPan = false
        case .cancelled, .failed:
            if neutralPan { finishDrag?(false) }
            neutralPan = false
        default: break
        }
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer,
                           shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer) -> Bool {
        (gestureRecognizer is UIPinchGestureRecognizer && otherGestureRecognizer is UIPanGestureRecognizer) ||
            (gestureRecognizer is UIPanGestureRecognizer && otherGestureRecognizer is UIPinchGestureRecognizer)
    }
}
