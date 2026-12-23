import SwiftUI
import UIKit

/// Covers app content when backgrounded/inactive and blurs with a warning banner during screen capture.
struct PrivacyOverlay: ViewModifier {
    @Environment(\.scenePhase) private var scenePhase
    @State private var isCaptured = UIScreen.main.isCaptured

    func body(content: Content) -> some View {
        ZStack {
            content

            if scenePhase == .active && isCaptured {
                captureOverlay
                    .transition(.opacity)
            }

            if scenePhase != .active {
                inactiveCurtain
                    .transition(.opacity)
            }
        }
        .animation(.easeInOut(duration: 0.15), value: scenePhase)
        .animation(.easeInOut(duration: 0.15), value: isCaptured)
        .onReceive(NotificationCenter.default.publisher(for: UIScreen.capturedDidChangeNotification)) { _ in
            isCaptured = UIScreen.main.isCaptured
        }
        .onChange(of: scenePhase) { _ in
            isCaptured = UIScreen.main.isCaptured
        }
    }

    private var inactiveCurtain: some View {
        ZStack {
            AppTheme.backgroundGradient
                .ignoresSafeArea()

            VStack(spacing: 14) {
                Image(systemName: "lock.shield.fill")
                    .font(.system(size: 48, weight: .semibold))
                    .foregroundColor(AppTheme.orbitBlue)

                Text("Friend Globe")
                    .font(.title3.weight(.semibold))
                    .foregroundColor(AppTheme.textPrimary)

                Text("Content hidden while inactive")
                    .font(.subheadline)
                    .foregroundColor(AppTheme.textMuted)
            }
            .padding(24)
            .accessibilityElement(children: .combine)
        }
    }

    private var captureOverlay: some View {
        ZStack {
            Rectangle()
                .fill(.ultraThinMaterial)
                .ignoresSafeArea()

            VStack(spacing: 12) {
                Image(systemName: "record.circle.fill")
                    .font(.system(size: 32, weight: .semibold))
                    .foregroundColor(AppTheme.warningRed)

                Text("Screen Recording Detected")
                    .font(.headline)
                    .foregroundColor(AppTheme.textPrimary)

                Text("Content is obscured while recording or screen mirroring is active.")
                    .font(.subheadline)
                    .foregroundColor(AppTheme.textMuted)
                    .multilineTextAlignment(.center)
            }
            .padding(.horizontal, 24)
            .padding(.vertical, 20)
            .background(AppTheme.errorSurface)
            .overlay(
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .stroke(AppTheme.errorBorder, lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
            .padding(24)
            .accessibilityElement(children: .combine)
        }
    }
}

extension View {
    func privacyOverlay() -> some View {
        modifier(PrivacyOverlay())
    }
}
