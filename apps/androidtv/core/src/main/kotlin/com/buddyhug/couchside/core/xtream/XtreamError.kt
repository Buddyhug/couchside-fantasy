package com.buddyhug.couchside.core.xtream

/**
 * What can go wrong talking to an Xtream server. The messages are written for
 * the person at the TV, and never include URLs: those carry the login.
 */
sealed class XtreamException(message: String) : Exception(message) {
    /** The server address can't be turned into an http(s) URL. */
    data object InvalidServer : XtreamException(
        "That server address doesn't look right. Enter it the way your provider gave it to you, such as http://example.com:8080.",
    )

    /** The username or the password is empty. */
    data object MissingLogin : XtreamException("Enter both the username and the password.")

    /** The server turned the username and password down. */
    data object LoginRejected : XtreamException("The server turned down that username or password.")

    /** The login works, but the account isn't active (expired, banned, disabled). */
    data class AccountNotActive(val status: String) : XtreamException(
        "The server says this account is ${status.lowercase()}. Check with your provider.",
    )

    /** The server answered with an HTTP error. */
    data class HttpStatus(val code: Int) : XtreamException(
        "The server answered with an error (HTTP $code). Try again in a minute.",
    )

    /** The answer wasn't the JSON an Xtream server sends. */
    data object UnexpectedResponse : XtreamException(
        "The server's answer wasn't what an Xtream server sends. Check the server address.",
    )
}
