import AVFoundation
import Foundation
@preconcurrency import Photos
import UIKit

enum SwipePhotoError: LocalizedError {
    case permission, unavailable, cloud, unsupported, notDeleted, cancelled
    var errorDescription: String? {
        switch self {
        case .permission: return "Swipe больше не видит медиатеку. Проверьте доступ к фото в настройках."
        case .unavailable: return "Файл недоступен. Возможно, он удалён или больше не входит в выбранные фото."
        case .cloud: return "Этот файл пока только в iCloud. Откройте его в приложении «Фото», чтобы загрузить, затем вернитесь в Swipe."
        case .unsupported: return "«Фото» не разрешает удалить этот файл. Очередь сохранена."
        case .notDeleted: return "«Фото» не подтвердило удаление. Очередь сохранена."
        case .cancelled: return "Операция отменена."
        }
    }
}

/// Arbitrates PhotoKit's callback, a Swift task cancellation and a late request ID.
/// The continuation is resumed exactly once, even if PhotoKit calls back before returning its ID.
private final class SwipePhotoRequest<Value>: @unchecked Sendable {
    private let lock = NSLock()
    private let cancelID: @Sendable (PHImageRequestID) -> Void
    private var continuation: CheckedContinuation<Value, Error>?
    private var requestID: PHImageRequestID?
    private var timeout: Task<Void, Never>?
    private var finished = false
    private var cancelled = false

    init(cancelID: @escaping @Sendable (PHImageRequestID) -> Void) { self.cancelID = cancelID }

    func install(_ continuation: CheckedContinuation<Value, Error>) -> Bool {
        lock.lock()
        let accepted = !finished
        if accepted { self.continuation = continuation }
        lock.unlock()
        if !accepted { continuation.resume(throwing: CancellationError()) }
        return accepted
    }

    func attach(_ id: PHImageRequestID) {
        guard id != PHInvalidImageRequestID else { finish(.failure(SwipePhotoError.unavailable)); return }
        lock.lock()
        let stop = cancelled
        if !finished { requestID = id }
        lock.unlock()
        if stop { cancelID(id) }
    }

    func armTimeout(seconds: UInt64) {
        let timer = Task.detached { [weak self] in
            do { try await Task.sleep(nanoseconds: seconds * 1_000_000_000) }
            catch { return }
            self?.finish(.failure(SwipePhotoError.unavailable), cancelRequest: true)
        }
        lock.lock()
        let stop = finished
        if !stop { timeout = timer }
        lock.unlock()
        if stop { timer.cancel() }
    }

    func finish(_ result: Result<Value, Error>, cancelRequest: Bool = false) {
        lock.lock()
        guard !finished else { lock.unlock(); return }
        finished = true
        cancelled = cancelRequest
        let waiting = continuation
        let id = requestID
        let timer = timeout
        continuation = nil
        requestID = nil
        timeout = nil
        lock.unlock()
        timer?.cancel()
        waiting?.resume(with: result)
        if cancelRequest, let id { cancelID(id) }
    }

    func cancel() {
        finish(.failure(CancellationError()), cancelRequest: true)
    }
}

/// Only visible PhotoKit assets are read. Image and video requests fetch at most one selected asset.
@MainActor final class SwipePhotoService {
    private let manager = PHCachingImageManager()
    private var cached: (assets: [PHAsset], size: CGSize, mode: PHImageContentMode, options: PHImageRequestOptions)?

    static func canRead(_ status: PHAuthorizationStatus) -> Bool { status == .authorized || status == .limited }

    nonisolated static func catalog() throws -> [SwipeAsset] {
        let status = PHPhotoLibrary.authorizationStatus(for: .readWrite)
        guard status == .authorized || status == .limited else { throw SwipePhotoError.permission }
        let options = PHFetchOptions()
        options.includeHiddenAssets = false
        options.predicate = NSPredicate(format: "mediaType == %d OR mediaType == %d",
            PHAssetMediaType.image.rawValue, PHAssetMediaType.video.rawValue)
        let assets = PHAsset.fetchAssets(with: options)
        var memberships: [String: [String]] = [:]
        // Limited PhotoKit access does not give access to the user's regular albums.
        if status == .authorized {
            let albums = PHAssetCollection.fetchAssetCollections(with: .album, subtype: .albumRegular, options: nil)
            for index in 0..<albums.count {
                try Task.checkCancellation()
                let album = albums.object(at: index)
                guard let name = album.localizedTitle?.trimmingCharacters(in: .whitespacesAndNewlines), !name.isEmpty else { continue }
                let members = PHAsset.fetchAssets(in: album, options: options)
                for offset in 0..<members.count {
                    if offset.isMultiple(of: 128) { try Task.checkCancellation() }
                    let id = autoreleasepool { members.object(at: offset).localIdentifier }
                    if memberships[id]?.contains(name) != true { memberships[id, default: []].append(name) }
                }
            }
        }
        var rows: [SwipeAsset] = []
        rows.reserveCapacity(assets.count)
        for start in stride(from: 0, to: assets.count, by: 256) {
            try Task.checkCancellation()
            autoreleasepool {
                for offset in start..<min(start + 256, assets.count) {
                    let asset = assets.object(at: offset)
                    let names = (memberships[asset.localIdentifier] ?? []).sorted {
                        let order = $0.localizedCaseInsensitiveCompare($1)
                        return order == .orderedSame ? $0 < $1 : order == .orderedAscending
                    }
                    // Don't load the originals just to infer a byte size, and don't use undocumented KVC.
                    rows.append(SwipeAsset(id: asset.localIdentifier, date: asset.creationDate,
                        isVideo: asset.mediaType == .video, isScreenshot: asset.mediaSubtypes.contains(.photoScreenshot),
                        album: names.first, duration: asset.duration, width: asset.pixelWidth, height: asset.pixelHeight,
                        albumNames: names, canDelete: asset.canPerform(.delete)))
                }
            }
        }
        return rows
    }

    func image(for asset: SwipeAsset, targetSize: CGSize, contentMode: PHImageContentMode = .aspectFit,
               allowNetwork: Bool = false, onProgress: (@Sendable (Double) -> Void)? = nil) async throws -> UIImage {
        try Task.checkCancellation()
        let photo = try resolve(asset.id)
        let options = imageOptions(allowNetwork: allowNetwork)
        if let onProgress {
            options.progressHandler = { progress, _, _, _ in onProgress(progress) }
        }
        let request = SwipePhotoRequest<UIImage>(cancelID: cancellation())
        let image: UIImage = try await withTaskCancellationHandler(operation: {
            try await withCheckedThrowingContinuation { continuation in
                guard request.install(continuation) else { return }
                request.armTimeout(seconds: allowNetwork ? 60 : 15)
                let id = manager.requestImage(for: photo, targetSize: bounded(targetSize),
                                              contentMode: contentMode, options: options) { @Sendable image, info in
                    if Self.bool(PHImageCancelledKey, in: info) {
                        request.finish(.failure(CancellationError()))
                    } else if Self.bool(PHImageResultIsDegradedKey, in: info) && info?[PHImageErrorKey] == nil
                                && (allowNetwork || !Self.bool(PHImageResultIsInCloudKey, in: info)) {
                        return
                    } else if let image {
                        request.finish(.success(image))
                    } else {
                        request.finish(.failure(Self.photoError(info)))
                    }
                }
                request.attach(id)
            }
        }, onCancel: { request.cancel() })
        try Task.checkCancellation()
        return image
    }

    func playerItem(for asset: SwipeAsset, allowNetwork: Bool = false,
                    onProgress: (@Sendable (Double) -> Void)? = nil) async throws -> AVPlayerItem {
        try Task.checkCancellation()
        guard asset.isVideo else { throw SwipePhotoError.unavailable }
        let photo = try resolve(asset.id)
        let options = PHVideoRequestOptions()
        options.isNetworkAccessAllowed = allowNetwork
        options.deliveryMode = .automatic
        if let onProgress {
            options.progressHandler = { progress, _, _, _ in onProgress(progress) }
        }
        let request = SwipePhotoRequest<AVPlayerItem>(cancelID: cancellation())
        let item: AVPlayerItem = try await withTaskCancellationHandler(operation: {
            try await withCheckedThrowingContinuation { continuation in
                guard request.install(continuation) else { return }
                request.armTimeout(seconds: allowNetwork ? 90 : 25)
                let id = manager.requestPlayerItem(forVideo: photo, options: options) { @Sendable item, info in
                    if Self.bool(PHImageCancelledKey, in: info) {
                        request.finish(.failure(CancellationError()))
                    } else if let item {
                        request.finish(.success(item))
                    } else {
                        request.finish(.failure(Self.photoError(info)))
                    }
                }
                request.attach(id)
            }
        }, onCancel: { request.cancel() })
        try Task.checkCancellation()
        return item
    }

    /// Preflight and commit only the exact currently visible queued identifiers.
    /// Unavailable IDs remain in the queue; no change is inferred from absence alone.
    func deleteCurrent(ids: [String]) async throws -> Set<String> {
        guard Self.canRead(PHPhotoLibrary.authorizationStatus(for: .readWrite)) else { throw SwipePhotoError.permission }
        try Task.checkCancellation()
        let requested = Set(ids)
        guard !requested.isEmpty else { return [] }
        let options = PHFetchOptions()
        options.includeHiddenAssets = false
        let fetched = PHAsset.fetchAssets(withLocalIdentifiers: Array(requested), options: options)
        var photos: [PHAsset] = []
        for index in 0..<fetched.count {
            let photo = fetched.object(at: index)
            if requested.contains(photo.localIdentifier) && !photo.isHidden && photo.canPerform(.delete) { photos.append(photo) }
        }
        guard !photos.isEmpty else {
            throw fetched.count == 0 ? SwipePhotoError.unavailable : SwipePhotoError.unsupported
        }
        // Abort a mixed batch, rather than silently deleting a different subset from the UI.
        guard photos.count == requested.count else {
            throw fetched.count != requested.count ? SwipePhotoError.unavailable : SwipePhotoError.unsupported
        }
        let exactPhotos = photos
        let submitted = Set(exactPhotos.map(\.localIdentifier))
        try Task.checkCancellation()
        return try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Set<String>, Error>) in
            PHPhotoLibrary.shared().performChanges({
                PHAssetChangeRequest.deleteAssets(exactPhotos as NSArray)
            }, completionHandler: { success, error in
                if success {
                    continuation.resume(returning: submitted)
                } else if let photosError = error as? PHPhotosError, photosError.code == .userCancelled {
                    continuation.resume(throwing: SwipePhotoError.cancelled)
                } else {
                    continuation.resume(throwing: SwipePhotoError.notDeleted)
                }
            })
        }
    }

    /// Disk/network originals are never prefetched. At most three local thumbnails are cached.
    func preheat(_ candidates: [SwipeAsset], targetSize: CGSize, contentMode: PHImageContentMode = .aspectFit) {
        guard Self.canRead(PHPhotoLibrary.authorizationStatus(for: .readWrite)) else { clearCache(); return }
        let size = bounded(targetSize)
        let ids = candidates.prefix(3).map(\.id)
        if let cached, Set(cached.assets.map(\.localIdentifier)) == Set(ids), cached.size == size, cached.mode == contentMode {
            return
        }
        clearCache()
        guard !ids.isEmpty else { return }
        let fetched = PHAsset.fetchAssets(withLocalIdentifiers: ids, options: nil)
        let assets = (0..<fetched.count).map { fetched.object(at: $0) }
        let options = imageOptions(allowNetwork: false)
        manager.startCachingImages(for: assets, targetSize: size, contentMode: contentMode, options: options)
        cached = (assets, size, contentMode, options)
    }

    func clearCache() {
        if let cached { manager.stopCachingImages(for: cached.assets, targetSize: cached.size, contentMode: cached.mode, options: cached.options) }
        cached = nil
    }

    private func resolve(_ id: String) throws -> PHAsset {
        guard Self.canRead(PHPhotoLibrary.authorizationStatus(for: .readWrite)) else { throw SwipePhotoError.permission }
        let options = PHFetchOptions()
        options.includeHiddenAssets = false
        guard let asset = PHAsset.fetchAssets(withLocalIdentifiers: [id], options: options).firstObject,
              asset.localIdentifier == id, !asset.isHidden else { throw SwipePhotoError.unavailable }
        return asset
    }

    private func bounded(_ target: CGSize) -> CGSize {
        func dimension(_ x: CGFloat) -> CGFloat { x.isFinite ? min(3_072, max(1, ceil(x))) : 512 }
        return CGSize(width: dimension(target.width), height: dimension(target.height))
    }

    private func imageOptions(allowNetwork: Bool) -> PHImageRequestOptions {
        let options = PHImageRequestOptions()
        options.isSynchronous = false
        options.isNetworkAccessAllowed = allowNetwork
        options.deliveryMode = .highQualityFormat
        options.resizeMode = .exact
        options.version = .current
        return options
    }

    private func cancellation() -> @Sendable (PHImageRequestID) -> Void {
        { [weak self] id in
            Task { @MainActor in self?.manager.cancelImageRequest(id) }
        }
    }

    nonisolated private static func bool(_ key: String, in info: [AnyHashable: Any]?) -> Bool {
        (info?[key] as? NSNumber)?.boolValue == true
    }

    nonisolated private static func photoError(_ info: [AnyHashable: Any]?) -> SwipePhotoError {
        let error = info?[PHImageErrorKey] as? NSError
        if bool(PHImageResultIsInCloudKey, in: info) || error?.domain == NSURLErrorDomain ||
            (error as? PHPhotosError)?.code == .networkAccessRequired {
            return .cloud
        }
        return .unavailable
    }
}
