import Foundation
import XCTest
@testable import FriendGlobe

final class EmojiCatalogTests: XCTestCase {

    func testLoadBundledCatalogContains1006EntriesAndAllCategories() {
        let entries = EmojiCatalog.load()
        XCTAssertEqual(entries.count, 1006)
        XCTAssertEqual(
            EmojiCatalog.categories,
            ["All", "Smileys", "People", "Animals", "Sports", "Vehicles", "Food", "Fun"]
        )
        XCTAssertEqual(entries.first?.glyph, "😀")
        XCTAssertEqual(entries.first?.name, "Grinning Face")
        XCTAssertEqual(entries.first?.category, "Smileys")

        for category in EmojiCatalog.categories where category != "All" {
            let matching = EmojiCatalog.filter(entries, category: category, query: "")
            XCTAssertFalse(matching.isEmpty, "Category \(category) should contain entries")
        }
    }

    func testLoadedEntriesHaveUniqueIdsAndDuplicateGlyphsCanCoexist() {
        let entries = EmojiCatalog.load()
        let uniqueIds = Set(entries.map(\.id))
        XCTAssertEqual(uniqueIds.count, entries.count)

        let duplicateSoccer = [
            EmojiEntry(id: "0-⚽", glyph: "⚽", name: "Soccer Ball", category: "Sports"),
            EmojiEntry(id: "1-⚽", glyph: "⚽", name: "Baseball", category: "Sports")
        ]
        XCTAssertEqual(Set(duplicateSoccer.map(\.id)).count, 2)
        XCTAssertEqual(Set(duplicateSoccer).count, 2)
        XCTAssertEqual(EmojiCatalog.filter(duplicateSoccer, category: "Sports", query: "⚽").count, 2)
        XCTAssertEqual(EmojiCatalog.filter(duplicateSoccer, category: "Sports", query: "baseball").count, 1)
    }

    func testFilterSupportsCategoryGlyphAndCaseInsensitiveNameSearch() {
        let entries = EmojiCatalog.load()

        let all = EmojiCatalog.filter(entries, category: "All", query: "")
        XCTAssertEqual(all.count, entries.count)

        let emptyCat = EmojiCatalog.filter(entries, category: "", query: "")
        XCTAssertEqual(emptyCat.count, entries.count)

        let sports = EmojiCatalog.filter(entries, category: "Sports", query: "")
        XCTAssertTrue(sports.allSatisfy { $0.category == "Sports" })
        XCTAssertFalse(sports.isEmpty)

        let byGlyph = EmojiCatalog.filter(entries, category: "All", query: "🦁")
        XCTAssertTrue(byGlyph.contains { $0.glyph == "🦁" && $0.name == "Lion Face" })

        let byName = EmojiCatalog.filter(entries, category: "Sports", query: "SOCCER")
        XCTAssertTrue(byName.contains { $0.glyph == "⚽" && $0.name == "Soccer Ball" })

        let wrongCategory = EmojiCatalog.filter(entries, category: "Food", query: "soccer")
        XCTAssertTrue(wrongCategory.isEmpty)
    }

    func testMissingBundleFallsBackToThreeDefaultEntries() throws {
        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("FriendGlobeEmptyBundle-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tempRoot, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempRoot) }

        let emptyBundle = try XCTUnwrap(Bundle(url: tempRoot))
        let loaded = EmojiCatalog.load(bundle: emptyBundle)

        XCTAssertEqual(loaded, EmojiCatalog.fallbackEntries)
        XCTAssertEqual(loaded.count, 3)
        XCTAssertEqual(loaded.map(\.glyph), ["😎", "🦁", "😊"])
    }
}
