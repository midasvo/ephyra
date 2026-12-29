package dev.jdtech.jellyfin.settings.presentation.models

import dev.jdtech.jellyfin.settings.domain.models.Preference as PreferenceBackend
import dev.jdtech.jellyfin.settings.presentation.enums.AppVariant
import dev.jdtech.jellyfin.settings.presentation.enums.DeviceType

/**
 * A row of a settings page. Sealed (#1463): each app draws the rows in a `when` over these types,
 * and a type without a branch there does not compile. Before, such a row was not drawn and nothing
 * said so.
 */
sealed interface Preference {
    val nameStringResource: Int
    val descriptionStringRes: Int?
    val iconDrawableId: Int?
    val enabled: Boolean
    val dependencies: List<PreferenceBackend<Boolean>>
    val supportedDeviceTypes: List<DeviceType>
    val supportedVariants: List<AppVariant>
        get() = supportedDeviceTypes

    val minSdk: Int?
        get() = null

    /** #769: the server feature this is about; hidden while the server lacks it. */
    val serverFeature: ServerFeature?
        get() = null
}
