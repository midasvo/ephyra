package dev.jdtech.jellyfin.settings.presentation.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.settings.presentation.enums.AppVariant
import dev.jdtech.jellyfin.settings.presentation.enums.DeviceType
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceCategory
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceGroup
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * The view model of one settings page (#969). A subclass lists the rows of its page in [groups];
 * this class holds the state and the events, and [SettingsTree] filters the rows, fills in their
 * values and saves a change.
 */
abstract class SettingsPageViewModel(protected val tree: SettingsTree) : ViewModel() {
    private val _state = MutableStateFlow(SettingsState())
    val state = _state.asStateFlow()

    private val eventsChannel = Channel<SettingsEvent>()
    val events = eventsChannel.receiveAsFlow()

    protected val appPreferences: AppPreferences
        get() = tree.appPreferences

    protected val appVariant: AppVariant
        get() = tree.appVariant

    /** The rows of this page, before [SettingsTree.present] filters them. */
    protected abstract val groups: List<PreferenceGroup>

    /** The options of a dynamic select on this page, worked out again on every load. */
    protected open suspend fun dynamicOptions(): List<Pair<String?, String>> = emptyList()

    fun loadPreferences() {
        viewModelScope.launch {
            val preferenceGroups = tree.present(groups, dynamicOptions())
            _state.emit(_state.value.copy(preferenceGroups = preferenceGroups))
        }
    }

    open fun onAction(action: SettingsAction) {
        when (action) {
            is SettingsAction.OnUpdate -> tree.save(action.preference)
            else -> Unit
        }
    }

    protected fun send(event: SettingsEvent) {
        val borrower = lentTo
        if (borrower != null) borrower.send(event)
        else viewModelScope.launch { eventsChannel.send(event) }
    }

    /**
     * CE (#1463, TV ADR 0010): the page that shows rows of this one. A row is defined once, on the
     * page the phone has it on; a TV page that shows it builds that page's rows and takes what it
     * needs. A row sends its event from where it was defined, so it has to reach the page that
     * shows it.
     */
    private var lentTo: SettingsPageViewModel? = null

    /** [source], whose rows this page shows some of. */
    protected fun <T : SettingsPageViewModel> rowsOf(source: T): T = source.also {
        it.lentTo = this
    }

    /**
     * A group of the rows in [from] with these [names], in this order, under [title]. A name can be
     * two rows, one for each app; the page shows the one for its app.
     */
    protected fun pick(
        from: List<PreferenceGroup>,
        @StringRes vararg names: Int,
        @StringRes title: Int? = null,
    ): PreferenceGroup {
        val all = from.flatMap { it.preferences }
        return PreferenceGroup(
            nameStringResource = title,
            preferences =
                names.flatMap { name ->
                    all.filter { it.nameStringResource == name }
                        .also { check(it.isNotEmpty()) { "no row has the name $name" } }
                },
        )
    }

    /** [pages] on TV, and nothing on the phone. */
    protected fun onTv(pages: () -> List<PreferenceGroup>): List<PreferenceGroup> =
        if (appVariant == AppVariant.TV) pages() else emptyList()

    /** [pages] on the phone, and nothing on TV, which has pages of its own for these rows. */
    protected fun onPhone(pages: () -> List<PreferenceGroup>): List<PreferenceGroup> =
        if (appVariant == AppVariant.PHONE) pages() else emptyList()

    /** The row that opens [page], a page below this one. */
    protected fun pageCategory(
        page: SettingsPage,
        @StringRes descriptionStringRes: Int? = null,
        @DrawableRes iconDrawableId: Int? = null,
        supportedDeviceTypes: List<DeviceType> = listOf(DeviceType.PHONE, DeviceType.TV),
    ) =
        PreferenceCategory(
            nameStringResource = page.nameStringResource,
            descriptionStringRes = descriptionStringRes,
            iconDrawableId = iconDrawableId,
            supportedDeviceTypes = supportedDeviceTypes,
            onClick = { send(SettingsEvent.NavigateToSettings(page.path(appVariant))) },
        )

    /** A row that opens a screen of its own, outside these pages. */
    /** CE (#1463): choices in whole seconds for a setting kept in milliseconds. */
    protected fun seconds(vararg seconds: Long): List<Long> = seconds.map { it * 1000 }

    protected fun screenCategory(
        @StringRes nameStringResource: Int,
        event: SettingsEvent,
        @StringRes descriptionStringRes: Int? = null,
        @DrawableRes iconDrawableId: Int? = null,
    ) =
        PreferenceCategory(
            nameStringResource = nameStringResource,
            descriptionStringRes = descriptionStringRes,
            iconDrawableId = iconDrawableId,
            onClick = { send(event) },
        )
}
