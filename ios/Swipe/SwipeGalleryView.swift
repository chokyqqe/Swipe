import Photos
import SwiftUI
import UIKit

// MARK: - Shared visual language

struct SwipeColors {
    let background, surface, accent, ink, secondary, line, keep, keepSurface, danger, dangerSurface: Color

    init(_ scheme: ColorScheme) {
        let dark = scheme == .dark
        func c(_ day: Int, _ night: Int) -> Color {
            let rgb = dark ? night : day
            return Color(red: Double((rgb >> 16) & 255) / 255,
                         green: Double((rgb >> 8) & 255) / 255,
                         blue: Double(rgb & 255) / 255)
        }
        background = c(0xF5F0FF, 0x171324)
        surface = c(0xFFF9FF, 0x241D36)
        accent = c(0x4E2D87, 0xDCCBFF)
        ink = c(0x241335, 0xF3ECFF)
        secondary = c(0x655479, 0xC7B9DE)
        line = c(0xE0D4F0, 0x413352)
        keep = c(0x235B46, 0x9CE6C1)
        keepSurface = c(0xE0F1E8, 0x243D33)
        danger = c(0x852E3B, 0xFFB9C4)
        dangerSurface = c(0xF9E4EA, 0x492833)
    }

    static func heavy(_ size: CGFloat, relativeTo style: Font.TextStyle = .body) -> Font {
        .custom("Montserrat-ExtraBold", size: size, relativeTo: style)
    }
}

struct SwipeCapsuleLabel: View {
    let title: String
    let icon: String
    let foreground: Color
    let background: Color

    var body: some View {
        Label(title, systemImage: icon)
            .font(SwipeColors.heavy(12, relativeTo: .subheadline))
            .multilineTextAlignment(.center)
            .padding(.horizontal, 12)
            .frame(minHeight: 44)
            .foregroundColor(foreground)
            .background(background, in: RoundedRectangle(cornerRadius: 11, style: .continuous))
            .contentShape(Rectangle())
    }
}

struct SwipePreviewSelection: Identifiable {
    let asset: SwipeAsset
    let origin: CGRect?
    var id: String { asset.id }
}

private struct SwipeTileRects: PreferenceKey {
    static var defaultValue: [String: CGRect] = [:]
    static func reduce(value: inout [String: CGRect], nextValue: () -> [String: CGRect]) {
        value.merge(nextValue(), uniquingKeysWith: { _, new in new })
    }
}

private extension View {
    func captureSwipeTile(_ id: String) -> some View {
        background(GeometryReader { proxy in
            Color.clear.preference(key: SwipeTileRects.self,
                                   value: [id: proxy.frame(in: .named("swipe-gallery-root"))])
        })
    }
}

@MainActor
struct SwipeGalleryView: View {
    @ObservedObject var model: SwipeLibraryModel
    @Environment(\.colorScheme) private var scheme
    @Environment(\.scenePhase) private var phase
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize
    @AppStorage("swipe.ios.guide.seen.v1") private var guideSeen = false
    @State private var showQueue = false
    @State private var showSort = false
    @State private var showGuide = false
    @State private var preview: SwipePreviewSelection?
    @State private var rects: [String: CGRect] = [:]
    @State private var drag = CGSize.zero
    @State private var pendingDecision = false
    @State private var deletionChoice = false
    @State private var deletionBatch: [String] = []
    @State private var didActivate = false

    private var p: SwipeColors { SwipeColors(scheme) }
    private var authorized: Bool { model.authorization == .authorized || model.authorization == .limited }

    var body: some View {
        GeometryReader { proxy in
            ZStack {
                p.background.ignoresSafeArea()
                Group {
                    if showQueue {
                        queue
                    } else if authorized {
                        gallery(in: proxy.size)
                    } else {
                        noAccess
                    }
                }
                .frame(maxWidth: 590, maxHeight: .infinity)
                .padding(.horizontal, 15)
                .accessibilityHidden(preview != nil)
                .allowsHitTesting(preview == nil)
                if let preview {
                    SwipeMediaPreview(selection: preview, photos: model.photos) {
                        if self.preview?.id == preview.id { self.preview = nil }
                    }
                    .zIndex(2)
                }
            }
            .coordinateSpace(name: "swipe-gallery-root")
            .onPreferenceChange(SwipeTileRects.self) { rects = $0 }
        }
        .task {
            guard !didActivate else { return }
            didActivate = true
            model.activate()
            if !guideSeen { showGuide = true }
        }
        .onChange(of: phase) { state in
            if state == .active && didActivate { model.activate() }
        }
        .onChange(of: model.card?.id) { _ in drag = .zero }
        .onChange(of: model.authorization) { _ in preview = nil }
        .sheet(isPresented: $showSort) {
            SwipeSortPanel(model: model, close: { showSort = false })
        }
        .fullScreenCover(isPresented: $showGuide) {
            SwipeFirstGuide { guideSeen = true; showGuide = false }
        }
        .alert("Не удалось выполнить действие", isPresented: Binding(
            get: { model.errorMessage != nil },
            set: { if !$0 { model.errorMessage = nil } }
        )) {
            Button("Понятно", role: .cancel) { model.errorMessage = nil }
        } message: { Text(model.errorMessage ?? "") }
    }

    private func gallery(in size: CGSize) -> some View {
        let compact = size.height < 440 || typeSize.isAccessibilitySize
        return Group {
            if compact {
                ScrollView {
                    galleryBody(cardHeight: max(210, min(400, size.height * 0.62)))
                }
            } else {
                galleryBody(cardHeight: nil)
            }
        }
    }

    private func galleryBody(cardHeight: CGFloat?) -> some View {
        VStack(spacing: 11) {
            HStack(spacing: 8) {
                Button { showSort = true } label: {
                    SwipeCapsuleLabel(title: "Сортировка", icon: "line.3.horizontal.decrease",
                                      foreground: p.accent, background: p.surface)
                }
                .buttonStyle(.plain)
                Spacer(minLength: 1)
                Button { drag = .zero; showQueue = true } label: {
                    SwipeCapsuleLabel(title: "\(model.queue.count + model.hiddenQueueCount)", icon: "trash",
                                      foreground: p.accent, background: p.surface)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Открыть очередь, \(model.queue.count + model.hiddenQueueCount) элементов")
            }
            if model.authorization == .limited {
                Button(action: expandAccess) {
                    Label("Выбрать доступные фото", systemImage: "photo.on.rectangle.angled")
                        .font(SwipeColors.heavy(11, relativeTo: .caption))
                        .foregroundColor(p.accent)
                        .frame(minHeight: 44)
                }
                .buttonStyle(.plain)
            }
            VStack(spacing: 6) {
                ProgressView(value: Double(model.reviewedCount), total: Double(max(1, model.totalCount)))
                    .accentColor(p.accent)
                    .accessibilityHidden(true)
                Text("Просмотрено \(model.reviewedCount) из \(model.totalCount)")
                    .font(SwipeColors.heavy(11, relativeTo: .caption))
                    .foregroundColor(p.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            if let asset = model.card {
                GeometryReader { tile in
                    card(asset, size: tile.size)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
                .frame(height: cardHeight)
                .frame(minHeight: 180, maxHeight: cardHeight == nil ? .infinity : nil)
                .layoutPriority(1)
            } else {
                VStack(spacing: 10) {
                    if model.isLoading {
                        ProgressView()
                        Text("Открываем медиатеку")
                    } else {
                        Image(systemName: model.totalCount > 0 ? "checkmark.circle" : "photo.on.rectangle")
                            .font(.system(size: 30, weight: .semibold))
                        Text(model.totalCount > 0 ? "Всё просмотрено" : "Нет доступных объектов")
                        Text(model.totalCount > 0 ? "Попробуйте другой фильтр, чтобы продолжить." : "Проверьте разрешение или измените фильтр.")
                            .font(SwipeColors.heavy(12, relativeTo: .footnote)).foregroundColor(p.secondary)
                    }
                }
                .font(SwipeColors.heavy(16))
                .foregroundColor(p.accent)
                .multilineTextAlignment(.center)
                .padding(18)
                .frame(maxWidth: .infinity, minHeight: 180, maxHeight: .infinity)
                .background(p.surface, in: RoundedRectangle(cornerRadius: 15))
                .frame(height: cardHeight)
            }
            let labels = VStack(spacing: 6) {
                if let item = model.card {
                    Text(description(item))
                        .font(SwipeColors.heavy(11, relativeTo: .caption))
                        .foregroundColor(p.secondary)
                        .lineLimit(2)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                if typeSize.isAccessibilitySize {
                     VStack(spacing: 5) {
                         decisionButton("На удаление", icon: "xmark", color: p.danger, fill: p.dangerSurface, enabled: model.canReview) { decide(.queue) }
                         decisionButton("Отмена", icon: "arrow.uturn.backward", color: p.accent, fill: p.surface, enabled: model.canUndo) { model.undo() }
                         decisionButton("Оставить", icon: "checkmark", color: p.keep, fill: p.keepSurface, enabled: model.canReview) { decide(.keep) }
                     }
                } else {
                     HStack(spacing: 7) {
                         decisionButton("На удаление", icon: "xmark", color: p.danger, fill: p.dangerSurface, enabled: model.canReview) { decide(.queue) }
                         decisionButton("Отмена", icon: "arrow.uturn.backward", color: p.accent, fill: p.surface, enabled: model.canUndo) { model.undo() }
                         decisionButton("Оставить", icon: "checkmark", color: p.keep, fill: p.keepSurface, enabled: model.canReview) { decide(.keep) }
                     }
                }
            }
            labels
        }
        .padding(.top, 8)
        .padding(.bottom, 7)
    }

    private func card(_ asset: SwipeAsset, size: CGSize) -> some View {
        let key = "card:" + asset.id
        return ZStack(alignment: .bottomTrailing) {
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .fill(p.surface)
            SwipeAssetImage(asset: asset, service: model.photos, size: size, fills: false,
                            revision: model.mediaRevision, palette: p)
                .padding(3)
                .allowsHitTesting(false)
            if asset.isVideo {
                SwipeCapsuleLabel(title: swipeClock(asset.duration), icon: "play.fill",
                                  foreground: p.accent, background: p.surface.opacity(0.94))
                    .padding(8)
                    .accessibilityHidden(true)
                    .allowsHitTesting(false)
            }
            if abs(drag.width) > 25 {
                Label(drag.width < 0 ? "В очередь" : "Оставить",
                      systemImage: drag.width < 0 ? "trash" : "checkmark")
                    .font(SwipeColors.heavy(15))
                    .foregroundColor(drag.width < 0 ? p.danger : p.keep)
                    .padding(12)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 15, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 15, style: .continuous).strokeBorder(p.line, lineWidth: 1))
        .contentShape(Rectangle())
        .onTapGesture { openPreview(asset, key: key) }
        .simultaneousGesture(DragGesture(minimumDistance: 16, coordinateSpace: .local)
            .onChanged { value in
                guard !pendingDecision, abs(value.translation.width) >= abs(value.translation.height) else { return }
                drag = CGSize(width: value.translation.width, height: 0)
            }
            .onEnded { value in
                let threshold = min(max(size.width * 0.18, 44), 82)
                if abs(value.translation.width) >= threshold && abs(value.translation.width) > abs(value.translation.height) * 1.22 {
                    decide(value.translation.width < 0 ? .queue : .keep, expectedID: asset.id)
                } else {
                    withAnimation(reduceMotion ? nil : .easeOut(duration: 0.16)) { drag = .zero }
                }
            })
        .offset(x: reduceMotion ? 0 : drag.width * 0.49)
        .rotationEffect(.degrees(reduceMotion ? 0 : Double(drag.width / 34)))
        .captureSwipeTile(key)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(description(asset))
        .accessibilityAddTraits(.isButton)
        .accessibilityHint("Открывает предпросмотр. Решение можно выбрать кнопками ниже.")
        .accessibilityAction { openPreview(asset, key: key) }
        .accessibilityAction(named: Text("В очередь")) { decide(.queue, expectedID: asset.id) }
        .accessibilityAction(named: Text("Оставить")) { decide(.keep, expectedID: asset.id) }
    }

    private func decisionButton(_ title: String, icon: String, color: Color, fill: Color,
                                enabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: icon).font(.system(size: 17, weight: .semibold))
                Text(title).font(SwipeColors.heavy(11, relativeTo: .caption)).multilineTextAlignment(.center)
            }
            .foregroundColor(color)
            .padding(.horizontal, 4)
            .padding(.vertical, 7)
            .frame(maxWidth: .infinity, minHeight: 56)
            .background(fill, in: RoundedRectangle(cornerRadius: 12))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!enabled || pendingDecision)
        .opacity(enabled ? 1 : 0.55)
    }

    private var queue: some View {
        VStack(spacing: 10) {
            HStack {
                Button { showQueue = false } label: {
                    SwipeCapsuleLabel(title: "Назад", icon: "chevron.backward", foreground: p.accent, background: p.surface)
                }
                .buttonStyle(.plain)
                Text("Очередь").font(SwipeColors.heavy(16, relativeTo: .headline))
                    .foregroundColor(p.ink).accessibilityAddTraits(.isHeader)
                Spacer()
                Text("\(model.queue.count + model.hiddenQueueCount)")
                    .font(SwipeColors.heavy(13)).foregroundColor(p.secondary)
            }
            if model.hiddenQueueCount > 0 {
                Text("Недоступно: \(model.hiddenQueueCount). Эти объекты не будут удалены.")
                    .font(SwipeColors.heavy(12, relativeTo: .footnote)).foregroundColor(p.secondary)
            }
            if model.queue.isEmpty {
                Text("Очередь пуста").font(SwipeColors.heavy(16)).foregroundColor(p.secondary)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: typeSize.isAccessibilitySize ? 200 : 127), spacing: 8)], spacing: 8) {
                        ForEach(model.queue) { asset in queueCell(asset) }
                    }
                    .padding(.bottom, 2)
                }
            }
            let limit = min(100, model.queue.count)
            Button {
                deletionBatch = Array(model.queue.prefix(limit)).map(\.id)
                deletionChoice = !deletionBatch.isEmpty
            } label: {
                SwipeCapsuleLabel(title: limit > 0 ? "Удалить через Фото · \(limit)" : "Нет объектов для удаления",
                                  icon: "trash", foreground: p.danger, background: p.dangerSurface)
                .frame(maxWidth: .infinity)
            }
            .buttonStyle(.plain)
            .disabled(limit == 0 || model.isDeleting)
            if model.isDeleting { ProgressView().accessibilityLabel("Ожидаем подтверждение Фото") }
        }
        .padding(.vertical, 8)
        .confirmationDialog("Удалить выбранное?", isPresented: $deletionChoice, titleVisibility: .visible) {
            Button("Продолжить в Фото", role: .destructive) {
                let ids = deletionBatch
                deletionBatch = []
                Task { await model.delete(ids) }
            }
            Button("Отмена", role: .cancel) { deletionBatch = [] }
        } message: {
            Text("iOS попросит подтвердить удаление. Объекты обычно попадают в «Недавно удалённые». При включённых Фото iCloud удаление может синхронизироваться с другими устройствами.")
        }
    }

    private func queueCell(_ asset: SwipeAsset) -> some View {
        let key = "queue:" + asset.id
        return VStack(spacing: 0) {
            Button { openPreview(asset, key: key) } label: {
                GeometryReader { geometry in
                    ZStack(alignment: .bottomTrailing) {
                        SwipeAssetImage(asset: asset, service: model.photos, size: geometry.size, fills: true,
                                        revision: model.mediaRevision, palette: p)
                        if asset.isVideo {
                            Text(swipeClock(asset.duration))
                                .font(SwipeColors.heavy(10, relativeTo: .caption))
                                .foregroundColor(.white)
                                .padding(5)
                                .background(Color.black.opacity(0.7), in: RoundedRectangle(cornerRadius: 5))
                                .padding(4)
                        }
                    }
                }
                .frame(height: 122)
                .clipped()
                .captureSwipeTile(key)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Предпросмотр. \(description(asset))")
            Button { model.restore(asset.id) } label: {
                Label("Убрать из очереди", systemImage: "minus.circle")
                    .font(SwipeColors.heavy(10, relativeTo: .caption))
                    .foregroundColor(p.accent)
                    .padding(.horizontal, 4)
                    .frame(maxWidth: .infinity, minHeight: 44)
            }
            .buttonStyle(.plain)
            .disabled(model.isDeleting)
        }
        .background(p.surface, in: RoundedRectangle(cornerRadius: 12))
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    private var noAccess: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 13) {
                Image(systemName: "photo.on.rectangle")
                    .font(.system(size: 31, weight: .semibold))
                    .foregroundColor(p.accent)
                Text("Нужен доступ к фото и видео")
                    .font(SwipeColors.heavy(25, relativeTo: .title2))
                    .foregroundColor(p.ink)
                    .accessibilityAddTraits(.isHeader)
                Text("Swipe читает только разрешённую медиатеку. Свайп влево добавляет снимок в очередь, а не удаляет его.")
                    .foregroundColor(p.secondary)
                if model.authorization == .notDetermined {
                    Button {
                        Task { await model.requestAccess() }
                    } label: {
                        SwipeCapsuleLabel(title: "Разрешить доступ", icon: "photo", foreground: p.accent, background: p.surface)
                    }.buttonStyle(.plain)
                } else {
                    Button(action: openSettings) {
                        SwipeCapsuleLabel(title: "Настройки приложения", icon: "gear", foreground: p.accent, background: p.surface)
                    }.buttonStyle(.plain)
                }
                Button { showGuide = true } label: {
                    SwipeCapsuleLabel(title: "Посмотреть подсказку", icon: "questionmark.circle", foreground: p.accent, background: p.surface)
                }.buttonStyle(.plain)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, 34)
        }
    }

    private func openPreview(_ asset: SwipeAsset, key: String) {
        guard preview == nil && !pendingDecision && abs(drag.width) < 12 && !model.isDeleting else { return }
        preview = SwipePreviewSelection(asset: asset, origin: rects[key])
    }

    private func decide(_ value: SwipeDecision, expectedID: String? = nil) {
        guard model.canReview, let id = model.card?.id, expectedID == nil || id == expectedID,
              !pendingDecision && preview == nil else { return }
        if reduceMotion {
            model.decide(value, expectedID: id)
            drag = .zero
            return
        }
        pendingDecision = true
        withAnimation(.easeOut(duration: 0.13)) { drag.width = value == .keep ? 380 : -380 }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.13) {
            model.decide(value, expectedID: id)
            drag = .zero
            pendingDecision = false
        }
    }

    private func description(_ asset: SwipeAsset) -> String {
        let kind = asset.isVideo ? "Видео" : (asset.isScreenshot ? "Скриншот" : "Фото")
        guard let date = asset.date else { return kind }
        return kind + " · " + date.formatted(.dateTime.day().month(.abbreviated).year())
    }

    private func expandAccess() {
        let windows = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
            .filter { $0.activationState == .foregroundActive }
            .flatMap(\.windows)
        guard let root = windows.first(where: \.isKeyWindow)?.rootViewController else { openSettings(); return }
        var current = root
        while let shown = current.presentedViewController { current = shown }
        model.presentLimitedPicker(from: current)
    }

    private func openSettings() {
        if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
    }
}

@MainActor
private struct SwipeAssetImage: View {
    let asset: SwipeAsset
    let service: SwipePhotoService
    let size: CGSize
    let fills: Bool
    let revision: Int
    let palette: SwipeColors
    @Environment(\.displayScale) private var displayScale
    @State private var image: UIImage?
    @State private var failed = false

    var body: some View {
        ZStack {
            palette.surface
            if let image {
                if fills {
                    Image(uiImage: image).resizable().scaledToFill()
                        .frame(width: max(1, size.width), height: max(1, size.height))
                        .clipped()
                } else {
                    Image(uiImage: image).resizable().scaledToFit()
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            } else if failed {
                Image(systemName: "photo").foregroundColor(palette.secondary)
            } else {
                ProgressView().accentColor(palette.accent)
            }
        }
        .clipped()
        .task(id: "\(asset.id):\(revision):\(Int(size.width)):\(Int(size.height))") {
            guard size.width > 1 && size.height > 1 else { return }
            image = nil
            failed = false
            let target = CGSize(width: min(size.width * displayScale, 1500), height: min(size.height * displayScale, 1500))
            do {
                let result = try await service.image(for: asset, targetSize: target, contentMode: fills ? .aspectFill : .aspectFit)
                if !Task.isCancelled { image = result }
            } catch {
                if !Task.isCancelled { failed = true }
            }
        }
        .accessibilityHidden(true)
    }
}
