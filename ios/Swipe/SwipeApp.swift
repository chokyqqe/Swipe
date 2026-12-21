import SwiftUI

@main
@MainActor
struct SwipeApp: App {
    @StateObject private var library = SwipeLibraryModel()

    var body: some Scene {
        WindowGroup {
            SwipeGalleryView(model: library)
        }
    }
}
