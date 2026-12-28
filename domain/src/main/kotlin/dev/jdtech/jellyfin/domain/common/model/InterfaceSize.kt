package dev.jdtech.jellyfin.domain.common.model

/**
 * CE (#1451, TV ADR 0009): how large everything in the TV app is drawn. [factor] is applied to the
 * screen's density: [LARGE] is the size the app always had, [NORMAL] is the default, and [COMPACT]
 * fits the most on the screen.
 *
 * [storedValue] is what the setting keeps.
 */
enum class InterfaceSize(val storedValue: String, val factor: Float) {
    LARGE("large", 1f),
    NORMAL("normal", 0.85f),
    COMPACT("compact", 0.75f);

    companion object {
        /** The size [value] stands for, or [NORMAL] when nothing or something unknown is stored. */
        fun fromStored(value: String?): InterfaceSize =
            entries.firstOrNull { it.storedValue == value } ?: NORMAL
    }
}
