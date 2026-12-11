import Foundation

/// The version shown in the app, read from the bundle's Info.plist
/// (MARKETING_VERSION and CURRENT_PROJECT_VERSION in project.yml).
enum AppVersion {
    static var current: String {
        let info = Bundle.main.infoDictionary ?? [:]
        let version = info["CFBundleShortVersionString"] as? String ?? "?"
        let build = info["CFBundleVersion"] as? String ?? "?"
        return "\(version) (\(build))"
    }
}
