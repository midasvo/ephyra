package dev.jdtech.jellyfin.admin.presentation

import dev.jdtech.jellyfin.admin.R
import dev.jdtech.jellyfin.application.server.service.AccountPermissions
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.rule.serverExceptionOrNull
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.utils.LoadErrorText
import kotlinx.coroutines.CancellationException

/**
 * What to tell the user of [error], from a request that needs an administrator. When the server
 * said this user may not, it is asked what they may do, so what they lost disappears.
 */
internal suspend fun AccountPermissions.failureText(error: Throwable): UiText =
    if (error.serverExceptionOrNull() is ServerException.NotAllowed && lostAdministrator())
        UiText.StringResource(R.string.ce_admin_not_allowed)
    else LoadErrorText.reason(error)

/** Whether the server says the user is no administrator any more. False when it cannot say. */
internal suspend fun AccountPermissions.lostAdministrator(): Boolean =
    try {
        !refresh().administrator
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // Any failure: a dropped connection is no ServerException.
        false
    }
