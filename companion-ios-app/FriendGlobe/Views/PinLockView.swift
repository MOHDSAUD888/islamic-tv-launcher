import Combine
import Foundation
import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct PinLockView: View {
    @ObservedObject var viewModel: AppViewModel

    @State private var pinInput: String = ""
    @State private var recoveryInput: String = ""
    @State private var savedCodeConfirmed: Bool = false
    @State private var copiedFeedback: Bool = false

    @State private var lockoutTimer = Timer.publish(every: 1, on: .main, in: .common).autoconnect()
    private static let posixLocale = Locale(identifier: "en_US_POSIX")
    private let maxPinLength = 6
    private let minPinLength = 4
    private let maxRecoveryInputLength = 20

    var body: some View {
        ZStack {
            AppTheme.backgroundGradient
                .ignoresSafeArea()

            if viewModel.pinState.mode != .unlocked {
                ScrollView(.vertical, showsIndicators: false) {
                    VStack(spacing: 20) {
                        headerSection

                        if viewModel.pinState.lockoutRemainingMs > 0 {
                            lockoutBanner
                        }

                        if let error = viewModel.pinState.errorMessage,
                           !error.isEmpty,
                           viewModel.pinState.lockoutRemainingMs == 0 {
                            errorBanner(error)
                        }

                        modeBody
                    }
                    .padding(.horizontal, 24)
                    .padding(.vertical, 32)
                    .frame(maxWidth: 420)
                    .frame(maxWidth: .infinity)
                }
                .scrollDismissesKeyboard(.interactively)
            }
        }
        .onReceive(lockoutTimer) { _ in
            if viewModel.pinState.lockoutRemainingMs > 0 {
                viewModel.refreshLockout()
            }
        }
        .onChange(of: viewModel.pinState.mode) { _ in
            pinInput = ""
            recoveryInput = ""
            savedCodeConfirmed = false
            copiedFeedback = false
        }
        .onChange(of: viewModel.pinState.errorMessage) { nextError in
            if nextError != nil && isKeypadMode {
                pinInput = ""
            }
        }
    }

    private var isKeypadMode: Bool {
        switch viewModel.pinState.mode {
        case .setupCreate, .setupConfirm, .locked, .recoveryNewPin, .recoveryConfirmPin:
            return true
        case .showRecoveryCode, .recoveryEnterCode, .unlocked:
            return false
        }
    }

    private var isInputBlocked: Bool {
        viewModel.pinState.isBusy || (usesLockout && viewModel.pinState.lockoutRemainingMs > 0)
    }

    private var usesLockout: Bool {
        viewModel.pinState.mode == .locked || viewModel.pinState.mode == .recoveryEnterCode
    }

    private var headerIconName: String {
        switch viewModel.pinState.mode {
        case .showRecoveryCode, .recoveryEnterCode:
            return "key.fill"
        default:
            return "lock.shield.fill"
        }
    }

    private var headerTitle: String {
        switch viewModel.pinState.mode {
        case .setupCreate:
            return "Set App PIN"
        case .setupConfirm:
            return "Confirm App PIN"
        case .showRecoveryCode:
            return "Save Recovery Code"
        case .locked:
            return "Friend Globe Locked"
        case .recoveryEnterCode:
            return "Enter Recovery Code"
        case .recoveryNewPin:
            return "Create New PIN"
        case .recoveryConfirmPin:
            return "Confirm New PIN"
        case .unlocked:
            return ""
        }
    }

    private var headerSubtitle: String {
        switch viewModel.pinState.mode {
        case .setupCreate:
            return "Create a 4–6 digit PIN to protect Friend Globe controls."
        case .setupConfirm:
            return "Re-enter your PIN to verify it matches."
        case .showRecoveryCode:
            return "Write this down safely. You need it if you forget your PIN."
        case .locked:
            return "Enter your PIN to access your dashboard."
        case .recoveryEnterCode:
            return "Enter your 12-character recovery code to reset your PIN."
        case .recoveryNewPin:
            return "Choose a new 4–6 digit PIN."
        case .recoveryConfirmPin:
            return "Re-enter your new PIN to finish recovery."
        case .unlocked:
            return ""
        }
    }

    private var headerSection: some View {
        VStack(spacing: 10) {
            ZStack {
                Circle()
                    .fill(AppTheme.surfaceVariant)
                    .frame(width: 68, height: 68)
                    .overlay(
                        Circle()
                            .stroke(AppTheme.cardStroke, lineWidth: 1)
                    )

                Image(systemName: headerIconName)
                    .font(.system(size: 30, weight: .semibold))
                    .foregroundColor(
                        viewModel.pinState.mode == .showRecoveryCode
                            ? AppTheme.snapYellow
                            : AppTheme.orbitBlue
                    )
            }

            Text(headerTitle)
                .font(.title2.weight(.bold))
                .foregroundColor(AppTheme.textPrimary)
                .multilineTextAlignment(.center)

            Text(headerSubtitle)
                .font(.subheadline)
                .foregroundColor(AppTheme.textMuted)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private var lockoutBanner: some View {
        let formatted = PinLockManager.formatCountdown(viewModel.pinState.lockoutRemainingMs)
        return HStack(spacing: 10) {
            Image(systemName: "clock.badge.exclamationmark")
                .font(.headline)
                .foregroundColor(AppTheme.warningRed)

            Text("Locked for \(formatted)")
                .font(.subheadline.weight(.semibold))
                .foregroundColor(AppTheme.warningRed)
                .monospacedDigit()
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity)
        .background(AppTheme.errorSurface)
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(AppTheme.errorBorder, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private func errorBanner(_ message: String) -> some View {
        Text(message)
            .font(.footnote.weight(.medium))
            .foregroundColor(AppTheme.errorCoral)
            .multilineTextAlignment(.center)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity)
            .background(AppTheme.errorSurface)
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .stroke(AppTheme.errorBorder, lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }

    @ViewBuilder
    private var modeBody: some View {
        switch viewModel.pinState.mode {
        case .showRecoveryCode:
            recoveryCodeDisplaySection
        case .recoveryEnterCode:
            recoveryCodeEntrySection
        case .setupCreate, .setupConfirm, .locked, .recoveryNewPin, .recoveryConfirmPin:
            keypadSection
        case .unlocked:
            EmptyView()
        }
    }

    private var keypadSection: some View {
        VStack(spacing: 18) {
            pinDotsRow

            if viewModel.pinState.isBusy {
                HStack(spacing: 8) {
                    ProgressView()
                        .tint(AppTheme.orbitBlue)
                    Text("Verifying…")
                        .font(.caption)
                        .foregroundColor(AppTheme.textMuted)
                }
                .frame(height: 20)
            } else if viewModel.pinState.mode == .locked,
                      viewModel.pinState.failedAttempts > 0,
                      viewModel.pinState.lockoutRemainingMs == 0 {
                let left = viewModel.pinState.remainingFreeAttempts
                Text("\(left) \(left == 1 ? "attempt" : "attempts") left before lockout")
                    .font(.caption.weight(.medium))
                    .foregroundColor(AppTheme.amber)
                    .frame(height: 20)
            } else {
                Text("Enter 4–6 digits")
                    .font(.caption)
                    .foregroundColor(AppTheme.textMuted)
                    .frame(height: 20)
            }

            keypadGrid

            keypadSecondaryActions
        }
    }

    private var pinDotsRow: some View {
        HStack(spacing: 14) {
            ForEach(0..<maxPinLength, id: \.self) { index in
                let filled = index < pinInput.count
                Circle()
                    .fill(filled ? AppTheme.snapYellow : Color.clear)
                    .frame(width: 14, height: 14)
                    .overlay(
                        Circle()
                            .stroke(
                                filled ? AppTheme.snapYellow : AppTheme.cardStroke,
                                lineWidth: 2
                            )
                    )
            }
        }
        .padding(.vertical, 6)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(pinInput.count) of \(maxPinLength) digits entered")
    }

    private var keypadGrid: some View {
        VStack(spacing: 14) {
            HStack(spacing: 20) {
                digitKey("1")
                digitKey("2")
                digitKey("3")
            }
            HStack(spacing: 20) {
                digitKey("4")
                digitKey("5")
                digitKey("6")
            }
            HStack(spacing: 20) {
                digitKey("7")
                digitKey("8")
                digitKey("9")
            }
            HStack(spacing: 20) {
                backspaceKey
                digitKey("0")
                submitKey
            }
        }
        .padding(.top, 4)
    }

    private func digitKey(_ digit: String) -> some View {
        Button {
            triggerHaptic()
            guard !isInputBlocked, pinInput.count < maxPinLength else { return }
            pinInput.append(digit)
        } label: {
            Text(digit)
                .font(.title2.weight(.semibold))
                .foregroundColor(AppTheme.textPrimary)
                .frame(width: 64, height: 64)
                .background(AppTheme.cardSurface)
                .overlay(
                    Circle()
                        .stroke(AppTheme.cardStroke, lineWidth: 1)
                )
                .clipShape(Circle())
        }
        .buttonStyle(.plain)
        .disabled(isInputBlocked)
        .opacity(isInputBlocked ? 0.5 : 1)
        .accessibilityLabel(digit)
    }

    private var backspaceKey: some View {
        let disabled = isInputBlocked || pinInput.isEmpty
        return Button {
            triggerHaptic()
            if !pinInput.isEmpty {
                pinInput.removeLast()
            }
        } label: {
            Image(systemName: "delete.left.fill")
                .font(.title3)
                .foregroundColor(AppTheme.textMuted)
                .frame(width: 64, height: 64)
                .background(AppTheme.surfaceVariant)
                .overlay(
                    Circle()
                        .stroke(AppTheme.cardStroke, lineWidth: 1)
                )
                .clipShape(Circle())
        }
        .buttonStyle(.plain)
        .disabled(disabled)
        .opacity(disabled ? 0.45 : 1)
        .accessibilityLabel("Delete digit")
    }

    private var submitKey: some View {
        let canSubmit = !isInputBlocked && pinInput.count >= minPinLength
        return Button {
            triggerHaptic()
            submitCurrentPin()
        } label: {
            Image(systemName: "checkmark")
                .font(.title3.weight(.bold))
                .foregroundColor(canSubmit ? AppTheme.onPrimary : AppTheme.textMuted)
                .frame(width: 64, height: 64)
                .background(canSubmit ? AppTheme.snapYellow : AppTheme.surfaceVariant)
                .overlay(
                    Circle()
                        .stroke(canSubmit ? AppTheme.snapYellow : AppTheme.cardStroke, lineWidth: 1)
                )
                .clipShape(Circle())
        }
        .buttonStyle(.plain)
        .disabled(!canSubmit)
        .opacity(canSubmit ? 1 : 0.45)
        .accessibilityLabel("Submit PIN")
    }

    @ViewBuilder
    private var keypadSecondaryActions: some View {
        switch viewModel.pinState.mode {
        case .setupConfirm:
            Button("Start Over") {
                viewModel.cancelSetupConfirm()
            }
            .font(.subheadline.weight(.medium))
            .foregroundColor(AppTheme.orbitBlue)
            .disabled(viewModel.pinState.isBusy)

        case .locked:
            if viewModel.pinState.hasRecoveryCode {
                Button("Forgot PIN? Use Recovery Code") {
                    viewModel.openRecoveryFlow()
                }
                .font(.subheadline.weight(.medium))
                .foregroundColor(AppTheme.orbitBlue)
                .disabled(isInputBlocked)
            }

        case .recoveryNewPin:
            Button("Cancel Recovery") {
                viewModel.cancelRecoveryToLocked()
            }
            .font(.subheadline.weight(.medium))
            .foregroundColor(AppTheme.textMuted)
            .disabled(viewModel.pinState.isBusy)

        case .recoveryConfirmPin:
            Button("Start Over") {
                viewModel.cancelRecoveryConfirmToNewPin()
            }
            .font(.subheadline.weight(.medium))
            .foregroundColor(AppTheme.orbitBlue)
            .disabled(viewModel.pinState.isBusy)

        default:
            EmptyView()
        }
    }

    private var recoveryCodeDisplaySection: some View {
        let code = viewModel.pinState.pendingRecoveryCode ?? ""
        return VStack(spacing: 18) {
            VStack(spacing: 12) {
                Text(code)
                    .font(.system(.title2, design: .monospaced).weight(.bold))
                    .foregroundColor(AppTheme.snapYellow)
                    .tracking(1.5)
                    .multilineTextAlignment(.center)
                    .textSelection(.enabled)

                Button {
                    triggerHaptic()
                    UIPasteboard.general.setItems(
                        [[UTType.plainText.identifier: code]],
                        options: [
                            .localOnly: true,
                            .expirationDate: Date().addingTimeInterval(120)
                        ]
                    )
                    copiedFeedback = true
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: copiedFeedback ? "checkmark" : "doc.on.doc")
                            .font(.caption.weight(.semibold))
                        Text(copiedFeedback ? "Copied to Clipboard" : "Copy Code")
                            .font(.caption.weight(.semibold))
                    }
                    .foregroundColor(copiedFeedback ? AppTheme.mint : AppTheme.orbitBlue)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(AppTheme.surfaceVariant)
                    .clipShape(Capsule())
                }
                .buttonStyle(.plain)
            }
            .padding(20)
            .frame(maxWidth: .infinity)
            .background(AppTheme.emojiBoxBg)
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .stroke(AppTheme.cardStroke, lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))

            Button {
                triggerHaptic()
                savedCodeConfirmed.toggle()
            } label: {
                HStack(spacing: 12) {
                    Image(systemName: savedCodeConfirmed ? "checkmark.square.fill" : "square")
                        .font(.title3)
                        .foregroundColor(savedCodeConfirmed ? AppTheme.snapYellow : AppTheme.textMuted)

                    Text("I have saved my recovery code")
                        .font(.subheadline.weight(.medium))
                        .foregroundColor(AppTheme.textPrimary)

                    Spacer()
                }
                .padding(14)
                .background(AppTheme.cardSurface)
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .stroke(savedCodeConfirmed ? AppTheme.snapYellow.opacity(0.6) : AppTheme.cardStroke, lineWidth: 1)
                )
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(savedCodeConfirmed ? .isSelected : [])

            Button {
                triggerHaptic()
                viewModel.acknowledgeRecoveryCode()
            } label: {
                Text("Continue")
                    .font(.headline.weight(.bold))
                    .foregroundColor(AppTheme.onPrimary)
                    .frame(maxWidth: .infinity)
                    .frame(height: 54)
                    .background(savedCodeConfirmed ? AppTheme.snapYellow : AppTheme.snapYellow.opacity(0.35))
                    .clipShape(Capsule())
            }
            .buttonStyle(.plain)
            .disabled(!savedCodeConfirmed)
        }
    }

    private var recoveryCodeEntrySection: some View {
        let normalizedCount = PinCrypto.normalizeRecoveryCode(recoveryInput).count
        let canVerify = !isInputBlocked && normalizedCount == PinCrypto.recoveryCodeLength

        return VStack(spacing: 16) {
            TextField("XXXX-XXXX-XXXX", text: $recoveryInput)
                .font(.system(.title3, design: .monospaced).weight(.semibold))
                .foregroundColor(AppTheme.textPrimary)
                .multilineTextAlignment(.center)
                .keyboardType(.asciiCapable)
                .textInputAutocapitalization(.characters)
                .autocorrectionDisabled(true)
                .submitLabel(.done)
                .padding(.horizontal, 16)
                .frame(height: 54)
                .background(AppTheme.emojiBoxBg)
                .overlay(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .stroke(AppTheme.cardStroke, lineWidth: 1)
                )
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                .disabled(isInputBlocked)
                .onChange(of: recoveryInput) { next in
                    let upper = next.uppercased(with: Self.posixLocale)
                    let scalars = upper.unicodeScalars.filter { scalar in
                        let v = scalar.value
                        return (0x41...0x5A).contains(v) || (0x30...0x39).contains(v) || v == 0x2D
                    }.prefix(maxRecoveryInputLength)
                    let filtered = String(String.UnicodeScalarView(scalars))
                    if filtered != next {
                        recoveryInput = filtered
                    }
                }

            Button {
                triggerHaptic()
                viewModel.submitRecoveryCode(recoveryInput)
            } label: {
                HStack(spacing: 8) {
                    if viewModel.pinState.isBusy {
                        ProgressView()
                            .tint(AppTheme.onPrimary)
                    }
                    Text(viewModel.pinState.isBusy ? "Verifying…" : "Verify Code")
                        .font(.headline.weight(.bold))
                        .foregroundColor(AppTheme.onPrimary)
                }
                .frame(maxWidth: .infinity)
                .frame(height: 54)
                .background(canVerify ? AppTheme.snapYellow : AppTheme.snapYellow.opacity(0.35))
                .clipShape(Capsule())
            }
            .buttonStyle(.plain)
            .disabled(!canVerify)

            Button("Back to PIN") {
                viewModel.cancelRecoveryToLocked()
            }
            .font(.subheadline.weight(.medium))
            .foregroundColor(AppTheme.orbitBlue)
            .disabled(viewModel.pinState.isBusy)
        }
    }

    private func submitCurrentPin() {
        let code = pinInput
        switch viewModel.pinState.mode {
        case .setupCreate:
            viewModel.submitSetupPin(code)
        case .setupConfirm:
            viewModel.submitSetupConfirm(code)
            if !viewModel.pinState.isBusy {
                pinInput = ""
            }
        case .locked:
            viewModel.submitUnlockPin(code)
            if !viewModel.pinState.isBusy {
                pinInput = ""
            }
        case .recoveryNewPin:
            viewModel.submitRecoveryNewPin(code)
        case .recoveryConfirmPin:
            viewModel.submitRecoveryConfirmPin(code)
            if !viewModel.pinState.isBusy {
                pinInput = ""
            }
        case .showRecoveryCode, .recoveryEnterCode, .unlocked:
            break
        }
    }

    private func triggerHaptic() {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
    }
}
