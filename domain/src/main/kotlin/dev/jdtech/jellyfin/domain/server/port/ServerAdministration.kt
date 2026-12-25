package dev.jdtech.jellyfin.domain.server.port

/**
 * CE (#1379): managing the server, for its administrator, by area. Offered only when
 * `ServerCapabilities.administration` is on and the user's `UserPermissions.administrator` is too.
 *
 * A request the server refuses because the user may not (any more) fails with
 * `ServerException.NotAllowed`, and so does every request on a server without the capability. Other
 * failures are the other `ServerException`s. A server may answer some of it to anyone, so an answer
 * says nothing about the user: `UserPermissions` does.
 */
interface ServerAdministration {
    val status: SystemStatusPort
    val streams: ServerStreamsPort
    val libraryScan: LibraryScanPort
    val metadata: ItemMetadataPort
}
