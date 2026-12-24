import Combine
import CoreLocation
import Foundation
import SwiftUI
import UIKit

struct DashboardView: View {
    @ObservedObject var viewModel: AppViewModel

    @State private var nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000.0)
    @State private var showSignOutConfirm: Bool = false
    @State private var userDismissedAutoGuide: Bool = false
    @State private var avatarImage: UIImage? = nil
    @State private var lastDecodedPhotoData: String = ""

    @State private var telemetryTimer = Timer.publish(every: 5, on: .main, in: .common).autoconnect()
    private static let posixLocale = Locale(identifier: "en_US_POSIX")
    private let setupGuideAnchorId = "setup_guide_card"

    var body: some View {
        ZStack {
            AppTheme.backgroundGradient
                .ignoresSafeArea()

            if let profile = viewModel.profile {
                ScrollViewReader { proxy in
                    ScrollView(.vertical, showsIndicators: false) {
                        VStack(spacing: 14) {
                            headerCard(profile)

                            if !viewModel.isFirebaseConfigured {
                                firebaseConfigBanner
                            }

                            if let update = viewModel.availableUpdate {
                                updateBanner(update)
                            }

                            if let error = viewModel.errorMessage, !error.isEmpty {
                                errorBanner(error)
                            }

                            sharingToggleCard(profile)

                            if shouldShowSetupGuide(profile) {
                                setupGuideCard
                                    .id(setupGuideAnchorId)
                            }

                            telemetryCard(profile)

                            if profile.isSharingLocation {
                                syncNowButton
                            }

                            privacyControlsCard

                            footerSection(scrollProxy: proxy)
                        }
                        .padding(.horizontal, 16)
                        .padding(.vertical, 20)
                        .frame(maxWidth: 460)
                        .frame(maxWidth: .infinity)
                    }
                }
                .onAppear {
                    refreshDecodedAvatar(from: profile.photoData)
                }
                .onChange(of: profile.photoData) { nextPhoto in
                    refreshDecodedAvatar(from: nextPhoto)
                }
            }
        }
        .onReceive(telemetryTimer) { _ in
            nowMs = Int64(Date().timeIntervalSince1970 * 1000.0)
            viewModel.reloadProfileFromStore()
        }
        .confirmationDialog(
            "Reset / Sign Out?",
            isPresented: $showSignOutConfirm,
            titleVisibility: .visible
        ) {
            Button("Reset & Sign Out", role: .destructive) {
                viewModel.signOut()
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("This turns on Ghost Mode, stops tracking, and clears your profile from this device. Your App PIN stays enabled.")
        }
    }

    private func shouldShowSetupGuide(_ profile: UserProfile) -> Bool {
        if viewModel.showSetupGuide {
            return true
        }
        return profile.isSharingLocation && viewModel.isSetupGuideIncomplete && !userDismissedAutoGuide
    }

    private func headerCard(_ profile: UserProfile) -> some View {
        HStack(spacing: 14) {
            ZStack {
                Circle()
                    .fill(AppTheme.avatarBg)
                    .frame(width: 66, height: 66)

                if let image = avatarImage {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                        .frame(width: 62, height: 62)
                        .clipShape(Circle())
                } else {
                    Text(profile.emoji.isEmpty ? PayloadValidator.defaultEmoji : profile.emoji)
                        .font(.system(size: 34))
                }
            }
            .overlay(
                Circle()
                    .stroke(
                        profile.isSharingLocation ? AppTheme.orbitBlue : AppTheme.cardStroke,
                        lineWidth: 2.5
                    )
            )

            VStack(alignment: .leading, spacing: 6) {
                Text(profile.displayName)
                    .font(.title3.weight(.bold))
                    .foregroundColor(AppTheme.textPrimary)
                    .lineLimit(1)

                HStack(spacing: 6) {
                    Circle()
                        .fill(profile.isSharingLocation ? AppTheme.mint : AppTheme.textMuted)
                        .frame(width: 8, height: 8)

                    Text(profile.isSharingLocation ? "Live on TV Map" : "Ghost Mode Active")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(profile.isSharingLocation ? AppTheme.mint : AppTheme.textMuted)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 4)
                .background(profile.isSharingLocation ? AppTheme.mint.opacity(0.14) : AppTheme.surfaceVariant)
                .clipShape(Capsule())
            }

            Spacer()

            Button {
                viewModel.errorMessage = nil
                viewModel.editingProfile = true
            } label: {
                Image(systemName: "pencil")
                    .font(.body.weight(.semibold))
                    .foregroundColor(AppTheme.textPrimary)
                    .frame(width: 40, height: 40)
                    .background(AppTheme.surfaceVariant)
                    .overlay(
                        Circle()
                            .stroke(AppTheme.cardStroke, lineWidth: 1)
                    )
                    .clipShape(Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Edit profile")
        }
        .padding(14)
        .background(AppTheme.cardSurface)
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(AppTheme.cardStroke, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private var firebaseConfigBanner: some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: "exclamationmark.triangle.fill")
                .foregroundColor(AppTheme.amber)
                .padding(.top, 2)

            VStack(alignment: .leading, spacing: 4) {
                Text("Firebase Not Configured")
                    .font(.subheadline.weight(.bold))
                    .foregroundColor(AppTheme.amber)

                Text("Add GoogleService-Info.plist or FirebaseConfig.plist (or build secrets) to enable live RTDB syncing.")
                    .font(.caption)
                    .foregroundColor(AppTheme.textMuted)
                    .fixedSize(horizontal: false, vertical: true)
            }

            Spacer()
        }
        .padding(14)
        .background(AppTheme.surfaceVariant)
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(AppTheme.amber.opacity(0.45), lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private func updateBanner(_ update: UpdateInfo) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                Image(systemName: "arrow.down.circle.fill")
                    .foregroundColor(AppTheme.orbitBlue)
                Text("Update Available · v\(update.versionName) (\(update.versionCode))")
                    .font(.subheadline.weight(.bold))
                    .foregroundColor(AppTheme.textPrimary)
                Spacer()
            }

            if !update.notes.isEmpty {
                Text(update.notes)
                    .font(.caption)
                    .foregroundColor(AppTheme.textMuted)
                    .fixedSize(horizontal: false, vertical: true)
            }

            Text("Updates on iOS are installed via TestFlight or AltStore refresh.")
                .font(.caption2)
                .foregroundColor(AppTheme.orbitBlue)
        }
        .padding(14)
        .background(AppTheme.updateBannerBg)
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(AppTheme.orbitBlue.opacity(0.45), lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private func errorBanner(_ message: String) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: "exclamationmark.circle.fill")
                .foregroundColor(AppTheme.errorCoral)
                .padding(.top, 1)

            Text(message)
                .font(.caption.weight(.medium))
                .foregroundColor(AppTheme.errorCoral)
                .fixedSize(horizontal: false, vertical: true)

            Spacer()

            Button {
                viewModel.errorMessage = nil
            } label: {
                Image(systemName: "xmark")
                    .font(.caption.weight(.bold))
                    .foregroundColor(AppTheme.textMuted)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Dismiss error")
        }
        .padding(12)
        .background(AppTheme.errorSurface)
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(AppTheme.errorBorder, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }

    private func sharingToggleCard(_ profile: UserProfile) -> some View {
        let binding = Binding<Bool>(
            get: { profile.isSharingLocation },
            set: { next in
                if next {
                    userDismissedAutoGuide = false
                }
                viewModel.setLocationSharing(next)
            }
        )

        return VStack(alignment: .leading, spacing: 8) {
            Toggle(isOn: binding) {
                VStack(alignment: .leading, spacing: 3) {
                    Text("24×7 Live Location (Screen Off)")
                        .font(.subheadline.weight(.bold))
                        .foregroundColor(AppTheme.textPrimary)

                    Text(profile.isSharingLocation
                         ? "Broadcasting GPS & status to your TV map"
                         : "Paused — you are hidden on the TV map")
                        .font(.caption)
                        .foregroundColor(AppTheme.textMuted)
                }
            }
            .tint(AppTheme.snapYellow)
            .disabled(viewModel.isTogglingSharing && !profile.isSharingLocation)

            if let msg = viewModel.statusMessage, !msg.isEmpty {
                Text(msg)
                    .font(.caption2.weight(.medium))
                    .foregroundColor(AppTheme.orbitBlue)
            }
        }
        .padding(16)
        .background(AppTheme.cardSurface)
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(profile.isSharingLocation ? AppTheme.orbitBlue.opacity(0.4) : AppTheme.cardStroke, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private var setupGuideCard: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                HStack(spacing: 8) {
                    Image(systemName: "checklist")
                        .foregroundColor(AppTheme.orbitBlue)
                    Text("iOS 24×7 Setup Guide")
                        .font(.subheadline.weight(.bold))
                        .foregroundColor(AppTheme.textPrimary)
                }

                Spacer()

                Button {
                    viewModel.showSetupGuide = false
                    userDismissedAutoGuide = true
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundColor(AppTheme.textMuted)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Collapse setup guide")
            }

            setupRow(
                title: "Location \"Always Allow\"",
                detail: alwaysLocationStatusText,
                isGood: viewModel.isAlwaysLocationAuthorized,
                actionTitle: alwaysLocationActionTitle,
                action: {
                    if viewModel.authorizationStatus == .denied || viewModel.authorizationStatus == .restricted {
                        viewModel.openAppSettings()
                    } else {
                        viewModel.requestAlwaysLocation()
                    }
                }
            )

            setupRow(
                title: "Precise Location",
                detail: viewModel.isPreciseLocationEnabled ? "On (full GPS accuracy)" : "Off — enable for accurate pins",
                isGood: viewModel.isPreciseLocationEnabled,
                actionTitle: viewModel.isPreciseLocationEnabled ? nil : "Settings",
                action: { viewModel.openAppSettings() }
            )

            setupRow(
                title: "Background App Refresh",
                detail: viewModel.backgroundRefreshAvailable ? "On" : "Off — enable in Settings",
                isGood: viewModel.backgroundRefreshAvailable,
                actionTitle: viewModel.backgroundRefreshAvailable ? nil : "Settings",
                action: { viewModel.openAppSettings() }
            )

            setupRow(
                title: "Notifications",
                detail: viewModel.notificationsAuthorized ? "On (TV ping & GPS alerts)" : "Off — enable for TV ping alerts",
                isGood: viewModel.notificationsAuthorized,
                actionTitle: viewModel.notificationsAuthorized ? nil : "Enable",
                action: { viewModel.requestNotificationPermission() }
            )

            setupRow(
                title: "Low Power Mode",
                detail: viewModel.isLowPowerMode
                    ? "On — iOS throttles background GPS updates"
                    : "Off (full background cadence)",
                isGood: !viewModel.isLowPowerMode,
                isWarningOnly: viewModel.isLowPowerMode,
                actionTitle: nil,
                action: {}
            )

            HStack(alignment: .top, spacing: 8) {
                Image(systemName: "info.circle.fill")
                    .font(.caption)
                    .foregroundColor(AppTheme.orbitBlue)
                    .padding(.top, 1)

                Text("Keep Friend Globe in the background — don't swipe it away from the App Switcher, or iOS stops continuous updates until you move far enough or reopen it.")
                    .font(.caption2)
                    .foregroundColor(AppTheme.textMuted)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.top, 2)

            Button {
                viewModel.openAppSettings()
            } label: {
                HStack(spacing: 6) {
                    Image(systemName: "gearshape.fill")
                        .font(.footnote.weight(.semibold))
                    Text("Open iOS Settings")
                        .font(.subheadline.weight(.semibold))
                }
                .foregroundColor(AppTheme.orbitBlue)
                .frame(maxWidth: .infinity)
                .frame(height: 42)
                .background(AppTheme.surfaceVariant)
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .stroke(AppTheme.orbitBlue.opacity(0.45), lineWidth: 1)
                )
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
            .buttonStyle(.plain)
        }
        .padding(16)
        .background(AppTheme.cardSurface)
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(AppTheme.cardStroke, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func setupRow(
        title: String,
        detail: String,
        isGood: Bool,
        isWarningOnly: Bool = false,
        actionTitle: String?,
        action: @escaping () -> Void
    ) -> some View {
        HStack(spacing: 10) {
            Image(systemName: isGood ? "checkmark.circle.fill" : (isWarningOnly ? "exclamationmark.triangle.fill" : "xmark.circle.fill"))
                .foregroundColor(isGood ? AppTheme.mint : (isWarningOnly ? AppTheme.amber : AppTheme.warningRed))
                .font(.body)

            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.caption.weight(.semibold))
                    .foregroundColor(AppTheme.textPrimary)
                Text(detail)
                    .font(.caption2)
                    .foregroundColor(AppTheme.textMuted)
            }

            Spacer()

            if let actionTitle {
                Button(action: action) {
                    Text(actionTitle)
                        .font(.caption.weight(.bold))
                        .foregroundColor(AppTheme.onSecondary)
                        .padding(.horizontal, 12)
                        .frame(minHeight: 32)
                        .background(AppTheme.orbitBlue)
                        .clipShape(Capsule())
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
            }
        }
    }

    private var alwaysLocationStatusText: String {
        switch viewModel.authorizationStatus {
        case .authorizedAlways:
            return "Allowed Always"
        case .authorizedWhenInUse:
            return "While Using only — tap Allow for Always"
        case .denied, .restricted:
            return "Disabled — open Settings to allow"
        case .notDetermined:
            return "Not yet granted"
        @unknown default:
            return "Unknown status"
        }
    }

    private var alwaysLocationActionTitle: String? {
        switch viewModel.authorizationStatus {
        case .authorizedAlways:
            return nil
        case .denied, .restricted:
            return "Settings"
        default:
            return "Allow"
        }
    }

    private func telemetryCard(_ profile: UserProfile) -> some View {
        let vehicleLabel = (VehicleOption(rawValue: profile.vehiclePref) ?? .auto).label
        let speedText = profile.speedKmh.isFinite
            ? String(format: "%.0f km/h", locale: Self.posixLocale, max(0, profile.speedKmh))
            : "--"
        let batteryText: String
        if profile.batteryPct >= 0 {
            batteryText = "\(profile.batteryPct)%\(profile.charging == 1 ? " ⚡" : "")"
        } else {
            batteryText = "--"
        }
        let powerText: String
        if profile.charging == 1 {
            powerText = "Charging"
        } else if profile.charging == 0 {
            powerText = "On Battery"
        } else {
            powerText = "Unknown"
        }

        return VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("Live Telemetry")
                    .font(.subheadline.weight(.bold))
                    .foregroundColor(AppTheme.textPrimary)

                Spacer()

                Text(formatRelativeTime(lastUpdatedMs: profile.lastUpdated, nowMs: nowMs))
                    .font(.caption.weight(.medium))
                    .foregroundColor(AppTheme.textMuted)
                    .monospacedDigit()
            }

            LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                metricTile(label: "Speed", value: speedText)
                metricTile(label: "Vehicle", value: vehicleLabel)
                metricTile(label: "Battery", value: batteryText)
                metricTile(label: "Power", value: powerText)
            }

            HStack(spacing: 8) {
                statusDotChip(label: "Wi-Fi", state: profile.wifiOn)
                statusDotChip(label: "Data", state: profile.cellOn)
                statusDotChip(label: "GPS", state: profile.gpsOn)
            }

            bluetoothRow(profile)

            Text("Hardware ringer switch state is not exposed by iOS.")
                .font(.caption2)
                .foregroundColor(AppTheme.textMuted.opacity(0.85))

            if profile.isSharingLocation && LocationTrackingPolicy.hasCachedCoordinates(lat: profile.lat, lng: profile.lng) {
                let coords = String(format: "%.5f, %.5f", locale: Self.posixLocale, profile.lat, profile.lng)
                HStack(spacing: 6) {
                    Image(systemName: "location.fill")
                        .font(.caption2)
                        .foregroundColor(AppTheme.orbitBlue)
                    Text(coords)
                        .font(.system(.caption, design: .monospaced).weight(.medium))
                        .foregroundColor(AppTheme.orbitBlue)
                }
            }

            if let statusText = viewModel.lastTrackingStatus ?? viewModel.statusMessage, !statusText.isEmpty {
                Text(statusText)
                    .font(.caption2)
                    .foregroundColor(AppTheme.textMuted)
            }
        }
        .padding(16)
        .background(AppTheme.cardSurface)
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(AppTheme.cardStroke, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func metricTile(label: String, value: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label)
                .font(.caption2.weight(.medium))
                .foregroundColor(AppTheme.textMuted)
            Text(value)
                .font(.subheadline.weight(.bold))
                .foregroundColor(AppTheme.textPrimary)
                .lineLimit(1)
                .minimumScaleFactor(0.85)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(AppTheme.surfaceVariant)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }

    private func statusDotChip(label: String, state: Int) -> some View {
        let dotColor: Color
        if state == 1 {
            dotColor = AppTheme.mint
        } else if state == 0 {
            dotColor = AppTheme.dotOffRed
        } else {
            dotColor = AppTheme.textMuted.opacity(0.55)
        }

        return HStack(spacing: 6) {
            Circle()
                .fill(dotColor)
                .frame(width: 8, height: 8)
            Text(label)
                .font(.caption.weight(.semibold))
                .foregroundColor(AppTheme.textPrimary)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 6)
        .background(AppTheme.surfaceVariant)
        .overlay(
            Capsule()
                .stroke(AppTheme.cardStroke, lineWidth: 1)
        )
        .clipShape(Capsule())
    }

    private func bluetoothRow(_ profile: UserProfile) -> some View {
        HStack(spacing: 8) {
            Image(systemName: "wave.3.right")
                .font(.caption.weight(.semibold))
                .foregroundColor(profile.btConnected == 1 ? AppTheme.orbitBlue : AppTheme.textMuted)

            if profile.btConnected == 1 {
                let name = profile.btName.isEmpty ? "Connected device" : profile.btName
                Text("Bluetooth: \(name)")
                    .font(.caption.weight(.medium))
                    .foregroundColor(AppTheme.textPrimary)
            } else if profile.btConnected == 0 {
                Text("Bluetooth: Disconnected")
                    .font(.caption.weight(.medium))
                    .foregroundColor(AppTheme.textMuted)
            } else {
                Text("Bluetooth: Audio route unavailable")
                    .font(.caption)
                    .foregroundColor(AppTheme.textMuted)
            }
            Spacer()
        }
    }

    private var syncNowButton: some View {
        Button {
            viewModel.syncNow()
        } label: {
            HStack(spacing: 8) {
                if viewModel.isSyncingNow {
                    ProgressView()
                        .tint(AppTheme.onSecondary)
                } else {
                    Image(systemName: "arrow.triangle.2.circlepath")
                        .font(.subheadline.weight(.bold))
                }
                Text(viewModel.isSyncingNow ? "Syncing…" : "Sync Location Now")
                    .font(.subheadline.weight(.bold))
            }
            .foregroundColor(AppTheme.onSecondary)
            .frame(maxWidth: .infinity)
            .frame(height: 50)
            .background(AppTheme.orbitBlue)
            .clipShape(Capsule())
        }
        .buttonStyle(.plain)
        .disabled(viewModel.isSyncingNow)
        .opacity(viewModel.isSyncingNow ? 0.7 : 1)
    }

    private var privacyControlsCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Image(systemName: "shield.lefthalf.filled")
                    .foregroundColor(AppTheme.orbitBlue)
                Text("iOS Privacy & Controls")
                    .font(.subheadline.weight(.bold))
                    .foregroundColor(AppTheme.textPrimary)
            }

            privacyRow(
                icon: "lock.iphone",
                title: "Uninstall Protection",
                body: "Use Screen Time: Settings → Screen Time → Content & Privacy Restrictions → iTunes & App Store Purchases → Deleting Apps → Don't Allow."
            )

            privacyRow(
                icon: "faceid",
                title: "iOS 18 App Lock / Hide",
                body: "On iOS 18+, long-press Friend Globe on your Home Screen and choose Require Face ID or Hide."
            )

            privacyRow(
                icon: "eye.slash.fill",
                title: "App Switcher Curtain",
                body: "Active — contents are masked automatically in the App Switcher and during screen recording."
            )

            Text("Note: Dialer secret codes, launcher icon hiding, and Device Admin are Android-only.")
                .font(.caption2)
                .foregroundColor(AppTheme.textMuted.opacity(0.85))
        }
        .padding(16)
        .background(AppTheme.cardSurface)
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(AppTheme.cardStroke, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func privacyRow(icon: String, title: String, body: String) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: icon)
                .font(.footnote)
                .foregroundColor(AppTheme.mint)
                .frame(width: 18)
                .padding(.top, 2)

            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.caption.weight(.semibold))
                    .foregroundColor(AppTheme.textPrimary)
                Text(body)
                    .font(.caption2)
                    .foregroundColor(AppTheme.textMuted)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private func footerSection(scrollProxy: ScrollViewProxy) -> some View {
        VStack(spacing: 12) {
            Text("v\(viewModel.versionName) (\(viewModel.buildNumber))")
                .font(.caption.weight(.medium))
                .foregroundColor(AppTheme.textMuted)

            HStack(spacing: 14) {
                Button("Setup Guide") {
                    userDismissedAutoGuide = false
                    viewModel.showSetupGuide = true
                    DispatchQueue.main.async {
                        withAnimation(.easeInOut(duration: 0.25)) {
                            scrollProxy.scrollTo(setupGuideAnchorId, anchor: .top)
                        }
                    }
                }
                .font(.caption.weight(.semibold))
                .foregroundColor(AppTheme.orbitBlue)

                Text("·")
                    .foregroundColor(AppTheme.textMuted)

                Button {
                    viewModel.checkForUpdate(manual: true)
                } label: {
                    HStack(spacing: 6) {
                        if viewModel.isCheckingUpdate {
                            ProgressView()
                                .scaleEffect(0.75)
                                .tint(AppTheme.orbitBlue)
                        }
                        Text("Check for Update")
                    }
                    .font(.caption.weight(.semibold))
                    .foregroundColor(AppTheme.orbitBlue)
                }
                .disabled(viewModel.isCheckingUpdate)
            }

            if let updateMsg = viewModel.updateCheckMessage, !updateMsg.isEmpty {
                Text(updateMsg)
                    .font(.caption2)
                    .foregroundColor(AppTheme.textMuted)
            }

            Button {
                showSignOutConfirm = true
            } label: {
                Text("Reset / Sign Out")
                    .font(.subheadline.weight(.semibold))
                    .foregroundColor(AppTheme.warningRed)
                    .frame(maxWidth: .infinity)
                    .frame(height: 46)
                    .background(Color.clear)
                    .overlay(
                        Capsule()
                            .stroke(AppTheme.warningRed.opacity(0.65), lineWidth: 1.2)
                    )
                    .clipShape(Capsule())
            }
            .buttonStyle(.plain)
            .padding(.top, 2)
        }
        .padding(.vertical, 8)
    }

    private func refreshDecodedAvatar(from dataURL: String) {
        guard dataURL != lastDecodedPhotoData else { return }
        lastDecodedPhotoData = dataURL
        avatarImage = dataURL.isEmpty ? nil : AvatarPhotoEncoder.decodeDataURL(dataURL)
    }

    private func formatRelativeTime(lastUpdatedMs: Int64, nowMs: Int64) -> String {
        guard lastUpdatedMs > 0 else { return "Never" }
        let deltaSec = max(0, (nowMs - lastUpdatedMs) / 1000)
        if deltaSec < 10 {
            return "Just now"
        }
        if deltaSec < 60 {
            return "\(deltaSec)s ago"
        }
        if deltaSec < 3600 {
            return "\(deltaSec / 60)m ago"
        }
        if deltaSec < 86400 {
            return "\(deltaSec / 3600)h ago"
        }
        return "\(deltaSec / 86400)d ago"
    }
}
