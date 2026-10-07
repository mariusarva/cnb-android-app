package top.maimaioo.cnbapp.android.repository

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class SingleFlightTest {
    @Test
    fun concurrentRequestsForTheSameKeyShareOneExecution() = runBlocking {
        val flight = SingleFlight<String, String>()
        val requestCount = AtomicInteger()
        val requestEntered = CompletableDeferred<Unit>()
        val releaseRequest = CompletableDeferred<Unit>()

        val first = async {
            flight.execute("org/repo/build-1") {
                requestCount.incrementAndGet()
                requestEntered.complete(Unit)
                releaseRequest.await()
                "result"
            }
        }
        requestEntered.await()
        val second = async {
            flight.execute("org/repo/build-1") {
                requestCount.incrementAndGet()
                "unexpected"
            }
        }
        yield()
        releaseRequest.complete(Unit)

        assertEquals("result", first.await())
        assertEquals("result", second.await())
        assertEquals(1, requestCount.get())
    }
}
