import SwiftUI

struct RootView: View {
    @ObservedObject var viewModel: AppViewModel
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        Group {
            if viewModel.pinState.mode != .unlocked {
                PinLockView(viewModel: viewModel)
            } else if viewModel.profile == nil || viewModel.editingProfile {
                OnboardingView(
                    viewModel: viewModel,
                    isEditing: viewModel.profile != nil
                )
            } else {
                DashboardView(viewModel: viewModel)
            }
        }
        .preferredColorScheme(.dark)
        .privacyOverlay()
        .onChange(of: scenePhase) { phase in
            switch phase {
            case .background:
                viewModel.lockApp()
            case .active:
                viewModel.refreshFromForeground()
            default:
                break
            }
        }
        .alert(
            "Enable Live Location",
            isPresented: $viewModel.pendingLocationPermissionPrompt
        ) {
            Button("Allow Location") {
                viewModel.beginLocationPermissionPrompt()
            }
            Button("Not Now", role: .cancel) {
                viewModel.dismissLocationPermissionPrompt()
            }
        } message: {
            Text("To show your live pin on your Friend Globe TV map, allow location access next — choose \"Always Allow\" for 24×7 background updates.")
        }
    }
}
