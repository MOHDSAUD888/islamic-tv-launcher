import SwiftUI

enum AppTheme {
    // Background gradient stops
    static let gradientTop = Color(hex: 0x02040B)
    static let gradientMid = Color(hex: 0x060B18)
    static let gradientBottom = Color(hex: 0x0A1530)

    static let backgroundGradient = LinearGradient(
        colors: [gradientTop, gradientMid, gradientBottom],
        startPoint: .top,
        endPoint: .bottom
    )

    // Primary / secondary accents
    static let snapYellow = Color(hex: 0xFFFC00)
    static let onPrimary = Color(hex: 0x0A0D14)
    static let orbitBlue = Color(hex: 0x6BE3FF)
    static let onSecondary = Color(hex: 0x04121F)

    // Surfaces & borders
    static let deepSpace = Color(hex: 0x060B18)
    static let cardSurface = Color(hex: 0x10192E)
    static let cardStroke = Color(hex: 0x233252)
    static let surfaceVariant = Color(hex: 0x17233F)

    // Typography
    static let textPrimary = Color(hex: 0xF3F6FF)
    static let textMuted = Color(hex: 0xB3C0DC)

    // Status & semantic
    static let mint = Color(hex: 0x4CE0B3)
    static let errorCoral = Color(hex: 0xFF8A80)
    static let warningRed = Color(hex: 0xFF7A7A)
    static let dotOffRed = Color(hex: 0xFF5252)
    static let errorSurface = Color(hex: 0x2B1722)
    static let errorBorder = Color(hex: 0x6B2B3A)
    static let snackbarErrorBg = Color(hex: 0x4A1F28)
    static let amber = Color(hex: 0xFFD54F)

    // Avatars & emoji picker
    static let avatarBg = Color(hex: 0x142240)
    static let avatarBgAlt = Color(hex: 0x172748)
    static let emojiBoxBg = Color(hex: 0x080F1F)

    // Photo cropper dialog
    static let cropDialogBg = Color(hex: 0x0C162B)
    static let cropViewportBg = Color(hex: 0x050A14)
    static let cropMask = Color(hex: 0x030712, alpha: Double(0xA6) / 255.0)
    static let cropSliderInactive = Color(hex: 0x283A5E)

    // Banners & elevated dialogs
    static let updateBannerBg = Color(hex: 0x1A2A46)
    static let elevatedDialog = Color(hex: 0x141E36)
}

extension Color {
    init(hex: UInt32, alpha: Double = 1.0) {
        let red = Double((hex >> 16) & 0xFF) / 255.0
        let green = Double((hex >> 8) & 0xFF) / 255.0
        let blue = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: red, green: green, blue: blue, opacity: alpha)
    }
}
