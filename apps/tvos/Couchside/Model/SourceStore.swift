import CouchsideKit
import Foundation
import Security

/// Keeps the list of sources, logins included, in the Keychain as one JSON item.
/// Nothing about a source is written anywhere else.
struct SourceStore {
    private let service = "com.buddyhug.couchside"
    private let account = "sources"

    func load() throws -> [SourceConfig] {
        var query = baseQuery
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecItemNotFound {
            return []
        }
        guard status == errSecSuccess, let data = result as? Data else {
            throw Self.error(status)
        }
        return try JSONDecoder().decode([SourceConfig].self, from: data)
    }

    func save(_ sources: [SourceConfig]) throws {
        let data = try JSONEncoder().encode(sources)
        let changes: [String: Any] = [kSecValueData as String: data]
        let status = SecItemUpdate(baseQuery as CFDictionary, changes as CFDictionary)
        if status == errSecItemNotFound {
            var item = baseQuery
            item[kSecValueData as String] = data
            item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
            let added = SecItemAdd(item as CFDictionary, nil)
            guard added == errSecSuccess else {
                throw Self.error(added)
            }
        } else if status != errSecSuccess {
            throw Self.error(status)
        }
    }

    private var baseQuery: [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
    }

    private static func error(_ status: OSStatus) -> NSError {
        NSError(domain: NSOSStatusErrorDomain, code: Int(status))
    }
}
