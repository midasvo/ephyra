package dev.jdtech.jellyfin.presentation.settings.components

import android.app.LocaleManager
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ClickableSurfaceScale
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.RadioButton
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.jdtech.jellyfin.ce.ui.components.radioState
import dev.jdtech.jellyfin.ce.ui.focus.ephyraFocusedBorder
import dev.jdtech.jellyfin.ce.ui.focus.ephyraFocusedGlow
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.presentation.theme.spacings
import dev.jdtech.jellyfin.settings.R as SettingsR
import dev.jdtech.jellyfin.settings.domain.models.Preference
import dev.jdtech.jellyfin.settings.presentation.language.appLanguageOptions
import dev.jdtech.jellyfin.settings.presentation.language.appLocales
import dev.jdtech.jellyfin.settings.presentation.language.selectedAppLanguage
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceAppLanguage
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceIntSelect
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSelect
import kotlinx.coroutines.launch

@Composable
fun SettingsSelectDetailsCard(
    preference: PreferenceSelect,
    onUpdate: (value: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val optionValues =
        if (preference.optionValues != 0) stringArrayResource(preference.optionValues)
        else emptyArray<String>()
    val optionNames =
        if (preference.options != 0) stringArrayResource(preference.options)
        else emptyArray<String>()
    val notSetString = stringResource(CoreR.string.not_set)
    val leadingNames = preference.leadingOptions.map { (_, name) -> stringResource(name) }

    val options =
        remember(preference.nameStringResource) {
            val options = mutableListOf<Pair<String?, String>>()

            if (preference.optionsIncludeNull) {
                options.add(Pair(null, notSetString))
            }
            options.addAll(preference.leadingOptions.map { it.first }.zip(leadingNames))
            options.addAll(optionValues.zip(optionNames))

            options
        }

    SettingsOptionsDetailsCard(
        name = preference.nameStringResource,
        description = preference.descriptionStringRes,
        options = options,
        value = preference.value,
        enabled = preference.enabled,
        onUpdate = onUpdate,
        modifier = modifier,
    )
}

/** CE (#1463): the options of a list of numbers, such as the streaming quality. */
@Composable
fun SettingsIntSelectDetailsCard(
    preference: PreferenceIntSelect,
    onUpdate: (value: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsOptionsDetailsCard(
        name = preference.nameStringResource,
        description = preference.descriptionStringRes,
        options = preference.options.map { (value, label) -> value to label.asString() },
        value = preference.value,
        enabled = preference.enabled,
        onUpdate = onUpdate,
        modifier = modifier,
    )
}

/**
 * CE (#1463): the app's languages, each under its own name, with "System default" first. Picking
 * one sets the app's locale, and the system recreates the activity in that language.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
fun SettingsAppLanguageDetailsCard(
    preference: PreferenceAppLanguage,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val localeManager = remember { context.getSystemService(LocaleManager::class.java) }
    val languages = remember { appLanguageOptions(appLocales(context)) }
    val appLocales = localeManager.applicationLocales
    val current = if (appLocales.isEmpty) null else appLocales.get(0)
    val systemDefault = stringResource(SettingsR.string.subtitle_font_default)
    SettingsOptionsDetailsCard(
        name = preference.nameStringResource,
        description = preference.descriptionStringRes,
        options =
            listOf<Pair<String?, String>>(null to systemDefault) +
                languages.map { it.locale.toLanguageTag() to it.name },
        // A language the list lacks (set on Android's own page) marks no option.
        value =
            current?.let {
                selectedAppLanguage(languages, it)?.locale?.toLanguageTag() ?: NO_LISTED_LANGUAGE
            },
        enabled = preference.enabled,
        onUpdate = { tag ->
            localeManager.applicationLocales =
                if (tag == null) LocaleList.getEmptyLocaleList()
                else LocaleList.forLanguageTags(tag)
        },
        modifier = modifier,
    )
}

private const val NO_LISTED_LANGUAGE = "-"

/**
 * CE (#1463): the values of a number setting, each under the text its row shows ("30 s", "Off"). A
 * remote has no keyboard worth typing a number with, so the TV picks one from a list.
 */
@Composable
fun SettingsNumberDetailsCard(
    @StringRes name: Int,
    @StringRes description: Int?,
    options: List<Pair<Long, String>>,
    value: Long,
    enabled: Boolean,
    onUpdate: (value: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsOptionsDetailsCard(
        name = name,
        description = description,
        options = options,
        value = value,
        enabled = enabled,
        onUpdate = onUpdate,
        modifier = modifier,
    )
}

/** The pane with the options of one setting: its name, what it does, and the list to pick from. */
@Composable
private fun <T> SettingsOptionsDetailsCard(
    name: Int,
    description: Int?,
    options: List<Pair<T, String>>,
    value: T,
    enabled: Boolean,
    onUpdate: (value: T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier = modifier) {
        Column(
            modifier =
                Modifier.padding(
                    horizontal = MaterialTheme.spacings.default,
                    vertical = MaterialTheme.spacings.medium,
                ),
        ) {
            Text(text = stringResource(id = name), style = MaterialTheme.typography.headlineMedium)
            description?.let {
                Spacer(modifier = Modifier.height(MaterialTheme.spacings.small))
                Text(text = stringResource(id = it), style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(modifier = Modifier.height(MaterialTheme.spacings.default))
            // CE (#1453): focus comes in on the selected option, or on the first one when the value
            // is not in the list. The pane goes from one setting to the next without leaving the
            // composition, so the list's place is kept per setting.
            val selected = options.indexOfFirst { it.first == value }
            val listState =
                key(name) {
                    rememberLazyListState(initialFirstVisibleItemIndex = selected.coerceAtLeast(0))
                }
            val selectedRequester = remember { FocusRequester() }
            val scope = rememberCoroutineScope()
            fun selectedIsShown() =
                listState.layoutInfo.visibleItemsInfo.any { it.index == selected }
            LazyColumn(
                state = listState,
                modifier =
                    Modifier.onFocusChanged {
                            // Left without a choice, far down the list: show the selected option.
                            if (!it.hasFocus && selected >= 0 && !selectedIsShown()) {
                                scope.launch { listState.scrollToItem(selected) }
                            }
                        }
                        .focusProperties {
                            onEnter = {
                                if (selectedIsShown()) selectedRequester.requestFocus()
                            }
                        }
                        .focusGroup(),
                verticalArrangement =
                    Arrangement.spacedBy(
                        MaterialTheme.spacings.medium - MaterialTheme.spacings.extraSmall,
                    ),
                contentPadding = PaddingValues(vertical = MaterialTheme.spacings.extraSmall),
            ) {
                items(items = options, key = { it.first?.toString() ?: "null" }) { option ->
                    SettingsSelectDetailsCardItem(
                        option = option,
                        isSelected = option.first == value,
                        onSelect = onUpdate,
                        isEnabled = enabled,
                        modifier =
                            if (option.first == value) {
                                Modifier.focusRequester(selectedRequester)
                            } else {
                                Modifier
                            },
                    )
                }
            }
        }
    }
}

@Composable
private fun <T> SettingsSelectDetailsCardItem(
    option: Pair<T, String>,
    isSelected: Boolean,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    isEnabled: Boolean = true,
) {
    Surface(
        // Only report an actual change — see the same guard in the phone select dialog (#52). An
        // option of a setting that is off is shown and cannot be picked.
        onClick = { if (isEnabled && !isSelected) onSelect(option.first) },
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(4.dp)),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                focusedContainerColor = Color.Transparent,
            ),
        border =
            ClickableSurfaceDefaults.border(
                focusedBorder = ephyraFocusedBorder(RoundedCornerShape(10.dp)),
            ),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = ephyraFocusedGlow()),
        scale = ClickableSurfaceScale.None,
        modifier = modifier.radioState(isSelected),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(MaterialTheme.spacings.extraSmall),
        ) {
            RadioButton(selected = isSelected, onClick = null, enabled = isEnabled)
            Spacer(modifier = Modifier.width(MaterialTheme.spacings.medium))
            Text(text = option.second, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Preview
@Composable
private fun SettingsSelectDetailsCardPreview() {
    FindroidTheme {
        SettingsSelectDetailsCard(
            preference =
                PreferenceSelect(
                    nameStringResource = SettingsR.string.settings_preferred_audio_language,
                    backendPreference = Preference("", ""),
                    options = SettingsR.array.languages,
                    optionValues = SettingsR.array.languages_values,
                ),
            onUpdate = {},
        )
    }
}
