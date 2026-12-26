package dev.jdtech.jellyfin.setup.presentation.users

import dev.jdtech.jellyfin.domain.server.model.ProfileLockType
import dev.jdtech.jellyfin.setup.R

/**
 * CE (#1425): what the badges on a user's face say to a screen reader: the check of the signed-in
 * user and the lock of a profile with a PIN or a pattern ([lock] is null without one).
 */
fun userBadges(current: Boolean, lock: ProfileLockType?): List<Int> =
    listOfNotNull(
        if (current) R.string.ce_users_signed_in else null,
        when (lock) {
            ProfileLockType.PIN -> R.string.ce_profile_pin_status_on
            ProfileLockType.PATTERN -> R.string.ce_profile_lock_status_pattern
            null -> null
        },
    )
