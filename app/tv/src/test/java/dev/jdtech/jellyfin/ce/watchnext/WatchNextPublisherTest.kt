package dev.jdtech.jellyfin.ce.watchnext

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import androidx.tvprovider.media.tv.TvContractCompat
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WatchNextPublisherTest {
    @Test
    fun `clearing during database recovery keeps hidden dismissal rows`() {
        val deleted = mutableListOf<Uri>()
        var failFirstDelete = true
        val provider =
            object : ContentProvider() {
                override fun onCreate() = true

                override fun query(
                    uri: Uri,
                    projection: Array<out String>?,
                    selection: String?,
                    selectionArgs: Array<out String>?,
                    sortOrder: String?,
                ) =
                    MatrixCursor(arrayOf("_id", "browsable")).apply {
                        addRow(arrayOf(12L, 1))
                        addRow(arrayOf(15L, 0))
                    }

                override fun delete(
                    uri: Uri,
                    selection: String?,
                    selectionArgs: Array<out String>?,
                ): Int {
                    if (failFirstDelete) {
                        failFirstDelete = false
                        error("TvProvider is temporarily unavailable")
                    }
                    deleted.add(uri)
                    return 1
                }

                override fun getType(uri: Uri): String? = null

                override fun insert(uri: Uri, values: ContentValues?): Uri? = null

                override fun update(
                    uri: Uri,
                    values: ContentValues?,
                    selection: String?,
                    selectionArgs: Array<out String>?,
                ) = 0
            }
        ShadowContentResolver.registerProviderInternal("android.media.tv", provider)

        val publisher = WatchNextPublisher(RuntimeEnvironment.getApplication())
        assertFalse(publisher.clearVisible())
        assertTrue(publisher.clearVisible())

        assertEquals(listOf(TvContractCompat.buildWatchNextProgramUri(12L)), deleted)
    }
}
