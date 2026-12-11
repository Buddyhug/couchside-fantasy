import Foundation

/// What can go wrong with an M3U source. The messages are written for the
/// person at the TV, and never include URLs: those can carry a login.
public enum M3UError: Error, Equatable, Sendable {
    /// The playlist address can't be turned into an http(s) URL.
    case invalidPlaylistAddress
    /// The guide address can't be turned into an http(s) URL.
    case invalidGuideAddress
    /// The playlist's server answered with an HTTP error.
    case playlistHTTPStatus(Int)
    /// The guide's server answered with an HTTP error.
    case guideHTTPStatus(Int)
    /// The answer wasn't an M3U playlist.
    case notAPlaylist
    /// The playlist has no channel with an http(s) stream.
    case noChannels
    /// The source has no guide address.
    case noGuide
    /// The answer wasn't an XMLTV guide.
    case notAGuide
    /// The guide is gzip-compressed, which Couchside doesn't read.
    case compressedGuide
    /// The guide reads, but lists none of the playlist's channels.
    case guideMatchesNoChannels
}

extension M3UError: LocalizedError {
    public var errorDescription: String? {
        switch self {
        case .invalidPlaylistAddress:
            return "That playlist address doesn't look right. Enter the whole address, such as http://192.168.1.50:8089/devices/ANY/channels.m3u."
        case .invalidGuideAddress:
            return "That guide address doesn't look right. Enter the whole address, or leave it empty."
        case .playlistHTTPStatus(let code):
            return "The playlist's server answered with an error (HTTP \(code)). Check the address."
        case .guideHTTPStatus(let code):
            return "The guide's server answered with an error (HTTP \(code)). Check the address."
        case .notAPlaylist:
            return "That address doesn't lead to an M3U playlist. Check it and try again."
        case .noChannels:
            return "The playlist has no channels Couchside can play. It needs http or https streams."
        case .noGuide:
            return "This source has no guide address."
        case .notAGuide:
            return "That guide address doesn't lead to an XMLTV guide."
        case .compressedGuide:
            return "That guide is compressed (.gz), which Couchside can't read yet. Use the address of the uncompressed guide."
        case .guideMatchesNoChannels:
            return "The guide doesn't list any of the playlist's channels. Check that both addresses are for the same source."
        }
    }
}
