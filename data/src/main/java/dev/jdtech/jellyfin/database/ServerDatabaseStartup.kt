package dev.jdtech.jellyfin.database

import androidx.room3.useReaderConnection
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import timber.log.Timber

/** Opens the same Room instance the stores use before starting database-backed services. */
class ServerDatabaseStartup @Inject constructor(private val database: ServerDatabase) {
    suspend fun canOpen(): Boolean =
        try {
            database.useReaderConnection { true }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Could not open the servers database")
            false
        }
}
