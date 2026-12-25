package dev.jdtech.jellyfin.core.image

import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.size.Dimension
import coil3.size.Size
import dev.jdtech.jellyfin.domain.catalog.port.ImagePort
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeMediaServer
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.junit.jupiter.RobolectricExtension

/** #1367: the image loader asks the port for the sized URL. */
@ExtendWith(RobolectricExtension::class)
class ImageSizeInterceptorTest {
    private val poster = "${FakeContractLibrary.address}/poster?tag=t1"

    /** Records what goes on to the network. */
    private inner class Chain(override val request: ImageRequest, override val size: Size) :
        Interceptor.Chain {
        override fun withRequest(request: ImageRequest): Interceptor.Chain = Chain(request, size)

        override fun withSize(size: Size): Interceptor.Chain = Chain(request, size)

        override suspend fun proceed(): ImageResult = ErrorResult(null, request, Exception())
    }

    private suspend fun loaded(
        data: Any,
        size: Size,
        enabled: Boolean = true,
        images: () -> ImagePort = { FakeMediaServer().images },
    ): Any {
        val request = ImageRequest.Builder(RuntimeEnvironment.getApplication()).data(data).build()
        return ImageSizeInterceptor(images) { enabled }.intercept(Chain(request, size)).request.data
    }

    @Test
    fun `an image is asked for at its size, rounded up to a step`() = runTest {
        assertEquals("$poster&size=320x480@90", loaded(poster, Size(300, 450)))
    }

    @Test
    fun `an undefined side is left out`() = runTest {
        val size = Size(Dimension(300), Dimension.Undefined)
        assertEquals("$poster&size=320xnull@90", loaded(poster, size))
        assertEquals(poster, loaded(poster, Size.ORIGINAL))
    }

    @Test
    fun `with the setting off the port is not even read`() = runTest {
        val url = loaded(poster, Size(300, 450), enabled = false) { error("read") }
        assertEquals(poster, url)
    }

    @Test
    fun `data that is not a url passes through`() = runTest {
        assertEquals(7, loaded(7, Size(300, 450)))
    }
}
