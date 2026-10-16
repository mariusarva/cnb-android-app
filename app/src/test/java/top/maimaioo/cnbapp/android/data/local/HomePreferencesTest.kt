package top.maimaioo.cnbapp.android.data.local

import org.junit.Assert.*
import org.junit.Test
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.data.model.User

class HomePreferencesTest {
    private class MemoryStorage : HomePreferencesStorage {
        var value: String? = null
        var fail = false
        override fun read() = value
        override fun write(value: String) { check(!fail); this.value = value }
    }
    private val first = Repo(id = 1, name = "app", path = "team/app", visibilityLevel = "Private", description = "不应保存")
    private val second = Repo(id = 2, name = "service", path = "team/service")

    @Test fun newInstallHasNoSeededProjectsAndUsesCards() {
        val prefs = HomePreferences(MemoryStorage())
        assertEquals(HomeLayout.CARDS, prefs.state.value.layout)
        assertTrue(prefs.state.value.accounts.isEmpty())
        assertNull(HomePreferences.accountKey(null))
        assertNull(HomePreferences.accountKey(User()))
    }

    @Test fun pinsAndOrderSurviveRecreationAndDoNotLeakAcrossAccounts() {
        val storage = MemoryStorage()
        val prefs = HomePreferences(storage)
        val a = HomePreferences.accountKey(User(id = 1, username = "a"))!!
        val b = HomePreferences.accountKey(User(id = 2, username = "b"))!!
        prefs.setPinned(a, first, true)
        prefs.setPinned(a, second, true)
        prefs.setPinned(a, first, true)
        prefs.reorder(a, listOf(second.path, first.path))
        prefs.setLayout(HomeLayout.COMPACT)
        val restored = HomePreferences(storage).state.value
        assertEquals(listOf(second.path, first.path), restored.accounts[a]!!.map(Repo::path))
        assertTrue(restored.accounts[b].isNullOrEmpty())
        assertEquals(HomeLayout.COMPACT, restored.layout)
        assertNull(restored.accounts[a]!!.last().description)
        assertEquals("Private", restored.accounts[a]!!.last().visibilityLevel)
    }

    @Test fun removingAndUndoingOnePinDoesNotOverwriteOtherChanges() {
        val prefs = HomePreferences(MemoryStorage())
        prefs.setPinned("a", first, true)
        prefs.setPinned("a", second, true)
        prefs.setPinned("a", first, false)
        prefs.reorder("a", listOf(first.path, second.path))
        assertEquals(listOf(second.path), prefs.state.value.accounts["a"]!!.map(Repo::path))
        prefs.setPinned("a", first, true, position = 0)
        assertEquals(listOf(first.path, second.path), prefs.state.value.accounts["a"]!!.map(Repo::path))
    }

    @Test fun failedSaveDoesNotPublishSuccessOrErasePreviousPreferences() {
        val storage = MemoryStorage()
        val prefs = HomePreferences(storage)
        prefs.setPinned("a", first, true)
        storage.fail = true
        assertThrows(IllegalStateException::class.java) { prefs.setPinned("a", second, true) }
        assertThrows(IllegalStateException::class.java) { prefs.setLayout(HomeLayout.COMPACT) }
        assertEquals(listOf(first.path), prefs.state.value.accounts["a"]!!.map(Repo::path))
        assertEquals(HomeLayout.CARDS, HomePreferences(storage).state.value.layout)
    }

    @Test fun damagedStorageHasSafeDefaultsAndNeverCreatesMockProjects() {
        val storage = MemoryStorage().apply { value = "damaged" }
        assertEquals(HomePreferencesSnapshot(), HomePreferences(storage).state.value)
    }

    @Test fun pinLimitDoesNotDamageExistingSelection() {
        val storage = MemoryStorage()
        val prefs = HomePreferences(storage)
        repeat(HomePreferences.MAX_PINNED) { prefs.setPinned("a", Repo(path = "team/$it"), true) }
        assertThrows(IllegalArgumentException::class.java) { prefs.setPinned("a", first, true) }
        assertEquals(HomePreferences.MAX_PINNED, HomePreferences(storage).state.value.accounts["a"]!!.size)
    }
}
