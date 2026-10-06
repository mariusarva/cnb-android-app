package top.maimaioo.cnbapp.android.data.local

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import top.maimaioo.cnbapp.android.data.model.User

class UserProfileCacheTest {
    @Test
    fun savedProfileIsAvailableAfterCacheRecreationBeforeNetworkCompletes() = runBlocking {
        val store = MemoryProfileStore()
        UserProfileCache(store).refresh { USER }

        val restored = UserProfileCache(store)
        val network = CompletableDeferred<User>()
        val pending = async(start = CoroutineStart.UNDISPATCHED) { restored.refresh { network.await() } }
        assertEquals(USER, restored.cachedUser())
        assertTrue(pending.isActive)

        val updated = USER.copy(nickname = "新昵称")
        network.complete(updated)
        assertEquals(updated, pending.await())
        assertEquals(updated, UserProfileCache(store).cachedUser())
    }

    @Test
    fun failedRefreshKeepsTheLastSavedProfile() = runBlocking {
        val cache = UserProfileCache(MemoryProfileStore())
        cache.refresh { USER }
        try {
            cache.refresh { throw IOException("offline") }
            fail("刷新失败应传给界面展示")
        } catch (_: IOException) {
            assertEquals(USER, cache.cachedUser())
        }
    }

    @Test
    fun logoutClearsProfileAndRejectsAnAlreadyRunningRequest() = runBlocking {
        val store = MemoryProfileStore()
        val cache = UserProfileCache(store)
        cache.refresh { USER }
        val network = CompletableDeferred<User>()
        val pending = async(start = CoroutineStart.UNDISPATCHED) { cache.refresh { network.await() } }

        cache.clear()
        store.loggedIn = false
        assertNull(cache.cachedUser())
        network.complete(USER)

        assertNull(pending.await())
        assertNull(store.savedJson)
    }

    @Test
    fun previousAccountResponseCannotOverwriteNewAccountProfile() = runBlocking {
        val store = MemoryProfileStore()
        val cache = UserProfileCache(store)
        val network = CompletableDeferred<User>()
        val pending = async(start = CoroutineStart.UNDISPATCHED) { cache.refresh { network.await() } }

        cache.clear()
        val nextAccount = User(id = 2, username = "next-account")
        cache.refresh { nextAccount }
        network.complete(USER)

        assertNull(pending.await())
        assertEquals(nextAccount, cache.cachedUser())
    }

    @Test
    fun cancelledRefreshCannotSaveEvenIfItsLoaderReturnsAfterCancellation() = runBlocking {
        val store = MemoryProfileStore()
        val cache = UserProfileCache(store)
        val network = CompletableDeferred<User>()
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            cache.refresh { withContext(NonCancellable) { network.await() } }
        }
        pending.cancel()
        network.complete(USER)
        pending.join()

        assertTrue(pending.isCancelled)
        assertNull(store.savedJson)
    }

    @Test
    fun missingSessionAndDamagedSavedDataDoNotExposeAProfile() = runBlocking {
        val store = MemoryProfileStore()
        val cache = UserProfileCache(store)
        cache.refresh { USER }
        store.loggedIn = false
        assertNull(cache.cachedUser())
        var requested = false
        assertNull(cache.refresh { requested = true; USER })
        assertTrue(!requested)

        store.loggedIn = true
        store.savedJson = "invalid-json"
        assertNull(cache.cachedUser())
        store.savedJson = "{}"
        assertNull(cache.cachedUser())
    }

    private class MemoryProfileStore : UserProfileStore {
        var loggedIn = true
        var savedJson: String? = null
        private var version = 0L

        override fun readUserProfile(): StoredUserProfile? =
            if (loggedIn) StoredUserProfile(version, savedJson) else null

        override fun saveUserProfile(sessionVersion: Long, userJson: String): Boolean {
            if (!loggedIn || sessionVersion != version) return false
            savedJson = userJson
            return true
        }

        override fun clearUserProfile() {
            version += 1
            savedJson = null
        }
    }

    private companion object {
        val USER = User(id = 1, username = "cached-account", nickname = "账号资料")
    }
}
