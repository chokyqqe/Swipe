import Foundation

enum SwipeDecision: String, Codable, Sendable { case keep, queue }

enum SwipeSortMode: String, CaseIterable, Codable, Sendable { case date, size, type, album, random }
enum SwipeFilter: String, CaseIterable, Codable, Sendable { case all, photo, video, screenshot }

struct SwipeSortSettings: Codable, Equatable, Sendable {
    var mode: SwipeSortMode = .date
    var ascending = false
    var filter: SwipeFilter = .all
    var album: String?
    var month: Date?
    var seed: UInt64 = .random(in: .min ... .max)
}

/// In-memory catalog metadata only (never persisted). PhotoKit IDs are opaque.
struct SwipeAsset: Identifiable, Equatable, Sendable {
    let id: String
    let date: Date?
    let isVideo: Bool
    let isScreenshot: Bool
    let album: String?
    let duration: TimeInterval
    let width: Int
    let height: Int
    var sizeBytes: Int64? = nil
    // One asset can belong to more than one regular album. 'album' above is its deterministic primary label.
    var albumNames: [String] = []
    var canDelete = true
}

enum SwipeAssetOrdering {
    static func sorted(_ rows: [SwipeAsset], by settings: SwipeSortSettings, calendar: Calendar = .current) -> [SwipeAsset] {
        let month = settings.month.flatMap { calendar.dateInterval(of: .month, for: $0) }
        let selected = rows.filter { a in
            if let name = settings.album, a.album != name && !a.albumNames.contains(name) { return false }
            if let month {
                guard let date = a.date, date >= month.start, date < month.end else { return false }
            }
            switch settings.filter {
            case .all: return true
            case .photo: return !a.isVideo
            case .video: return a.isVideo
            case .screenshot: return a.isScreenshot && !a.isVideo
            }
        }
        if settings.mode == .random {
            let ranked: [(asset: SwipeAsset, rank: UInt64)] = selected.map { a in
                (asset: a, rank: priority(a.id, settings.seed))
            }
            let ordered = ranked.sorted { lhs, rhs in
                if lhs.rank == rhs.rank { return lhs.asset.id < rhs.asset.id }
                return lhs.rank < rhs.rank
            }
            return ordered.map { $0.asset }
        }
        return selected.sorted { a, b in
            let primary: ComparisonResult
            switch settings.mode {
            case .date: primary = compare(a.date, b.date, ascending: settings.ascending)
            case .size: primary = compare(a.sizeBytes.flatMap { $0 >= 0 ? $0 : nil }, b.sizeBytes.flatMap { $0 >= 0 ? $0 : nil }, ascending: settings.ascending)
            case .type: primary = compare(a.isVideo ? 1 : 0, b.isVideo ? 1 : 0, ascending: settings.ascending)
            case .album:
                primary = compare(a.album?.folding(options: [.caseInsensitive], locale: Locale(identifier: "ru")), b.album?.folding(options: [.caseInsensitive], locale: Locale(identifier: "ru")), ascending: settings.ascending)
            case .random: primary = .orderedSame
            }
            if primary != .orderedSame { return primary == .orderedAscending }
            let newest = compare(a.date, b.date, ascending: false)
            return newest == .orderedSame ? a.id < b.id : newest == .orderedAscending
        }
    }

    private static func compare<T: Comparable>(_ a: T?, _ b: T?, ascending: Bool) -> ComparisonResult {
        guard let a else { return b == nil ? .orderedSame : .orderedDescending }
        guard let b else { return .orderedAscending }
        guard a != b else { return .orderedSame }
        return (a < b) == ascending ? .orderedAscending : .orderedDescending
    }

    // Stable, non-security-related sorting priority: independent of iteration order/subset.
    private static func priority(_ id: String, _ seed: UInt64) -> UInt64 {
        var h = seed ^ 0xcbf29ce484222325
        for byte in id.utf8 { h = (h ^ UInt64(byte)) &* 0x100000001b3 }
        h = (h ^ (h >> 30)) &* 0xbf58476d1ce4e5b9
        h = (h ^ (h >> 27)) &* 0x94d049bb133111eb
        return h ^ (h >> 31)
    }
}

struct SwipeReviewState: Codable, Equatable, Sendable {
    private struct Change: Codable, Equatable, Sendable {
        let id: String
        let before: SwipeDecision?
        let after: SwipeDecision?
    }
    private(set) var decisions: [String: SwipeDecision] = [:]
    private(set) var queueIDs: [String] = []
    private var history: [Change] = []
    private static let maxHistory = 2_000

    func canUndo(visible: Set<String>) -> Bool { history.contains { visible.contains($0.id) } }

    @discardableResult mutating func decide(id: String, as decision: SwipeDecision) -> Bool {
        guard Self.valid(id), decisions[id] == nil else { return false }
        apply(Change(id: id, before: nil, after: decision))
        return true
    }

    @discardableResult mutating func restore(id: String) -> Bool {
        guard decisions[id] == .queue else { return false }
        apply(Change(id: id, before: .queue, after: nil))
        return true
    }

    @discardableResult mutating func undo(visible: Set<String>) -> String? {
        guard let index = history.lastIndex(where: { visible.contains($0.id) }) else { return nil }
        let change = history.remove(at: index)
        guard decisions[change.id] == change.after else { return nil }
        set(change.id, to: change.before)
        return change.id
    }

    /// Only call with exact identifiers of an already-committed successful OS request.
    @discardableResult mutating func confirmDeleted(_ committed: Set<String>) -> Int {
        let removed = Set(committed.filter { decisions[$0] == .queue })
        guard !removed.isEmpty else { return 0 }
        for id in removed { decisions[id] = nil }
        queueIDs.removeAll { removed.contains($0) }
        history.removeAll { removed.contains($0.id) }
        return removed.count
    }

    private mutating func apply(_ change: Change) {
        set(change.id, to: change.after)
        if history.count >= Self.maxHistory { history.removeFirst(history.count - Self.maxHistory + 1) }
        history.append(change)
    }

    private mutating func set(_ id: String, to decision: SwipeDecision?) {
        if decisions[id] == .queue, decision != .queue { queueIDs.removeAll { $0 == id } }
        if decisions[id] != .queue, decision == .queue { queueIDs.append(id) }
        decisions[id] = decision
    }

    private static func valid(_ id: String) -> Bool {
        !id.isEmpty && id.utf8.count <= 512 && !id.unicodeScalars.contains { CharacterSet.controlCharacters.contains($0) }
    }

    /// Sanitize persisted metadata if validation rejects an ID or a corrupt undo chain.
    mutating func sanitize() {
        decisions = decisions.filter { Self.valid($0.key) }
        var seen: Set<String> = []
        queueIDs = queueIDs.filter { decisions[$0] == .queue && seen.insert($0).inserted }
        queueIDs += decisions.keys.filter { decisions[$0] == .queue && !seen.contains($0) }.sorted()
        guard history.count <= Self.maxHistory else { history.removeAll(); return }
        var copy = decisions
        for change in history.reversed() {
            let validChange = (change.before == nil && change.after != nil) || (change.before == .queue && change.after == nil)
            guard Self.valid(change.id), validChange, copy[change.id] == change.after else { history.removeAll(); return }
            copy[change.id] = change.before
        }
    }
}

struct SwipeSavedState: Codable, Equatable, Sendable {
    var version = 1
    var review = SwipeReviewState()
    var settings = SwipeSortSettings()
}

struct SwipeStateStore: Sendable {
    enum Read { case fresh, loaded(SwipeSavedState), recovered, unavailable }
    private struct Header: Decodable { let version: Int }
    let url: URL
    init(url: URL? = nil) {
        self.url = url ?? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Swipe", isDirectory: true).appendingPathComponent("review-v1.json")
    }

    func read() -> Read {
        do {
            let data = try Data(contentsOf: url)
            let decoder = JSONDecoder()
            // An unsupported future data version should not be overwritten.
            guard try decoder.decode(Header.self, from: data).version == 1 else { return .unavailable }
            var state = try decoder.decode(SwipeSavedState.self, from: data)
            state.review.sanitize()
            if let album = state.settings.album, album.isEmpty || album.count > 512 { state.settings.album = nil }
            return .loaded(state)
        } catch let error as NSError where error.domain == NSCocoaErrorDomain && error.code == NSFileReadNoSuchFileError {
            return .fresh
        } catch is DecodingError {
            return .recovered
        } catch {
            return .unavailable
        }
    }

    func write(_ state: SwipeSavedState, preservingCorrupt: Bool = false) throws {
        var folder = url.deletingLastPathComponent()
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        #if os(iOS)
        var resources = URLResourceValues()
        resources.isExcludedFromBackup = true
        try folder.setResourceValues(resources)
        #endif
        let data = try JSONEncoder().encode(state)
        if preservingCorrupt && FileManager.default.fileExists(atPath: url.path) {
            let aside = folder.appendingPathComponent("review-recovery-\(UUID().uuidString).json")
            try FileManager.default.copyItem(at: url, to: aside)
        }
        #if os(iOS)
        try data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        #else
        try data.write(to: url, options: .atomic)
        #endif
    }
}
