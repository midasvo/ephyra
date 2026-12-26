package dev.jdtech.jellyfin.domain.server.model

/** A failure talking to a media server, whatever the server type. */
sealed class ServerException(message: String?, cause: Throwable?) : Exception(message, cause) {
    /** The server answered, with an error [status]. */
    open class HttpStatus(val status: Int, cause: Throwable? = null) :
        ServerException("HTTP $status", cause)

    /**
     * CE (#1379): the user may not do this (any more), said by the ports that need a permission
     * (`ServerAdministration`). Elsewhere a 403 is a plain [HttpStatus].
     */
    class NotAllowed(cause: Throwable? = null) : HttpStatus(FORBIDDEN, cause)

    /** The server did not answer in time. */
    class Timeout(cause: Throwable? = null) : ServerException("timeout", cause)

    /** The secure connection to the server failed. */
    class Tls(cause: Throwable? = null) : ServerException("TLS", cause)

    /** The server could not be reached. */
    class Unreachable(cause: Throwable? = null) : ServerException("unreachable", cause)

    /**
     * CE (#1360): the server at [address] is not the saved one, for example because it was
     * reinstalled there.
     */
    class OtherServer(val address: String) : ServerException("another server", null)

    companion object {
        /** The status of an answer to someone who may not do what they asked. */
        const val FORBIDDEN = 403
    }
}
