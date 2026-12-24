import CoreGraphics
import Foundation
import ImageIO
import UIKit

/// Loads picked photos upright (downscaled for preview) and encodes cropped square
/// avatars as compact JPEG data URLs guaranteed to fit RTDB rules (`photoData <= 24,000` chars).
enum AvatarPhotoEncoder {
    static let dataURLPrefix = "data:image/jpeg;base64,"
    static let previewMaxPx: CGFloat = 768
    static let maxRawBytes = 16_500
    static let maxDataURLLength = 24_000
    static let targetSizes: [Int] = [128, 112, 96, 80]
    static let jpegQualities: [CGFloat] = [0.78, 0.66, 0.54, 0.42, 0.32]

    private static let minZoom: CGFloat = 1.0
    private static let maxZoom: CGFloat = 4.0
    private static let backgroundColor = UIColor(
        red: 0x14 / 255.0,
        green: 0x22 / 255.0,
        blue: 0x40 / 255.0,
        alpha: 1.0
    )

    /// Decodes HEIC/WebP/PNG/JPEG data with EXIF orientation baked into upright pixels
    /// and downscales oversized images to at most `previewMaxPx` on the long edge
    /// without upscaling smaller images.
    static func loadNormalizedImage(from data: Data) -> UIImage? {
        guard !data.isEmpty else { return nil }
        let sourceOptions: [String: Any] = [
            kCGImageSourceShouldCache as String: false
        ]
        guard let source = CGImageSourceCreateWithData(data as CFData, sourceOptions as CFDictionary),
              CGImageSourceGetCount(source) > 0 else {
            return nil
        }

        let maxTarget = Int(previewMaxPx)
        let thumbnailMaxPx: Int
        if let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [String: Any],
           let rawWidth = (properties[kCGImagePropertyPixelWidth as String] as? NSNumber)?.intValue,
           let rawHeight = (properties[kCGImagePropertyPixelHeight as String] as? NSNumber)?.intValue,
           rawWidth > 0,
           rawHeight > 0 {
            thumbnailMaxPx = min(max(rawWidth, rawHeight), maxTarget)
        } else {
            thumbnailMaxPx = maxTarget
        }

        let thumbnailOptions: [String: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways as String: true,
            kCGImageSourceCreateThumbnailWithTransform as String: true,
            kCGImageSourceThumbnailMaxPixelSize as String: thumbnailMaxPx,
            kCGImageSourceShouldCacheImmediately as String: true
        ]
        guard let cgImage = CGImageSourceCreateThumbnailAtIndex(
            source,
            0,
            thumbnailOptions as CFDictionary
        ),
              cgImage.width > 0,
              cgImage.height > 0 else {
            return nil
        }

        let upright = UIImage(cgImage: cgImage, scale: 1.0, orientation: .up)
        if max(cgImage.width, cgImage.height) <= maxTarget {
            return upright
        }
        return downscale(upright, maxDimension: previewMaxPx)
    }

    static func normalizedRotationDegrees(_ rotationDeg: CGFloat) -> CGFloat {
        guard rotationDeg.isFinite else { return 0 }
        let mod = rotationDeg.truncatingRemainder(dividingBy: 360)
        if mod == 0 { return 0 }
        return mod < 0 ? mod + 360 : mod
    }

    static func clampZoom(_ zoom: CGFloat) -> CGFloat {
        guard zoom.isFinite else { return minZoom }
        return min(max(zoom, minZoom), maxZoom)
    }

    /// Bounding-box dimensions of `imageSize` rotated clockwise by `rotationDeg`.
    static func rotatedDimensions(imageSize: CGSize, rotationDeg: CGFloat) -> CGSize {
        guard imageSize.width.isFinite,
              imageSize.height.isFinite,
              imageSize.width > 0,
              imageSize.height > 0 else {
            return .zero
        }
        let normalized = normalizedRotationDegrees(rotationDeg)
        let rounded = normalized.rounded()
        if abs(normalized - rounded) < 1e-4 {
            let intMod = Int(rounded) % 180
            if intMod == 90 {
                return CGSize(width: imageSize.height, height: imageSize.width)
            }
            if intMod == 0 {
                return imageSize
            }
        }
        let radians = normalized * .pi / 180.0
        let c = abs(cos(radians))
        let s = abs(sin(radians))
        return CGSize(
            width: imageSize.width * c + imageSize.height * s,
            height: imageSize.width * s + imageSize.height * c
        )
    }

    /// Unit-square fill scale multiplied by clamped zoom, shared by crop preview and encoder.
    static func effectiveScale(
        imageSize: CGSize,
        rotationDeg: CGFloat,
        zoom: CGFloat
    ) -> CGFloat {
        let rotated = rotatedDimensions(imageSize: imageSize, rotationDeg: rotationDeg)
        guard rotated.width > 0, rotated.height > 0 else { return 0 }
        let baseScale = max(1.0 / rotated.width, 1.0 / rotated.height)
        return baseScale * clampZoom(zoom)
    }

    /// Maximum allowed pan offset in normalized viewport-side fractions so no blank edge shows.
    static func maxOffsetNorm(
        imageSize: CGSize,
        rotationDeg: CGFloat,
        zoom: CGFloat
    ) -> CGSize {
        let rotated = rotatedDimensions(imageSize: imageSize, rotationDeg: rotationDeg)
        guard rotated.width > 0, rotated.height > 0 else { return .zero }
        let scale = effectiveScale(imageSize: imageSize, rotationDeg: rotationDeg, zoom: zoom)
        let maxX = max(0.0, rotated.width * scale * 0.5 - 0.5)
        let maxY = max(0.0, rotated.height * scale * 0.5 - 0.5)
        return CGSize(width: maxX, height: maxY)
    }

    /// Clamps a normalized pan offset into `[-maxX...maxX, -maxY...maxY]`, sanitizing NaN/Inf to `0`.
    static func clampOffset(
        offset: CGSize,
        imageSize: CGSize,
        rotationDeg: CGFloat,
        zoom: CGFloat
    ) -> CGSize {
        let limit = maxOffsetNorm(imageSize: imageSize, rotationDeg: rotationDeg, zoom: zoom)
        let safeX = offset.width.isFinite ? offset.width : 0.0
        let safeY = offset.height.isFinite ? offset.height : 0.0
        return CGSize(
            width: min(max(safeX, -limit.width), limit.width),
            height: min(max(safeY, -limit.height), limit.height)
        )
    }

    /// Renders the exact rotated/zoomed/panned square matching `AvatarCropSheet` onto `#142240`
    /// and steps through `targetSizes × jpegQualities` until raw bytes and data URL length fit limits.
    static func cropAndEncode(
        image: UIImage,
        rotationDeg: CGFloat,
        zoom: CGFloat,
        offsetXNorm: CGFloat,
        offsetYNorm: CGFloat
    ) -> String? {
        guard let upright = normalizedUprightImage(image),
              upright.size.width > 0,
              upright.size.height > 0 else {
            return nil
        }

        let normalizedRot = normalizedRotationDegrees(rotationDeg)
        let scale = effectiveScale(
            imageSize: upright.size,
            rotationDeg: normalizedRot,
            zoom: zoom
        )
        guard scale > 0 else { return nil }

        let clampedOffset = clampOffset(
            offset: CGSize(width: offsetXNorm, height: offsetYNorm),
            imageSize: upright.size,
            rotationDeg: normalizedRot,
            zoom: zoom
        )
        let radians = normalizedRot * .pi / 180.0
        let origW = upright.size.width
        let origH = upright.size.height
        let drawRect = CGRect(x: -origW * 0.5, y: -origH * 0.5, width: origW, height: origH)

        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = true
        format.preferredRange = .standard

        for targetSize in targetSizes {
            let side = CGFloat(targetSize)
            let renderer = UIGraphicsImageRenderer(
                size: CGSize(width: side, height: side),
                format: format
            )
            let rendered = renderer.image { rendererContext in
                let cg = rendererContext.cgContext
                backgroundColor.setFill()
                rendererContext.fill(CGRect(x: 0, y: 0, width: side, height: side))

                cg.saveGState()
                cg.translateBy(
                    x: side * 0.5 + clampedOffset.width * side,
                    y: side * 0.5 + clampedOffset.height * side
                )
                cg.rotate(by: radians)
                cg.scaleBy(x: scale * side, y: scale * side)
                cg.interpolationQuality = .high
                upright.draw(in: drawRect)
                cg.restoreGState()
            }

            for quality in jpegQualities {
                guard let jpeg = rendered.jpegData(compressionQuality: quality),
                      (1...maxRawBytes).contains(jpeg.count) else {
                    continue
                }
                let encoded = dataURLPrefix + jpeg.base64EncodedString()
                if encoded.utf16.count <= maxDataURLLength {
                    return encoded
                }
            }
        }
        return nil
    }

    /// Strictly decodes a `data:image/...` Base64 data URL into a `UIImage`.
    static func decodeDataURL(_ dataURL: String) -> UIImage? {
        guard dataURL.hasPrefix("data:image/"),
              let commaIndex = dataURL.firstIndex(of: ",") else {
            return nil
        }
        let payloadStart = dataURL.index(after: commaIndex)
        guard payloadStart < dataURL.endIndex else {
            return nil
        }
        let base64 = String(dataURL[payloadStart...])
        guard let data = Data(base64Encoded: base64), !data.isEmpty else {
            return nil
        }
        return UIImage(data: data)
    }

    private static func normalizedUprightImage(_ image: UIImage) -> UIImage? {
        if image.imageOrientation == .up, image.cgImage != nil, image.scale == 1.0 {
            return image
        }
        let pixelWidth = image.size.width * image.scale
        let pixelHeight = image.size.height * image.scale
        guard pixelWidth.isFinite, pixelHeight.isFinite, pixelWidth > 0, pixelHeight > 0 else {
            return nil
        }
        let targetSize = CGSize(
            width: max(1, pixelWidth.rounded()),
            height: max(1, pixelHeight.rounded())
        )
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = false
        format.preferredRange = .standard
        let renderer = UIGraphicsImageRenderer(size: targetSize, format: format)
        return renderer.image { _ in
            image.draw(in: CGRect(origin: .zero, size: targetSize))
        }
    }

    private static func downscale(_ image: UIImage, maxDimension: CGFloat) -> UIImage? {
        let currentMax = max(image.size.width, image.size.height)
        guard currentMax.isFinite, currentMax > 0 else { return nil }
        if currentMax <= maxDimension { return image }
        let ratio = maxDimension / currentMax
        let targetSize = CGSize(
            width: min(maxDimension, max(1, (image.size.width * ratio).rounded())),
            height: min(maxDimension, max(1, (image.size.height * ratio).rounded()))
        )
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = false
        format.preferredRange = .standard
        let renderer = UIGraphicsImageRenderer(size: targetSize, format: format)
        return renderer.image { _ in
            image.draw(in: CGRect(origin: .zero, size: targetSize))
        }
    }
}
