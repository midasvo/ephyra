package dev.jdtech.jellyfin.core.server

import dev.jdtech.jellyfin.core.image.OriginalImages
import dev.jdtech.jellyfin.domain.catalog.port.ImagePort
import dev.jdtech.jellyfin.domain.catalog.port.ItemExtrasPort
import dev.jdtech.jellyfin.domain.catalog.port.ItemListPort
import dev.jdtech.jellyfin.domain.catalog.port.ItemPort
import dev.jdtech.jellyfin.domain.playback.port.PlaybackPort
import dev.jdtech.jellyfin.domain.server.model.ServerCapabilities
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.MediaServer
import dev.jdtech.jellyfin.domain.server.port.ServerAdministration
import dev.jdtech.jellyfin.domain.server.port.ServerInfoPort
import dev.jdtech.jellyfin.domain.server.port.ServerSession
import dev.jdtech.jellyfin.domain.server.port.UserPermissionsPort
import dev.jdtech.jellyfin.domain.userdata.port.UserDataPort

/**
 * #770: the [MediaServer] of the server in use. Delegates every port to the adapter for that
 * server's type, looked up on each access: a call takes its port once, when it starts, so a request
 * started on one server finishes on that server's adapter after a switch.
 *
 * #899: each access reads the [ActiveServerHolder] once and hands the adapter that same value
 * ([MediaServer.at]): the port a call takes uses the address, token and user of the server whose
 * type picked the adapter, also when another server is switched to before the request goes out.
 *
 * A server of a type this build has no adapter for gets [UnsupportedMediaServer]: no features, no
 * session, and every request fails with
 * [dev.jdtech.jellyfin.domain.server.port.UnsupportedServerTypeException].
 */
class CurrentMediaServer(
    private val servers: Map<ServerType, MediaServer>,
    private val active: ActiveServerHolder,
) : MediaServer {
    private fun current(): MediaServer = at(active.value)

    /**
     * #1379: the adapter for the type of [active], held to that value: for requests that belong
     * together and must all go to one server, whatever is switched to in between.
     */
    override fun at(active: ActiveServer): MediaServer {
        val adapter =
            servers.forStoredType(active.type)
                ?: UnsupportedMediaServer(active.type ?: ServerType.JELLYFIN.value)
        return adapter.at(active)
    }

    override val type: ServerType
        get() = current().type

    override val capabilities: ServerCapabilities
        get() = current().capabilities

    override val session: ServerSession
        get() = current().session

    override val items: ItemPort
        get() = current().items

    override val itemLists: ItemListPort
        get() = current().itemLists

    override val itemExtras: ItemExtrasPort
        get() = current().itemExtras

    override val info: ServerInfoPort
        get() = current().info

    /**
     * #1367: the adapter's own, without [MediaServer.at]: the image loader asks for each image, and
     * the port sends no request that has to be held to one address and token.
     */
    override val images: ImagePort
        get() = servers.forStoredType(active.value.type)?.images ?: OriginalImages

    override val userData: UserDataPort
        get() = current().userData

    override val playback: PlaybackPort
        get() = current().playback

    override val permissions: UserPermissionsPort
        get() = current().permissions

    override val administration: ServerAdministration
        get() = current().administration
}
