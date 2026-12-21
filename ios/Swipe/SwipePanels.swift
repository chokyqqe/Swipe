import SwiftUI

@MainActor
struct SwipeSortPanel: View {
    @ObservedObject var model: SwipeLibraryModel
    let close: () -> Void
    @Environment(\.colorScheme) private var scheme
    @State private var draft: SwipeSortSettings
    @State private var newShuffle = false

    init(model: SwipeLibraryModel, close: @escaping () -> Void) {
        self.model = model
        self.close = close
        _draft = State(initialValue: model.settings)
    }

    private var p: SwipeColors { SwipeColors(scheme) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                HStack {
                    Text("Сортировка").font(SwipeColors.heavy(22, relativeTo: .title2))
                        .accessibilityAddTraits(.isHeader)
                    Spacer()
                    Button(action: close) {
                        SwipeCapsuleLabel(title: "Закрыть", icon: "xmark", foreground: p.accent, background: p.surface)
                    }.buttonStyle(.plain)
                }
                section("Порядок просмотра") {
                    ForEach(SwipeSortMode.allCases, id: \.self) { mode in
                        choice(sortName(mode), selected: draft.mode == mode,
                               enabled: mode != .size || model.supportsSizeSorting) {
                            draft.mode = mode
                        }
                    }
                    if !model.supportsSizeSorting {
                        Text("Размер недоступен на этой версии iOS.")
                            .font(SwipeColors.heavy(12, relativeTo: .footnote)).foregroundColor(p.secondary)
                    }
                    if draft.mode == .random {
                        Button { newShuffle = true } label: {
                            SwipeCapsuleLabel(title: newShuffle ? "Новый порядок выбран" : "Перемешать заново",
                                              icon: "shuffle", foreground: p.accent, background: p.background)
                        }.buttonStyle(.plain)
                    } else {
                        Toggle("По возрастанию", isOn: $draft.ascending)
                            .tint(p.accent)
                    }
                }
                section("Фильтр") {
                    ForEach([SwipeFilter.all, .photo, .video, .screenshot], id: \.self) { filter in
                        choice(filterName(filter), selected: draft.filter == filter) { draft.filter = filter }
                    }
                    if !model.albums.isEmpty {
                        Menu {
                            Button("Все альбомы") { draft.album = nil }
                            ForEach(model.albums, id: \.self) { name in
                                Button(name) { draft.album = name }
                            }
                        } label: {
                            SwipeCapsuleLabel(title: draft.album ?? "Все альбомы", icon: "rectangle.stack",
                                              foreground: p.accent, background: p.background)
                        }.buttonStyle(.plain)
                    }
                    Toggle("Только выбранный месяц", isOn: Binding(
                        get: { draft.month != nil },
                        set: { draft.month = $0 ? Date() : nil }
                    ))
                    .tint(p.accent)
                    if draft.month != nil {
                        DatePicker("Месяц выбранной даты", selection: Binding(
                            get: { draft.month ?? Date() },
                            set: { draft.month = $0 }
                        ), displayedComponents: .date)
                        .tint(p.accent)
                    }
                }
                Button {
                    model.updateSort(draft)
                    if draft.mode == .random && newShuffle { model.reshuffle() }
                    close()
                } label: {
                    SwipeCapsuleLabel(title: "Применить", icon: "checkmark",
                                      foreground: p.background, background: p.accent)
                    .frame(maxWidth: .infinity)
                }.buttonStyle(.plain)
            }
            .foregroundColor(p.ink)
            .frame(maxWidth: 540)
            .padding(16)
            .frame(maxWidth: .infinity)
        }
        .background(p.background.ignoresSafeArea())
    }

    private func section<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(SwipeColors.heavy(12, relativeTo: .subheadline))
                .foregroundColor(p.secondary).accessibilityAddTraits(.isHeader)
            content()
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(p.surface, in: RoundedRectangle(cornerRadius: 14))
    }

    private func choice(_ title: String, selected: Bool, enabled: Bool = true, pick: @escaping () -> Void) -> some View {
        Button(action: pick) {
            HStack {
                Text(title).font(SwipeColors.heavy(13, relativeTo: .subheadline))
                Spacer(minLength: 8)
                Image(systemName: selected ? "checkmark.circle.fill" : "circle").accessibilityHidden(true)
            }
            .foregroundColor(p.accent)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? [.isSelected] : [])
        .disabled(!enabled)
    }

    private func sortName(_ sort: SwipeSortMode) -> String {
        switch sort {
        case .date: return "По дате"
        case .size: return "По размеру"
        case .type: return "По типу"
        case .album: return "По альбомам"
        case .random: return "Случайно"
        }
    }

    private func filterName(_ filter: SwipeFilter) -> String {
        switch filter {
        case .all: return "Вся медиатека"
        case .photo: return "Фото"
        case .video: return "Видео"
        case .screenshot: return "Скриншоты"
        }
    }
}

@MainActor
struct SwipeFirstGuide: View {
    let complete: () -> Void
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var selected = 0
    @State private var phase: CGFloat = 0
    @State private var replay = 0

    private var p: SwipeColors { SwipeColors(scheme) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Label("БЫСТРАЯ ПОДСКАЗКА", systemImage: "sparkles")
                    .font(SwipeColors.heavy(10, relativeTo: .caption))
                    .tracking(1.6)
                    .foregroundColor(p.accent)
                Text("Два свайпа. Вот и всё.")
                    .font(SwipeColors.heavy(30, relativeTo: .largeTitle))
                    .accessibilityAddTraits(.isHeader)
                Text("Попробуйте на учебной карточке. Настоящие фото и видео не изменятся.")
                    .foregroundColor(p.secondary)
                demo
                if typeSize.isAccessibilitySize {
                    VStack(spacing: 8) { left; right }
                } else {
                    HStack(spacing: 8) { left; right }
                }
                Text("Влево — в очередь на удаление. Вправо — оставить. Удаление из Фото требует отдельного подтверждения.")
                    .font(SwipeColors.heavy(12, relativeTo: .footnote)).foregroundColor(p.secondary)
                Button(action: complete) {
                    SwipeCapsuleLabel(title: "Понятно", icon: "checkmark", foreground: p.background, background: p.accent)
                        .frame(maxWidth: .infinity)
                }.buttonStyle(.plain)
                Button("Пропустить", action: complete)
                    .font(SwipeColors.heavy(12))
                    .foregroundColor(p.accent)
                    .frame(maxWidth: .infinity, minHeight: 44)
            }
            .padding(21)
            .frame(maxWidth: 520)
            .frame(maxWidth: .infinity)
        }
        .foregroundColor(p.ink)
        .background(p.background.ignoresSafeArea())
        .task(id: replay) {
            let direction = selected
            if reduceMotion || voiceOver { phase = 0; return }
            if direction == 0 {
                guard await wait(0.35) else { return }
                await demonstrate(-1)
                guard await wait(0.66) else { return }
                await demonstrate(1)
            } else {
                await demonstrate(direction)
            }
        }
    }

    private var demo: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 18).fill(p.surface)
            HStack {
                Image(systemName: "arrow.left").foregroundColor(p.danger)
                Spacer()
                Image(systemName: "arrow.right").foregroundColor(p.keep)
            }
            .font(.system(size: 20, weight: .bold))
            .padding(.horizontal, 22)
            RoundedRectangle(cornerRadius: 11)
                .fill(p.line)
                .frame(width: 121, height: 132)
                .rotationEffect(.degrees(reduceMotion ? 0 : 7))
            VStack(spacing: 7) {
                Image(systemName: "sun.horizon.fill").font(.system(size: 31, weight: .semibold))
                Text(selected == 0 ? "Пример" : (selected < 0 ? "В очередь" : "Оставить"))
                    .font(SwipeColors.heavy(10, relativeTo: .caption)).multilineTextAlignment(.center)
            }
            .foregroundColor(selected < 0 ? p.danger : (selected > 0 ? p.keep : p.accent))
            .padding(6)
            .frame(width: 117, height: 129)
            .background(selected < 0 ? p.dangerSurface : (selected > 0 ? p.keepSurface : p.background),
                        in: RoundedRectangle(cornerRadius: 11))
            .offset(x: phase * 53)
            .rotationEffect(.degrees(Double(phase * 9)))
        }
        .frame(height: 172)
        .accessibilityHidden(true)
    }

    private var left: some View {
        Button { selected = -1; replay += 1 } label: {
            SwipeCapsuleLabel(title: "На удаление", icon: "arrow.left", foreground: p.danger, background: p.dangerSurface)
                .frame(maxWidth: .infinity)
        }.buttonStyle(.plain)
        .accessibilityHint("Показать добавление в очередь")
    }

    private var right: some View {
        Button { selected = 1; replay += 1 } label: {
            SwipeCapsuleLabel(title: "Оставить", icon: "arrow.right", foreground: p.keep, background: p.keepSurface)
                .frame(maxWidth: .infinity)
        }.buttonStyle(.plain)
        .accessibilityHint("Показать свайп вправо")
    }

    private func demonstrate(_ direction: Int) async {
        withAnimation(.easeInOut(duration: 0.27)) { phase = CGFloat(direction) }
        guard await wait(0.55) else { return }
        withAnimation(.easeOut(duration: 0.22)) { phase = 0 }
    }

    private func wait(_ seconds: Double) async -> Bool {
        do {
            try await Task.sleep(nanoseconds: UInt64(seconds * 1_000_000_000))
            return !Task.isCancelled
        } catch { return false }
    }
}
