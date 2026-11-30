package hrln.interactive.sidekit.sdk.media

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A row that stays composed must not keep the placeholder after one transient artwork failure.
 * [RemoteArtworkImage] had a single attempt per url+size, so a timeout or a shared flight that
 * was cancelled by the rows that left blanked that size until the row was composed again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteArtworkRetryTest {

    @Test
    fun `a transient failure is retried until it succeeds`() = runTest {
        var calls = 0

        val result = withArtworkRetry {
            calls += 1
            if (calls == 1) null else "art"
        }

        assertEquals("art", result)
        assertEquals(2, calls)
    }

    @Test
    fun `a permanent failure stops after the bounded attempts`() = runTest {
        var calls = 0

        assertNull(
            withArtworkRetry {
                calls += 1
                null
            }
        )

        assertEquals(3, calls)
        assertEquals(2_500L, testScheduler.currentTime)
    }

    @Test
    fun `a successful first load does not wait`() = runTest {
        assertEquals("art", withArtworkRetry { "art" })
        assertEquals(0L, testScheduler.currentTime)
    }
}
