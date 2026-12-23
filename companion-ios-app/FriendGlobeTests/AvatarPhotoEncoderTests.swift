import CoreGraphics
import Foundation
import ImageIO
import UIKit
import XCTest
@testable import FriendGlobe

final class AvatarPhotoEncoderTests: XCTestCase {
    func testLoadNormalizedImageDownscalesOversizedAndPreservesSmall() throws {
        let oversized = makeSolidImage(size: CGSize(width: 1600, height: 1200), color: .systemBlue)
        let oversizedData = try XCTUnwrap(oversized.pngData())
        let loadedOversized = try XCTUnwrap(AvatarPhotoEncoder.loadNormalizedImage(from: oversizedData))
        XCTAssertEqual(loadedOversized.imageOrientation, .up)
        XCTAssertEqual(loadedOversized.scale, 1.0)
        XCTAssertEqual(max(loadedOversized.size.width, loadedOversized.size.height), 768, accuracy: 0.5)
        XCTAssertEqual(loadedOversized.size.width, 768, accuracy: 0.5)
        XCTAssertEqual(loadedOversized.size.height, 576, accuracy: 0.5)

        let small = makeSolidImage(size: CGSize(width: 300, height: 200), color: .systemGreen)
        let smallData = try XCTUnwrap(small.pngData())
        let loadedSmall = try XCTUnwrap(AvatarPhotoEncoder.loadNormalizedImage(from: smallData))
        XCTAssertEqual(loadedSmall.imageOrientation, .up)
        XCTAssertEqual(loadedSmall.scale, 1.0)
        XCTAssertEqual(loadedSmall.size.width, 300, accuracy: 0.5)
        XCTAssertEqual(loadedSmall.size.height, 200, accuracy: 0.5)

        let rotatedJPEGData = try makeJPEGWithEXIFOrientation(
            size: CGSize(width: 400, height: 200),
            orientation: 6
        )
        let loadedRotated = try XCTUnwrap(AvatarPhotoEncoder.loadNormalizedImage(from: rotatedJPEGData))
        XCTAssertEqual(loadedRotated.imageOrientation, .up)
        XCTAssertEqual(loadedRotated.size.width, 200, accuracy: 0.5)
        XCTAssertEqual(loadedRotated.size.height, 400, accuracy: 0.5)

        XCTAssertNil(AvatarPhotoEncoder.loadNormalizedImage(from: Data()))
        XCTAssertNil(AvatarPhotoEncoder.loadNormalizedImage(from: Data("not-an-image".utf8)))
    }

    func testMaxOffsetNormAndClampOffsetMath() {
        let square = CGSize(width: 400, height: 400)
        XCTAssertEqual(
            AvatarPhotoEncoder.maxOffsetNorm(imageSize: square, rotationDeg: 0, zoom: 1),
            .zero
        )
        assertSizeEqual(
            AvatarPhotoEncoder.maxOffsetNorm(imageSize: square, rotationDeg: 0, zoom: 2),
            CGSize(width: 0.5, height: 0.5)
        )
        assertSizeEqual(
            AvatarPhotoEncoder.maxOffsetNorm(imageSize: square, rotationDeg: 0, zoom: 4),
            CGSize(width: 1.5, height: 1.5)
        )

        let wide = CGSize(width: 400, height: 200)
        assertSizeEqual(
            AvatarPhotoEncoder.maxOffsetNorm(imageSize: wide, rotationDeg: 0, zoom: 1),
            CGSize(width: 0.5, height: 0.0)
        )
        assertSizeEqual(
            AvatarPhotoEncoder.maxOffsetNorm(imageSize: wide, rotationDeg: 0, zoom: 2),
            CGSize(width: 1.5, height: 0.5)
        )
        assertSizeEqual(
            AvatarPhotoEncoder.maxOffsetNorm(imageSize: wide, rotationDeg: 0, zoom: 4),
            CGSize(width: 3.5, height: 1.5)
        )
        assertSizeEqual(
            AvatarPhotoEncoder.maxOffsetNorm(imageSize: wide, rotationDeg: 90, zoom: 1),
            CGSize(width: 0.0, height: 0.5)
        )
        assertSizeEqual(
            AvatarPhotoEncoder.maxOffsetNorm(imageSize: wide, rotationDeg: 90, zoom: 2),
            CGSize(width: 0.5, height: 1.5)
        )
        assertSizeEqual(
            AvatarPhotoEncoder.maxOffsetNorm(imageSize: wide, rotationDeg: -90, zoom: 1),
            CGSize(width: 0.0, height: 0.5)
        )
        assertSizeEqual(
            AvatarPhotoEncoder.maxOffsetNorm(imageSize: wide, rotationDeg: 270, zoom: 1),
            CGSize(width: 0.0, height: 0.5)
        )
        assertSizeEqual(
            AvatarPhotoEncoder.maxOffsetNorm(imageSize: wide, rotationDeg: 360, zoom: 1),
            CGSize(width: 0.5, height: 0.0)
        )

        let tall = CGSize(width: 200, height: 400)
        assertSizeEqual(
            AvatarPhotoEncoder.maxOffsetNorm(imageSize: tall, rotationDeg: 0, zoom: 1),
            CGSize(width: 0.0, height: 0.5)
        )
        assertSizeEqual(
            AvatarPhotoEncoder.maxOffsetNorm(imageSize: tall, rotationDeg: 90, zoom: 1),
            CGSize(width: 0.5, height: 0.0)
        )

        assertSizeEqual(
            AvatarPhotoEncoder.clampOffset(
                offset: CGSize(width: 2.0, height: -2.0),
                imageSize: wide,
                rotationDeg: 0,
                zoom: 1
            ),
            CGSize(width: 0.5, height: 0.0)
        )
        assertSizeEqual(
            AvatarPhotoEncoder.clampOffset(
                offset: CGSize(width: CGFloat.nan, height: CGFloat.infinity),
                imageSize: wide,
                rotationDeg: 0,
                zoom: 2
            ),
            .zero
        )
        assertSizeEqual(
            AvatarPhotoEncoder.clampOffset(
                offset: CGSize(width: -CGFloat.infinity, height: CGFloat.nan),
                imageSize: tall,
                rotationDeg: 90,
                zoom: 2
            ),
            .zero
        )
        assertSizeEqual(
            AvatarPhotoEncoder.maxOffsetNorm(imageSize: wide, rotationDeg: 0, zoom: 0.1),
            CGSize(width: 0.5, height: 0.0)
        )
        assertSizeEqual(
            AvatarPhotoEncoder.maxOffsetNorm(imageSize: wide, rotationDeg: 0, zoom: 99),
            CGSize(width: 3.5, height: 1.5)
        )
        assertSizeEqual(
            AvatarPhotoEncoder.maxOffsetNorm(imageSize: .zero, rotationDeg: 0, zoom: 2),
            .zero
        )
    }

    func testRotatedDimensionsOrthogonalAndArbitrary() {
        let wide = CGSize(width: 400, height: 200)
        XCTAssertEqual(AvatarPhotoEncoder.rotatedDimensions(imageSize: wide, rotationDeg: 0), wide)
        XCTAssertEqual(
            AvatarPhotoEncoder.rotatedDimensions(imageSize: wide, rotationDeg: 90),
            CGSize(width: 200, height: 400)
        )
        XCTAssertEqual(
            AvatarPhotoEncoder.rotatedDimensions(imageSize: wide, rotationDeg: 180),
            wide
        )
        XCTAssertEqual(
            AvatarPhotoEncoder.rotatedDimensions(imageSize: wide, rotationDeg: 270),
            CGSize(width: 200, height: 400)
        )

        let diag = AvatarPhotoEncoder.rotatedDimensions(
            imageSize: CGSize(width: 100, height: 100),
            rotationDeg: 45
        )
        let expected = 100.0 * 2.0.squareRoot()
        assertSizeEqual(diag, CGSize(width: expected, height: expected), accuracy: 1e-4)
    }

    func testCropAndEncodeProducesValidBoundedJPEGDataURL() throws {
        let noisyPhoto = makeDeterministicNoisyImage(width: 768, height: 512)
        let dataURL = try XCTUnwrap(
            AvatarPhotoEncoder.cropAndEncode(
                image: noisyPhoto,
                rotationDeg: 0,
                zoom: 1.4,
                offsetXNorm: 0.1,
                offsetYNorm: -0.05
            )
        )

        XCTAssertTrue(dataURL.hasPrefix(AvatarPhotoEncoder.dataURLPrefix))
        XCTAssertLessThanOrEqual(dataURL.utf16.count, AvatarPhotoEncoder.maxDataURLLength)

        let base64 = String(dataURL.dropFirst(AvatarPhotoEncoder.dataURLPrefix.count))
        let jpegBytes = try XCTUnwrap(Data(base64Encoded: base64))
        XCTAssertTrue((1...AvatarPhotoEncoder.maxRawBytes).contains(jpegBytes.count))
        XCTAssertEqual(jpegBytes[0], 0xFF)
        XCTAssertEqual(jpegBytes[1], 0xD8)

        let decoded = try XCTUnwrap(UIImage(data: jpegBytes))
        let pxWidth = Int((decoded.size.width * decoded.scale).rounded())
        let pxHeight = Int((decoded.size.height * decoded.scale).rounded())
        XCTAssertEqual(pxWidth, pxHeight)
        XCTAssertTrue(AvatarPhotoEncoder.targetSizes.contains(pxWidth))

        let registry = PayloadValidator.buildRegistryDictionary(
            displayName: "Friend",
            emoji: "😎",
            vehiclePref: "auto",
            writeToken: String(repeating: "a", count: 36),
            isSharingLocation: false,
            photoData: dataURL
        )
        XCTAssertEqual(registry["photoData"] as? String, dataURL)
    }

    func testDecodeDataURLRoundTripAndRejectsInvalidInputs() throws {
        let source = makeDeterministicNoisyImage(width: 320, height: 320)
        let dataURL = try XCTUnwrap(
            AvatarPhotoEncoder.cropAndEncode(
                image: source,
                rotationDeg: 0,
                zoom: 1,
                offsetXNorm: 0,
                offsetYNorm: 0
            )
        )
        let roundTripped = try XCTUnwrap(AvatarPhotoEncoder.decodeDataURL(dataURL))
        let pxWidth = Int((roundTripped.size.width * roundTripped.scale).rounded())
        let pxHeight = Int((roundTripped.size.height * roundTripped.scale).rounded())
        XCTAssertEqual(pxWidth, pxHeight)
        XCTAssertTrue(AvatarPhotoEncoder.targetSizes.contains(pxWidth))

        XCTAssertNil(AvatarPhotoEncoder.decodeDataURL("https://example.com/avatar.jpg"))
        XCTAssertNil(AvatarPhotoEncoder.decodeDataURL(""))
        XCTAssertNil(AvatarPhotoEncoder.decodeDataURL("data:image/jpeg;base64"))
        XCTAssertNil(AvatarPhotoEncoder.decodeDataURL("data:image/jpeg;base64,"))
        XCTAssertNil(AvatarPhotoEncoder.decodeDataURL("data:text/plain;base64,SGVsbG8="))
        XCTAssertNil(AvatarPhotoEncoder.decodeDataURL("data:image/jpeg;base64,!!!not-base64!!!"))
        XCTAssertNil(AvatarPhotoEncoder.decodeDataURL("data:image/jpeg;base64,SGVsbG8="))

        let base64 = String(dataURL.dropFirst(AvatarPhotoEncoder.dataURLPrefix.count))
        let wrapped = "\(AvatarPhotoEncoder.dataURLPrefix)\n\(base64)"
        XCTAssertNil(AvatarPhotoEncoder.decodeDataURL(wrapped))
    }

    func testRotationParityProducesExpectedQuadrants() throws {
        // Source 400x200 quadrants: TL=Red, TR=Green, BL=Blue, BR=Yellow.
        let quadrantSource = makeQuadrantLandscapeImage()

        let rotatedURL = try XCTUnwrap(
            AvatarPhotoEncoder.cropAndEncode(
                image: quadrantSource,
                rotationDeg: 90,
                zoom: 1,
                offsetXNorm: 0,
                offsetYNorm: 0
            )
        )
        let rotatedImage = try XCTUnwrap(AvatarPhotoEncoder.decodeDataURL(rotatedURL))
        let rotatedCG = try XCTUnwrap(rotatedImage.cgImage)
        let w = rotatedCG.width
        let h = rotatedCG.height

        // After +90° clockwise rotation around center:
        // TL=Blue, TR=Red, BL=Yellow, BR=Green.
        let topLeft = try sampleRGBA(cgImage: rotatedCG, x: w / 4, y: h / 4)
        let topRight = try sampleRGBA(cgImage: rotatedCG, x: (w * 3) / 4, y: h / 4)
        let bottomLeft = try sampleRGBA(cgImage: rotatedCG, x: w / 4, y: (h * 3) / 4)
        let bottomRight = try sampleRGBA(cgImage: rotatedCG, x: (w * 3) / 4, y: (h * 3) / 4)

        assertColor(topLeft, rRange: 0...90, gRange: 0...90, bRange: 170...255) // Blue
        assertColor(topRight, rRange: 170...255, gRange: 0...90, bRange: 0...90) // Red
        assertColor(bottomLeft, rRange: 170...255, gRange: 170...255, bRange: 0...90) // Yellow
        assertColor(bottomRight, rRange: 0...90, gRange: 170...255, bRange: 0...90) // Green

        // Pan down to maxY (0.5) while rotated +90° at zoom 1 -> brings source's left half (Blue/Red)
        // cleanly to the top edge with no #142240 background gap.
        let pannedURL = try XCTUnwrap(
            AvatarPhotoEncoder.cropAndEncode(
                image: quadrantSource,
                rotationDeg: 90,
                zoom: 1,
                offsetXNorm: 0,
                offsetYNorm: 0.5
            )
        )
        let pannedImage = try XCTUnwrap(AvatarPhotoEncoder.decodeDataURL(pannedURL))
        let pannedCG = try XCTUnwrap(pannedImage.cgImage)
        let pw = pannedCG.width
        let ph = pannedCG.height
        let pannedTopLeft = try sampleRGBA(cgImage: pannedCG, x: pw / 4, y: 2)
        let pannedTopRight = try sampleRGBA(cgImage: pannedCG, x: (pw * 3) / 4, y: 2)
        let pannedBottomLeft = try sampleRGBA(cgImage: pannedCG, x: pw / 4, y: (ph * 3) / 4)
        let pannedBottomRight = try sampleRGBA(cgImage: pannedCG, x: (pw * 3) / 4, y: (ph * 3) / 4)

        assertColor(pannedTopLeft, rRange: 0...90, gRange: 0...90, bRange: 170...255) // Blue
        assertColor(pannedTopRight, rRange: 170...255, gRange: 0...90, bRange: 0...90) // Red
        assertColor(pannedBottomLeft, rRange: 0...90, gRange: 0...90, bRange: 170...255) // Blue
        assertColor(pannedBottomRight, rRange: 170...255, gRange: 0...90, bRange: 0...90) // Red
    }

    // MARK: - Helpers

    private func assertSizeEqual(
        _ lhs: CGSize,
        _ rhs: CGSize,
        accuracy: CGFloat = 1e-5,
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        XCTAssertEqual(lhs.width, rhs.width, accuracy: accuracy, file: file, line: line)
        XCTAssertEqual(lhs.height, rhs.height, accuracy: accuracy, file: file, line: line)
    }

    private func assertColor(
        _ rgba: (r: UInt8, g: UInt8, b: UInt8, a: UInt8),
        rRange: ClosedRange<UInt8>,
        gRange: ClosedRange<UInt8>,
        bRange: ClosedRange<UInt8>,
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        XCTAssertTrue(rRange.contains(rgba.r), "Unexpected R=\(rgba.r) expected \(rRange)", file: file, line: line)
        XCTAssertTrue(gRange.contains(rgba.g), "Unexpected G=\(rgba.g) expected \(gRange)", file: file, line: line)
        XCTAssertTrue(bRange.contains(rgba.b), "Unexpected B=\(rgba.b) expected \(bRange)", file: file, line: line)
    }

    private func makeSolidImage(size: CGSize, color: UIColor) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = true
        return UIGraphicsImageRenderer(size: size, format: format).image { context in
            color.setFill()
            context.fill(CGRect(origin: .zero, size: size))
        }
    }

    private func makeQuadrantLandscapeImage() -> UIImage {
        let size = CGSize(width: 400, height: 200)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = true
        return UIGraphicsImageRenderer(size: size, format: format).image { context in
            UIColor(red: 1, green: 0, blue: 0, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: 200, height: 100))

            UIColor(red: 0, green: 1, blue: 0, alpha: 1).setFill()
            context.fill(CGRect(x: 200, y: 0, width: 200, height: 100))

            UIColor(red: 0, green: 0, blue: 1, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 100, width: 200, height: 100))

            UIColor(red: 1, green: 1, blue: 0, alpha: 1).setFill()
            context.fill(CGRect(x: 200, y: 100, width: 200, height: 100))
        }
    }

    private func makeDeterministicNoisyImage(width: Int, height: Int) -> UIImage {
        var state: UInt64 = 0x5EED_CAFE_1234_5678
        var pixels = [UInt8](repeating: 255, count: width * height * 4)
        for y in 0..<height {
            for x in 0..<width {
                state = state &* 6364136223846793005 &+ 1442695040888963407
                let noise = UInt8(truncatingIfNeeded: state >> 33)
                let idx = (y * width + x) * 4
                pixels[idx] = UInt8((x * 255) / max(1, width - 1)) &+ (noise / 4)
                pixels[idx + 1] = UInt8((y * 255) / max(1, height - 1)) &+ (noise / 5)
                pixels[idx + 2] = noise
                pixels[idx + 3] = 255
            }
        }
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo.byteOrder32Big.rawValue | CGImageAlphaInfo.premultipliedLast.rawValue
        let data = Data(pixels)
        let provider = CGDataProvider(data: data as CFData)!
        let cgImage = CGImage(
            width: width,
            height: height,
            bitsPerComponent: 8,
            bitsPerPixel: 32,
            bytesPerRow: width * 4,
            space: colorSpace,
            bitmapInfo: CGBitmapInfo(rawValue: bitmapInfo),
            provider: provider,
            decode: nil,
            shouldInterpolate: false,
            intent: .defaultIntent
        )!
        return UIImage(cgImage: cgImage, scale: 1.0, orientation: .up)
    }

    private func makeJPEGWithEXIFOrientation(size: CGSize, orientation: Int) throws -> Data {
        let image = makeSolidImage(size: size, color: .systemOrange)
        let cgImage = try XCTUnwrap(image.cgImage)
        let out = NSMutableData()
        let destination = try XCTUnwrap(
            CGImageDestinationCreateWithData(out, "public.jpeg" as CFString, 1, nil)
        )
        let props: [String: Any] = [
            kCGImagePropertyOrientation as String: orientation
        ]
        CGImageDestinationAddImage(destination, cgImage, props as CFDictionary)
        XCTAssertTrue(CGImageDestinationFinalize(destination))
        return out as Data
    }

    private func sampleRGBA(
        cgImage: CGImage,
        x: Int,
        y: Int
    ) throws -> (r: UInt8, g: UInt8, b: UInt8, a: UInt8) {
        let width = cgImage.width
        let height = cgImage.height
        let bytesPerRow = width * 4
        var buffer = [UInt8](repeating: 0, count: bytesPerRow * height)
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo.byteOrder32Big.rawValue | CGImageAlphaInfo.premultipliedLast.rawValue
        try buffer.withUnsafeMutableBytes { rawBuffer in
            let baseAddress = try XCTUnwrap(rawBuffer.baseAddress)
            let context = try XCTUnwrap(
                CGContext(
                    data: baseAddress,
                    width: width,
                    height: height,
                    bitsPerComponent: 8,
                    bytesPerRow: bytesPerRow,
                    space: colorSpace,
                    bitmapInfo: bitmapInfo
                )
            )
            context.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
        }
        let offset = y * bytesPerRow + x * 4
        return (buffer[offset], buffer[offset + 1], buffer[offset + 2], buffer[offset + 3])
    }
}
