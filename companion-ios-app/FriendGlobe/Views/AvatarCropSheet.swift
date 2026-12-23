import SwiftUI
import UIKit

/// Interactive circular face cropper mirroring Android's `AvatarCropDialog`:
/// drag to pan, pinch or slide to zoom (1×–4×), and rotate in 90° clockwise steps.
struct AvatarCropSheet: View {
    let source: UIImage
    let onCancel: () -> Void
    let onConfirm: (_ rotationDeg: CGFloat, _ zoom: CGFloat, _ offsetXNorm: CGFloat, _ offsetYNorm: CGFloat) -> Void

    private let viewportSize: CGFloat = 248
    private let minZoom: CGFloat = 1
    private let maxZoom: CGFloat = 4
    private let ringLineWidth: CGFloat = 3
    private static let posixLocale = Locale(identifier: "en_US_POSIX")

    @State private var zoom: CGFloat = 1
    @State private var rotationDeg: CGFloat = 0
    @State private var offset: CGSize = .zero
    @GestureState private var isDragActive: Bool = false
    @GestureState private var isMagnifyActive: Bool = false
    @State private var dragSessionActive: Bool = false
    @State private var dragBlockedUntilEnd: Bool = false
    @State private var dragLastTranslation: CGSize = .zero
    @State private var magnifySessionActive: Bool = false
    @State private var magnifyBlockedUntilEnd: Bool = false
    @State private var magnifyLastValue: CGFloat = 1

    var body: some View {
        VStack(spacing: 12) {
            VStack(spacing: 4) {
                Text("Adjust Face Photo")
                    .font(.headline.weight(.bold))
                    .foregroundColor(AppTheme.textPrimary)

                Text("Drag to center your face · Pinch or slide to zoom")
                    .font(.caption)
                    .foregroundColor(AppTheme.textMuted)
                    .multilineTextAlignment(.center)
            }

            cropViewport

            controlsSection

            actionButtons
        }
        .padding(18)
        .frame(maxWidth: .infinity)
        .background(AppTheme.cropDialogBg)
        .overlay(
            RoundedRectangle(cornerRadius: 24, style: .continuous)
                .stroke(AppTheme.cardStroke, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
        .padding(.horizontal, 20)
        .environment(\.colorScheme, .dark)
        .onChange(of: zoom) { nextZoom in
            offset = clampedOffset(offset, zoom: nextZoom)
        }
        .onChange(of: isDragActive) { active in
            if !active {
                resetDragGestureState()
            }
        }
        .onChange(of: isMagnifyActive) { active in
            if !active {
                resetMagnifyGestureState()
            }
        }
    }

    private var cropViewport: some View {
        ZStack {
            AppTheme.cropViewportBg

            if source.size.width > 0, source.size.height > 0 {
                let displayScale = AvatarPhotoEncoder.effectiveScale(
                    imageSize: source.size,
                    rotationDeg: rotationDeg,
                    zoom: zoom
                ) * viewportSize

                // Modifier order matches AvatarPhotoEncoder.cropAndEncode:
                // scale to frame -> rotate clockwise around center -> translate in screen axes.
                Image(uiImage: source)
                    .resizable()
                    .interpolation(.high)
                    .frame(
                        width: source.size.width * displayScale,
                        height: source.size.height * displayScale
                    )
                    .rotationEffect(.degrees(Double(rotationDeg)))
                    .offset(
                        x: offset.width * viewportSize,
                        y: offset.height * viewportSize
                    )
            }

            cropOverlayMask
        }
        .frame(width: viewportSize, height: viewportSize)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .gesture(cropGesture)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Photo crop area")
        .accessibilityHint("Drag to reposition, pinch or use the zoom slider to zoom")
    }

    private var cropOverlayMask: some View {
        GeometryReader { proxy in
            let rect = CGRect(origin: .zero, size: proxy.size)
            let side = min(rect.width, rect.height)
            let circleRect = CGRect(
                x: (rect.width - side) * 0.5,
                y: (rect.height - side) * 0.5,
                width: side,
                height: side
            )

            ZStack {
                Path { path in
                    path.addRect(rect)
                    path.addEllipse(in: circleRect)
                }
                .fill(AppTheme.cropMask, style: FillStyle(eoFill: true))

                Circle()
                    .inset(by: ringLineWidth * 0.5)
                    .stroke(AppTheme.snapYellow, lineWidth: ringLineWidth)
                    .frame(width: side, height: side)
            }
        }
        .allowsHitTesting(false)
    }

    private var controlsSection: some View {
        VStack(spacing: 4) {
            HStack {
                Text(zoomLabel)
                    .font(.caption.weight(.medium))
                    .foregroundColor(AppTheme.textPrimary)
                    .monospacedDigit()

                Spacer()

                HStack(spacing: 4) {
                    Button(action: rotateClockwise) {
                        HStack(spacing: 4) {
                            Image(systemName: "rotate.right")
                                .font(.footnote.weight(.semibold))
                            Text("Rotate")
                                .font(.subheadline.weight(.medium))
                        }
                        .foregroundColor(AppTheme.orbitBlue)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 6)
                        .frame(minHeight: 44)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Rotate 90 degrees clockwise")

                    Button(action: resetTransform) {
                        HStack(spacing: 4) {
                            Image(systemName: "arrow.counterclockwise")
                                .font(.footnote.weight(.semibold))
                            Text("Reset")
                                .font(.subheadline.weight(.medium))
                        }
                        .foregroundColor(AppTheme.textMuted)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 6)
                        .frame(minHeight: 44)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Reset crop")
                }
            }

            Slider(value: $zoom, in: minZoom...maxZoom)
                .tint(AppTheme.snapYellow)
                .accessibilityLabel("Zoom")
                .accessibilityValue(zoomLabel)
        }
    }

    private var actionButtons: some View {
        HStack(spacing: 10) {
            Button(action: onCancel) {
                Text("Cancel")
                    .font(.subheadline.weight(.semibold))
                    .foregroundColor(AppTheme.textMuted)
                    .frame(maxWidth: .infinity)
                    .frame(height: 46)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Button(action: confirmCrop) {
                Text("Use Photo")
                    .font(.subheadline.weight(.bold))
                    .foregroundColor(AppTheme.onPrimary)
                    .frame(maxWidth: .infinity)
                    .frame(height: 46)
                    .background(AppTheme.snapYellow)
                    .clipShape(Capsule())
            }
            .buttonStyle(.plain)
        }
    }

    private var zoomLabel: String {
        String(format: "Zoom %.1f×", locale: Self.posixLocale, Double(zoom))
    }

    private var cropGesture: some Gesture {
        DragGesture(minimumDistance: 1)
            .updating($isDragActive) { _, state, _ in
                state = true
            }
            .onChanged { value in
                guard !dragBlockedUntilEnd else { return }
                if !dragSessionActive {
                    dragSessionActive = true
                    dragLastTranslation = .zero
                }
                let deltaWidth = value.translation.width - dragLastTranslation.width
                let deltaHeight = value.translation.height - dragLastTranslation.height
                dragLastTranslation = value.translation
                let candidate = CGSize(
                    width: offset.width + deltaWidth / viewportSize,
                    height: offset.height + deltaHeight / viewportSize
                )
                offset = clampedOffset(candidate, zoom: zoom)
            }
            .onEnded { _ in
                resetDragGestureState()
            }
            .simultaneously(
                with: MagnificationGesture()
                    .updating($isMagnifyActive) { _, state, _ in
                        state = true
                    }
                    .onChanged { value in
                        guard !magnifyBlockedUntilEnd, value.isFinite, value > 0 else {
                            return
                        }
                        if !magnifySessionActive {
                            magnifySessionActive = true
                            magnifyLastValue = 1
                        }
                        let deltaScale = value / magnifyLastValue
                        magnifyLastValue = value
                        let nextZoom = AvatarPhotoEncoder.clampZoom(zoom * deltaScale)
                        zoom = nextZoom
                        offset = clampedOffset(offset, zoom: nextZoom)
                    }
                    .onEnded { _ in
                        resetMagnifyGestureState()
                    }
            )
    }

    private func clampedOffset(_ candidate: CGSize, zoom candidateZoom: CGFloat) -> CGSize {
        AvatarPhotoEncoder.clampOffset(
            offset: candidate,
            imageSize: source.size,
            rotationDeg: rotationDeg,
            zoom: candidateZoom
        )
    }

    private func resetDragGestureState() {
        dragSessionActive = false
        dragBlockedUntilEnd = false
        dragLastTranslation = .zero
    }

    private func resetMagnifyGestureState() {
        magnifySessionActive = false
        magnifyBlockedUntilEnd = false
        magnifyLastValue = 1
    }

    private func rotateClockwise() {
        rotationDeg = AvatarPhotoEncoder.normalizedRotationDegrees(rotationDeg + 90)
        offset = .zero
        if dragSessionActive || isDragActive {
            dragBlockedUntilEnd = true
        }
        dragSessionActive = false
        dragLastTranslation = .zero
    }

    private func resetTransform() {
        zoom = 1
        rotationDeg = 0
        offset = .zero
        if dragSessionActive || isDragActive {
            dragBlockedUntilEnd = true
        }
        dragSessionActive = false
        dragLastTranslation = .zero
        if magnifySessionActive || isMagnifyActive {
            magnifyBlockedUntilEnd = true
        }
        magnifySessionActive = false
        magnifyLastValue = 1
    }

    private func confirmCrop() {
        let finalZoom = AvatarPhotoEncoder.clampZoom(zoom)
        let finalRotation = AvatarPhotoEncoder.normalizedRotationDegrees(rotationDeg)
        let finalOffset = AvatarPhotoEncoder.clampOffset(
            offset: offset,
            imageSize: source.size,
            rotationDeg: finalRotation,
            zoom: finalZoom
        )
        onConfirm(finalRotation, finalZoom, finalOffset.width, finalOffset.height)
    }
}
