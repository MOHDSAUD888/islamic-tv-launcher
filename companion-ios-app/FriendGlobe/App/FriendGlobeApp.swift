import SwiftUI
import UIKit

final class FriendGlobeAppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        let deps = AppDependencies.shared
        deps.locationManager.registerBackgroundTask()
        if launchOptions?[.location] != nil || deps.sessionStore.loadProfile()?.isSharingLocation == true {
            deps.locationManager.handleAppLaunchFromLocation()
        }
        return true
    }
}

@main
struct FriendGlobeApp: App {
    @UIApplicationDelegateAdaptor(FriendGlobeAppDelegate.self) private var appDelegate
    @StateObject private var viewModel = AppViewModel(dependencies: AppDependencies.shared)

    var body: some Scene {
        WindowGroup {
            RootView(viewModel: viewModel)
        }
    }
}
