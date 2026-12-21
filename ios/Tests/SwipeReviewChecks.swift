import Foundation

@main struct SwipeReviewChecks {
    static func main() throws {
        try stateAndStore()
        sorting()
        print("Swipe iOS pure review checks passed: gesture/undo, queue commit guards, persistence/recovery, filtering, stable sort/shuffle.")
    }

    static func stateAndStore() throws {
        var state = SwipeReviewState()
        let visible: Set<String> = ["a", "b", "c", "d"]
        precondition(!state.decide(id: "", as: .queue))
        precondition(!state.decide(id: "bad\n", as: .queue))
        precondition(state.decide(id: "a", as: .keep))
        precondition(!state.decide(id: "a", as: .queue))
        precondition(state.decide(id: "b", as: .queue))
        precondition(state.decide(id: "c", as: .queue))
        precondition(state.decide(id: "d", as: .queue))
        precondition(state.queueIDs == ["b", "c", "d"])
        let beforeCancelledTransaction = state
        precondition(state.confirmDeleted([]) == 0 && state == beforeCancelledTransaction)
        precondition(state.confirmDeleted(["unknown", "a"]) == 0 && state == beforeCancelledTransaction)
        precondition(state.undo(visible: ["b"]) == "b" && state.queueIDs == ["c", "d"])
        precondition(state.decide(id: "b", as: .queue))
        precondition(state.restore(id: "c"))
        precondition(!state.restore(id: "a"))
        precondition(state.undo(visible: visible) == "c")
        precondition(state.confirmDeleted(["b"]) == 1)
        precondition(state.decisions["b"] == nil && !state.canUndo(visible: ["b"]))
        precondition(state.queueIDs == ["d", "c"])
        precondition(state.canUndo(visible: visible))

        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        let path = dir.appendingPathComponent("review.json")
        defer { try? FileManager.default.removeItem(at: dir) }
        let store = SwipeStateStore(url: path)
        guard case .fresh = store.read() else { preconditionFailure("new store") }
        let settings = SwipeSortSettings(mode: .random, ascending: true, filter: .video, album: "Trips", month: nil, seed: 123)
        let snapshot = SwipeSavedState(review: state, settings: settings)
        try store.write(snapshot)
        guard case .loaded(let saved) = store.read() else { preconditionFailure("persisted state") }
        precondition(saved == snapshot)
        var corrupt = snapshot
        corrupt.version = 2
        try JSONEncoder().encode(corrupt).write(to: path, options: .atomic)
        guard case .unavailable = store.read() else { preconditionFailure("a future schema must not be reset") }
        let broken = Data("{not json".utf8)
        try broken.write(to: path, options: .atomic)
        guard case .recovered = store.read() else { preconditionFailure("malformed data must not crash") }
        try store.write(snapshot, preservingCorrupt: true)
        let savedCorrupt = try FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)
            .filter { $0.lastPathComponent.hasPrefix("review-recovery-") }
        let originalBytes = try Data(contentsOf: savedCorrupt[0])
        precondition(savedCorrupt.count == 1 && originalBytes == broken)
    }

    static func sorting() {
        let early = Date(timeIntervalSince1970: 1_704_067_200)  // Jan 1 2024 UTC
        let late = Date(timeIntervalSince1970: 1_706_745_600)   // Feb 1 2024 UTC
        func asset(_ id: String, _ date: Date? = nil, _ video: Bool = false, _ screenshot: Bool = false,
                   _ size: Int64? = nil, _ album: String? = nil, additional: [String] = []) -> SwipeAsset {
            SwipeAsset(id: id, date: date, isVideo: video, isScreenshot: screenshot, album: album,
                       duration: 0, width: 640, height: 480, sizeBytes: size, albumNames: additional)
        }
        let rows = [
            asset("x"), asset("b", early, true, false, 30, "Папка"),
            asset("a", early, false, true, 20, "папка", additional: ["Февраль"]),
            asset("c", late, false, false, 10, "Альбом")
        ]
        var settings = SwipeSortSettings()
        func order(_ input: [SwipeAsset]) -> [String] { SwipeAssetOrdering.sorted(input, by: settings).map(\.id) }
        precondition(order(rows) == ["c", "a", "b", "x"])
        settings.ascending = true
        precondition(order(rows) == ["a", "b", "c", "x"])
        settings.mode = .size
        precondition(order(rows) == ["c", "a", "b", "x"])
        settings.ascending = false
        precondition(order(rows) == ["b", "a", "c", "x"])
        settings.mode = .album
        precondition(order(rows) == ["a", "b", "c", "x"])
        settings.album = "Февраль"
        precondition(order(rows) == ["a"])
        settings.album = nil
        settings.mode = .type
        precondition(order(rows) == ["b", "c", "a", "x"])
        settings.filter = .screenshot
        precondition(order(rows) == ["a"])
        settings.filter = .video
        precondition(order(rows) == ["b"])
        settings.filter = .all
        settings.month = early
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = TimeZone(secondsFromGMT: 0)!
        precondition(SwipeAssetOrdering.sorted(rows, by: settings, calendar: utc).map(\.id) == ["b", "a"])
        settings.month = nil
        settings.mode = .random
        settings.seed = 2_020
        let many = (0..<2500).map { asset("photo-\($0)") }
        let perm = order(many)
        precondition(perm == order(Array(many.reversed())))
        let subset = many.enumerated().filter { $0.offset.isMultiple(of: 3) }.map(\.element)
        let subsetIDs = Set(subset.map(\.id))
        precondition(perm.filter(subsetIDs.contains) == order(subset))
        settings.seed += 1
        precondition(perm != order(many))
        precondition(Set(perm) == Set(many.map(\.id)))
    }
}
