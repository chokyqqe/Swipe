import Combine
import Foundation
@preconcurrency import Photos
import PhotosUI
import UIKit

private actor SwipePersistenceWriter {
    let store: SwipeStateStore
    var lastWrite: UInt64 = 0
    var preserveCorrupt: Bool

    init(store: SwipeStateStore, preserveCorrupt: Bool) {
        self.store = store
        self.preserveCorrupt = preserveCorrupt
    }

    func write(_ state: SwipeSavedState, revision: UInt64) throws {
        guard revision > lastWrite else { return }
        try store.write(state, preservingCorrupt: preserveCorrupt)
        preserveCorrupt = false
        lastWrite = revision
    }
}

@MainActor final class SwipeLibraryModel: NSObject, ObservableObject, PHPhotoLibraryChangeObserver {
    let photos = SwipePhotoService()
    @Published private(set) var authorization: PHAuthorizationStatus
    @Published private(set) var card: SwipeAsset?
    @Published private(set) var queue: [SwipeAsset] = []
    @Published private(set) var hiddenQueueCount = 0
    @Published private(set) var remainingCount = 0
    @Published private(set) var reviewedCount = 0
    @Published private(set) var totalCount = 0
    @Published private(set) var catalogCount = 0
    @Published private(set) var albums: [String] = []
    @Published private(set) var isLoading = false
    @Published private(set) var isDeleting = false
    @Published private(set) var mediaRevision: Int = 0
    @Published private(set) var settings: SwipeSortSettings
    @Published var errorMessage: String?

    let supportsSizeSorting = false
    var canReview: Bool { !isLoading && !isDeleting && card != nil }
    var canUndo: Bool { !isLoading && !isDeleting && saved.review.canUndo(visible: visibleIDs) }

    private var saved: SwipeSavedState
    private let writer: SwipePersistenceWriter?
    private var stateRevision: UInt64 = 0
    private var reloadTask: Task<Void, Never>?
    private var sortTask: Task<Void, Never>?
    private var catalogRevision: UInt64 = 0
    private var sortRevision: UInt64 = 0
    private var observerRegistered = false
    private var requestingPermission = false

    private var catalog: [SwipeAsset] = []
    private var byID: [String: SwipeAsset] = [:]
    private var visibleIDs: Set<String> = []
    private var deck: [String] = []
    private var deckIndex: [String: Int] = [:]
    private var remaining: Set<String> = []
    private var cursor = 0
    private var preferred: String?
    private var thumbnailTarget: CGSize?

    override convenience init() { self.init(store: SwipeStateStore()) }

    init(store: SwipeStateStore) {
        let initial: SwipeSavedState
        let saveEnabled: Bool
        var preserveCorrupt = false
        var notice: String?
        switch store.read() {
        case .fresh:
            initial = SwipeSavedState()
            saveEnabled = true
        case .loaded(let state):
            initial = state
            saveEnabled = true
        case .recovered:
            initial = SwipeSavedState()
            saveEnabled = true
            preserveCorrupt = true
            notice = "Прежний прогресс не удалось прочитать. Swipe начнёт новый просмотр, не трогая фото."
        case .unavailable:
            initial = SwipeSavedState()
            saveEnabled = false
            notice = "Прежний прогресс недоступен. Новые решения сохранятся только до закрытия Swipe."
        }
        self.saved = initial
        var settings = initial.settings
        if settings.mode == .size { settings.mode = .date; settings.ascending = false }
        self.settings = settings
        self.saved.settings = settings
        self.authorization = PHPhotoLibrary.authorizationStatus(for: .readWrite)
        self.writer = saveEnabled ? SwipePersistenceWriter(store: store, preserveCorrupt: preserveCorrupt) : nil
        super.init()
        self.errorMessage = notice
    }

    deinit {
        reloadTask?.cancel()
        sortTask?.cancel()
        if observerRegistered { PHPhotoLibrary.shared().unregisterChangeObserver(self) }
    }

    /// Call from the app when its scene becomes active and on a user retry.
    func activate() {
        let status = PHPhotoLibrary.authorizationStatus(for: .readWrite)
        let changed = authorization != status
        authorization = status
        guard SwipePhotoService.canRead(status) else {
            if observerRegistered {
                PHPhotoLibrary.shared().unregisterChangeObserver(self)
                observerRegistered = false
            }
            clearCatalog()
            return
        }
        if !observerRegistered {
            PHPhotoLibrary.shared().register(self)
            observerRegistered = true
        }
        if changed { clearCatalog() }
        else if reloadTask != nil { return }
        reload()
    }

    func refresh() { activate() }

    func requestAccess() async {
        guard authorization == .notDetermined, !requestingPermission else { activate(); return }
        requestingPermission = true
        _ = await withCheckedContinuation { (continuation: CheckedContinuation<PHAuthorizationStatus, Never>) in
            PHPhotoLibrary.requestAuthorization(for: .readWrite) { status in continuation.resume(returning: status) }
        }
        requestingPermission = false
        activate()
    }

    func presentLimitedPicker(from presenter: UIViewController) {
        guard authorization == .limited else { return }
        PHPhotoLibrary.shared().presentLimitedLibraryPicker(from: presenter, completionHandler: { [weak self] _ in
            Task { @MainActor in self?.refresh() }
        })
    }

    nonisolated func photoLibraryDidChange(_ changeInstance: PHChange) {
        Task { @MainActor [weak self] in
            guard let self else { return }
            if self.authorization == .limited { self.clearCatalog() }
            self.reloadTask?.cancel()
            self.reloadTask = nil
            self.activate()
        }
    }

    func updateSort(_ next: SwipeSortSettings) {
        var safe = next
        if safe.mode == .size { safe.mode = .date; safe.ascending = false }
        if let name = safe.album, !albums.contains(name) { safe.album = nil }
        guard settings != safe else { return }
        settings = safe
        saved.settings = safe
        persist()
        if reloadTask == nil { rebuildDeck(resetPosition: true) }
    }

    func reshuffle() {
        var next = settings
        next.mode = .random
        let newSeed = UInt64.random(in: .min ... .max)
        next.seed = newSeed == next.seed ? newSeed &+ 1 : newSeed
        updateSort(next)
    }

    func decide(_ decision: SwipeDecision, expectedID: String? = nil) {
        guard canReview, let id = card?.id, expectedID == nil || expectedID == id else { return }
        // Recheck permission to avoid accepting a decision after the visible selection was withdrawn.
        guard SwipePhotoService.canRead(PHPhotoLibrary.authorizationStatus(for: .readWrite)) else {
            activate()
            return
        }
        guard saved.review.decide(id: id, as: decision) else { return }
        remaining.remove(id)
        preferred = nil
        persist()
        present()
    }

    func undo() {
        guard canUndo, let id = saved.review.undo(visible: visibleIDs) else { return }
        updateRemaining(id)
        preferred = remaining.contains(id) ? id : nil
        persist()
        present()
    }

    func restore(_ id: String) {
        guard !isDeleting, visibleIDs.contains(id), saved.review.restore(id: id) else { return }
        updateRemaining(id)
        persist()
        present()
    }

    /// Call only from the UI's explicit queue-deletion action, never from a gesture.
    func delete(_ ids: [String]) async {
        guard !isDeleting, !isLoading else { return }
        let selected = Set(ids)
        guard !selected.isEmpty else { return }
        let permitted = selected.filter { byID[$0]?.canDelete == true && saved.review.decisions[$0] == .queue }
        guard permitted.count == selected.count else {
            errorMessage = "Некоторые файлы больше нельзя удалить. Очередь не изменилась."
            return
        }
        isDeleting = true
        errorMessage = nil
        defer { isDeleting = false }
        do {
            let committed = try await photos.deleteCurrent(ids: Array(permitted))
            guard !committed.isEmpty else { return }
            if saved.review.confirmDeleted(committed) > 0 { persist() }
            // Never briefly display committed deletions as unreviewed while PhotoKit reloads.
            catalog.removeAll { committed.contains($0.id) }
            visibleIDs.subtract(committed)
            for id in committed { byID[id] = nil; remaining.remove(id) }
            present()
            reload()
        } catch SwipePhotoError.cancelled {
            // A cancelled OS confirmation leaves every decision untouched.
        } catch is CancellationError {
            // A task was cancelled prior to submitting anything to PhotoKit.
        } catch {
            errorMessage = (error as? SwipePhotoError)?.errorDescription ?? "Ошибка PhotoKit. Очередь сохранена."
        }
    }

    /// Optional cache hint from a view, measured in physical pixels.
    func setThumbnailPreheatSize(_ size: CGSize?) {
        thumbnailTarget = size
        preheatNext()
    }

    private func updateRemaining(_ id: String) {
        guard let index = deckIndex[id], visibleIDs.contains(id) else { return }
        if saved.review.decisions[id] == nil {
            remaining.insert(id)
            cursor = min(cursor, index)
        } else {
            remaining.remove(id)
        }
    }

    private func persist() {
        guard let writer else { return }
        stateRevision &+= 1
        let revision = stateRevision
        let snapshot = saved
        Task { [weak self] in
            do {
                try await writer.write(snapshot, revision: revision)
            } catch {
                if let self, self.stateRevision == revision {
                    self.errorMessage = "Не удалось сохранить прогресс на устройстве."
                }
            }
        }
    }

    private func clearCatalog() {
        reloadTask?.cancel()
        sortTask?.cancel()
        reloadTask = nil
        sortTask = nil
        catalogRevision &+= 1
        sortRevision &+= 1
        photos.clearCache()
        mediaRevision &+= 1
        catalog = []
        byID = [:]
        visibleIDs = []
        deck = []
        deckIndex = [:]
        remaining = []
        albums = []
        cursor = 0
        preferred = nil
        catalogCount = 0
        isLoading = false
        // Do not expose persisted IDs or queue item counts when authorization is wholly absent.
        present()
    }

    private func reload() {
        let status = PHPhotoLibrary.authorizationStatus(for: .readWrite)
        guard SwipePhotoService.canRead(status) else { activate(); return }
        reloadTask?.cancel()
        sortTask?.cancel()
        catalogRevision &+= 1
        sortRevision &+= 1
        let revision = catalogRevision
        isLoading = true
        reloadTask = Task { [weak self] in
            let work = Task.detached(priority: .userInitiated) { try SwipePhotoService.catalog() }
            do {
                let rows = try await withTaskCancellationHandler(operation: { try await work.value },
                                                                onCancel: { work.cancel() })
                guard let self, !Task.isCancelled, self.catalogRevision == revision else { return }
                self.reloadTask = nil
                let current = PHPhotoLibrary.authorizationStatus(for: .readWrite)
                guard current == status else { self.activate(); return }
                self.photos.clearCache()
                self.mediaRevision &+= 1
                self.catalog = rows
                self.catalogCount = rows.count
                self.byID = Dictionary(rows.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
                self.visibleIDs = Set(self.byID.keys)
                self.albums = Array(Set(rows.flatMap(\.albumNames))).sorted {
                    let order = $0.localizedCaseInsensitiveCompare($1)
                    return order == .orderedSame ? $0 < $1 : order == .orderedAscending
                }
                self.rebuildDeck(resetPosition: false)
            } catch {
                guard let self, !Task.isCancelled, self.catalogRevision == revision else { return }
                self.reloadTask = nil
                self.isLoading = false
                if !SwipePhotoService.canRead(PHPhotoLibrary.authorizationStatus(for: .readWrite)) {
                    self.activate()
                } else {
                    self.errorMessage = "Не удалось прочитать медиатеку."
                }
            }
        }
    }

    private func rebuildDeck(resetPosition: Bool) {
        sortTask?.cancel()
        sortRevision &+= 1
        let revision = sortRevision
        isLoading = true
        var effective = settings
        if let name = effective.album, !albums.contains(name) { effective.album = nil }
        let settings = effective
        let rows = catalog
        let previousID = resetPosition ? nil : card?.id
        sortTask = Task { [weak self] in
            let work = Task.detached(priority: .userInitiated) { SwipeAssetOrdering.sorted(rows, by: settings).map(\.id) }
            let deck = await withTaskCancellationHandler(operation: { await work.value }, onCancel: { work.cancel() })
            guard let self, !Task.isCancelled, self.sortRevision == revision else { return }
            self.sortTask = nil
            self.deck = deck
            self.deckIndex = Dictionary(deck.enumerated().map { ($0.element, $0.offset) }, uniquingKeysWith: min)
            self.remaining = Set(deck.filter { self.saved.review.decisions[$0] == nil })
            self.preferred = previousID.flatMap { self.remaining.contains($0) ? $0 : nil }
            self.cursor = 0
            self.isLoading = false
            self.present()
        }
    }

    private func present() {
        while cursor < deck.count, !remaining.contains(deck[cursor]) { cursor += 1 }
        let next = preferred ?? (cursor < deck.count ? deck[cursor] : nil)
        card = next.flatMap { byID[$0] }
        totalCount = deck.count
        remainingCount = remaining.count
        reviewedCount = max(0, totalCount - remainingCount)
        queue = saved.review.queueIDs.compactMap { byID[$0] }
        hiddenQueueCount = SwipePhotoService.canRead(authorization) ? max(0, saved.review.queueIDs.count - queue.count) : 0
        preheatNext()
    }

    private func preheatNext() {
        guard let size = thumbnailTarget, !isLoading else { photos.clearCache(); return }
        var upcoming: [SwipeAsset] = []
        if let card { upcoming.append(card) }
        for index in cursor..<deck.count {
            if upcoming.count >= 3 { break }
            let id = deck[index]
            if id != card?.id, remaining.contains(id), let asset = byID[id] { upcoming.append(asset) }
        }
        photos.preheat(upcoming, targetSize: size)
    }
}
