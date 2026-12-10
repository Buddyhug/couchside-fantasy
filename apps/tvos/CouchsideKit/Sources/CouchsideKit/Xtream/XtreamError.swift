import Foundation

/// What can go wrong talking to an Xtream server. The messages are written for
/// the person at the TV, and never include URLs: those carry the login.
public enum XtreamError: Error, Equatable, Sendable {
    /// The server address can't be turned into an http(s) URL.
    case invalidServer
    /// The username or the password is empty.
    case missingLogin
    /// The server turned the username and password down.
    case loginRejected
    /// The login works, but the account isn't active (expired, banned, disabled).
    case accountNotActive(status: String)
    /// The server answered with an HTTP error.
    case httpStatus(Int)
    /// The answer wasn't the JSON an Xtream server sends.
    case unexpectedResponse
}

extension XtreamError: LocalizedError {
    public var errorDescription: String? {
        switch self {
        case .invalidServer:
            return "That server address doesn't look right. Enter it the way your provider gave it to you, such as http://example.com:8080."
        case .missingLogin:
            return "Enter both the username and the password."
        case .loginRejected:
            return "The server turned down that username or password."
        case .accountNotActive(let status):
            return "The server says this account is \(status.lowercased()). Check with your provider."
        case .httpStatus(let code):
            return "The server answered with an error (HTTP \(code)). Try again in a minute."
        case .unexpectedResponse:
            return "The server's answer wasn't what an Xtream server sends. Check the server address."
        }
    }
}
