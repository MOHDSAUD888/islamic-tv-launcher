import Foundation

struct EmojiEntry: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let glyph: String
    let name: String
    let category: String
}

enum EmojiCatalog {
    static let categories: [String] = [
        "All",
        "Smileys",
        "People",
        "Animals",
        "Sports",
        "Vehicles",
        "Food",
        "Fun"
    ]

    static let fallbackEntries: [EmojiEntry] = [
        EmojiEntry(id: "0-😎", glyph: "😎", name: "Smiling Face With Sunglasses", category: "Smileys"),
        EmojiEntry(id: "1-🦁", glyph: "🦁", name: "Lion", category: "Animals"),
        EmojiEntry(id: "2-😊", glyph: "😊", name: "Smiling Face With Smiling Eyes", category: "Smileys")
    ]

    private final class MainBundleCache: @unchecked Sendable {
        private let lock = NSLock()
        private var entries: [EmojiEntry]?

        func get() -> [EmojiEntry]? {
            lock.lock()
            defer { lock.unlock() }
            return entries
        }

        func set(_ value: [EmojiEntry]) {
            lock.lock()
            defer { lock.unlock() }
            entries = value
        }
    }

    private static let mainCache = MainBundleCache()

    static func load(bundle: Bundle = .main) -> [EmojiEntry] {
        let isMainBundle = bundle === Bundle.main
        if isMainBundle, let cached = mainCache.get() {
            return cached
        }

        guard let url = bundle.url(forResource: "emojis", withExtension: "json"),
              let data = try? Data(contentsOf: url),
              let rawArray = try? JSONSerialization.jsonObject(with: data, options: []) as? [Any] else {
            return fallbackEntries
        }

        var entries: [EmojiEntry] = []
        entries.reserveCapacity(rawArray.count)
        for (index, item) in rawArray.enumerated() {
            guard let tuple = item as? [Any],
                  tuple.count >= 3,
                  let glyph = tuple[0] as? String,
                  !glyph.isEmpty else {
                continue
            }
            let name = (tuple[1] as? String) ?? ""
            let category = (tuple[2] as? String) ?? ""
            entries.append(
                EmojiEntry(
                    id: "\(index)-\(glyph)",
                    glyph: glyph,
                    name: name,
                    category: category
                )
            )
        }

        guard !entries.isEmpty else {
            return fallbackEntries
        }

        if isMainBundle {
            mainCache.set(entries)
        }
        return entries
    }

    static func filter(
        _ entries: [EmojiEntry],
        category: String,
        query: String
    ) -> [EmojiEntry] {
        let cleanCategory = category.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanQuery = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let matchAllCategories = cleanCategory.isEmpty
            || cleanCategory.caseInsensitiveCompare("All") == .orderedSame

        return entries.filter { entry in
            let matchesCategory = matchAllCategories
                || entry.category.caseInsensitiveCompare(cleanCategory) == .orderedSame
            if !matchesCategory {
                return false
            }
            if cleanQuery.isEmpty {
                return true
            }
            return entry.glyph.contains(cleanQuery)
                || entry.name.range(of: cleanQuery, options: .caseInsensitive) != nil
        }
    }
}
